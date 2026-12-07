//! Host AOT cross-compiler for The Cabin Factory (`CabinFactory-Win64-Shipping.exe` -> ARM64 AOT bundle).
//!
//! Reads the user's own PC PE64 executable (read-only), maps sections at the runtime image base
//! (`0x140000000`), harvests all `.pdata` function entries + OEP (including unencrypted SteamStub 3.1
//! OEP recovery) + TLS callbacks + exports + direct CALL leaf targets, compiles them ahead-of-time
//! in parallel via Cranelift to relocatable ARM64 (`aarch64-linux-android`) machine code, and emits a
//! `CABINFJ1` bundle linked into `libmain.so` (`.rodata.aot_bundle`). Any unharvested/dynamic target
//! seamlessly falls back to on-device Lazy JIT at runtime.

use cfjit::cache::{write_header, write_record, FLAG_EH};
use cfjit::decoder::{decode_function, MappedPe};
use cfjit::lower::{aarch64_android_isa, compile_function, compile_function_for_isa, CompiledCode};
use iced_x86::{FlowControl, OpKind};
use std::collections::BTreeSet;
use std::env;
use std::fs::{self, File};
use std::io::BufWriter;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;
use std::time::Instant;

const DEFAULT_BASE: u64 = 0x1_4000_0000;

fn rd16(b: &[u8], o: usize) -> u16 {
    u16::from_le_bytes(b[o..o + 2].try_into().unwrap())
}
fn rd32(b: &[u8], o: usize) -> u32 {
    u32::from_le_bytes(b[o..o + 4].try_into().unwrap())
}
fn rd64(b: &[u8], o: usize) -> u64 {
    u64::from_le_bytes(b[o..o + 8].try_into().unwrap())
}
fn wr32(b: &mut [u8], o: usize, v: u32) {
    b[o..o + 4].copy_from_slice(&v.to_le_bytes());
}
fn wr64(b: &mut [u8], o: usize, v: u64) {
    b[o..o + 8].copy_from_slice(&v.to_le_bytes());
}

struct VirtualPe64 {
    image: Vec<u8>,
    base: u64,
    entry: u64,
    seeds: BTreeSet<u64>,
}

/// Map a PE64 file from disk into a virtual image at `target_base` (applying base relocations
/// if `ImageBase != target_base` and recovering unencrypted SteamStub 3.1 OEP in memory).
fn map_pe64(raw: &[u8], target_base: u64) -> Result<VirtualPe64, String> {
    if raw.len() < 0x100 || &raw[0..2] != b"MZ" {
        return Err("not a valid MZ/PE64 executable".into());
    }
    let pe_off = rd32(raw, 0x3c) as usize;
    if pe_off + 24 + 240 > raw.len() || &raw[pe_off..pe_off + 4] != b"PE\0\0" {
        return Err("missing PE header".into());
    }
    let nsec = rd16(raw, pe_off + 6) as usize;
    let opt_sz = rd16(raw, pe_off + 20) as usize;
    let opt = pe_off + 24;
    if rd16(raw, opt) != 0x20b {
        return Err("not a PE32+ (Win64) executable".into());
    }
    let entry_rva = rd32(raw, opt + 16) as u64;
    let linked_base = rd64(raw, opt + 24);
    let soi = rd32(raw, opt + 56) as usize;
    let soh = rd32(raw, opt + 60) as usize;
    if soi == 0 || soi > 1024 * 1024 * 1024 {
        return Err(format!("invalid SizeOfImage: 0x{soi:x}"));
    }

    let mut image = vec![0u8; soi];
    let hdr_copy = soh.min(raw.len()).min(soi);
    image[..hdr_copy].copy_from_slice(&raw[..hdr_copy]);

    let sec_off = opt + opt_sz;
    for i in 0..nsec {
        let s = sec_off + i * 40;
        if s + 40 > raw.len() {
            break;
        }
        let vaddr = rd32(raw, s + 12) as usize;
        let rsize = rd32(raw, s + 16) as usize;
        let rptr = rd32(raw, s + 20) as usize;
        if rsize == 0 || rptr >= raw.len() || vaddr >= soi {
            continue;
        }
        let n = rsize.min(raw.len() - rptr).min(soi - vaddr);
        image[vaddr..vaddr + n].copy_from_slice(&raw[rptr..rptr + n]);
    }

    // Apply base relocations if target_base differs from linked ImageBase.
    let delta = target_base.wrapping_sub(linked_base);
    if delta != 0 && opt + 112 + 6 * 8 <= soi {
        let rel_rva = rd32(&image, opt + 112 + 5 * 8) as usize;
        let rel_sz = rd32(&image, opt + 112 + 5 * 8 + 4) as usize;
        if rel_rva > 0 && rel_rva + rel_sz <= soi {
            let mut pos = rel_rva;
            let end = rel_rva + rel_sz;
            while pos + 8 <= end {
                let page = rd32(&image, pos) as usize;
                let bsz = rd32(&image, pos + 4) as usize;
                if bsz < 8 || pos + bsz > end {
                    break;
                }
                let mut k = 8;
                while k + 2 <= bsz {
                    let e = rd16(&image, pos + k);
                    let ty = e >> 12;
                    let off = page + (e & 0x0fff) as usize;
                    if ty == 10 && off + 8 <= soi {
                        let v = rd64(&image, off).wrapping_add(delta);
                        wr64(&mut image, off, v);
                    } else if ty == 3 && off + 4 <= soi {
                        let v = rd32(&image, off).wrapping_add(delta as u32);
                        wr32(&mut image, off, v);
                    }
                    k += 2;
                }
                pos += bsz;
            }
        }
        wr64(&mut image, opt + 24, target_base);
    }

    let mut entry = if entry_rva != 0 {
        target_base + entry_rva
    } else {
        0
    };

    // Transparent in-memory SteamStub 3.1 x64 OEP recovery (matches runtime/src/modules.c).
    if entry >= target_base + 0xf0 && ((entry - target_base) as usize) < soi {
        let off = (entry - target_base - 0xf0) as usize;
        let mut key = rd32(&image, off) ^ 0xC0DE_C0DFu32;
        let mut hdr = [0u8; 0xf0];
        for p in (0..0xf0).step_by(4) {
            let c = rd32(&image, off + p);
            let d = c ^ key;
            hdr[p..p + 4].copy_from_slice(&d.to_le_bytes());
            key = c;
        }
        if rd32(&hdr, 0) == 0xC0DE_C0DF && rd32(&hdr, 4) == 0xC0DE_C0DF {
            let oep_rva = rd32(&hdr, 0x20) as u64;
            let code_sz = rd64(&hdr, 0x50);
            if code_sz == 0 && oep_rva != 0 && (oep_rva as usize) < soi {
                eprintln!(
                    "[cf-aot] SteamStub 3.1 (unencrypted) OEP 0x{entry:x} -> 0x{:x}",
                    target_base + oep_rva
                );
                entry = target_base + oep_rva;
            }
        }
    }

    let mut seeds = BTreeSet::new();
    if entry != 0 {
        seeds.insert(entry);
    }

    // Export directory (DataDirectory[0])
    if opt + 112 + 8 <= soi {
        let exp_rva = rd32(&image, opt + 112) as usize;
        let exp_sz = rd32(&image, opt + 112 + 4) as usize;
        if exp_rva > 0 && exp_rva + 40 <= soi {
            let nfuncs = rd32(&image, exp_rva + 20) as usize;
            let funcs_rva = rd32(&image, exp_rva + 28) as usize;
            if funcs_rva > 0 && funcs_rva + nfuncs.saturating_mul(4) <= soi {
                for i in 0..nfuncs {
                    let frva = rd32(&image, funcs_rva + i * 4) as usize;
                    if frva != 0 && !(frva >= exp_rva && frva < exp_rva + exp_sz) && frva < soi {
                        seeds.insert(target_base + frva as u64);
                    }
                }
            }
        }
    }

    // TLS callbacks (DataDirectory[9])
    if opt + 112 + 10 * 8 <= soi {
        let tls_rva = rd32(&image, opt + 112 + 9 * 8) as usize;
        if tls_rva > 0 && tls_rva + 32 <= soi {
            let cb_va = rd64(&image, tls_rva + 24);
            if cb_va >= target_base && ((cb_va - target_base) as usize) + 8 <= soi {
                let mut p = (cb_va - target_base) as usize;
                while p + 8 <= soi {
                    let f = rd64(&image, p);
                    if f == 0 {
                        break;
                    }
                    seeds.insert(f);
                    p += 8;
                }
            }
        }
    }

    Ok(VirtualPe64 {
        image,
        base: target_base,
        entry,
        seeds,
    })
}

struct AotStats {
    total_candidates: usize,
    compiled: usize,
    eh_compiled: usize,
    decode_skipped: usize,
    compile_skipped: usize,
    panics_caught: usize,
    code_bytes: u64,
}

fn compile_pe64_aot(
    raw: &[u8],
    target_base: u64,
    out_path: &Path,
    use_aarch64: bool,
    jobs: usize,
) -> Result<AotStats, String> {
    let vpe = map_pe64(raw, target_base)?;
    let pe = unsafe { MappedPe::from_memory(vpe.base, vpe.image.as_ptr(), vpe.image.len()) };

    // Collect all .pdata function starts + seeds (OEP, TLS, exports).
    let mut entries: BTreeSet<u64> = vpe.seeds.into_iter().filter(|&va| pe.contains_code(va)).collect();
    for &(lo, _hi) in &pe.pdata {
        if pe.contains_code(lo) {
            entries.insert(lo);
        }
    }

    // Pass 1: discover direct CALL leaf targets referenced by .pdata functions (not in .pdata).
    let initial: Vec<u64> = entries.iter().copied().collect();
    let extra_leaves: Mutex<BTreeSet<u64>> = Mutex::new(BTreeSet::new());
    let discover_idx = AtomicUsize::new(0);
    let nthreads = jobs.max(1);
    std::thread::scope(|s| {
        for _ in 0..nthreads {
            s.spawn(|| {
                let mut local = BTreeSet::new();
                loop {
                    let i = discover_idx.fetch_add(1, Ordering::Relaxed);
                    if i >= initial.len() {
                        break;
                    }
                    let va = initial[i];
                    if let Ok(decoded) = decode_function(&pe, va, 0) {
                        for ins in decoded.instructions.values() {
                            if ins.flow_control() == FlowControl::Call
                                && ins.op_count() == 1
                                && matches!(ins.op0_kind(), OpKind::NearBranch64 | OpKind::NearBranch32)
                            {
                                let t = ins.near_branch_target();
                                if pe.contains_code(t) && pe.pdata_range_for(t).is_none() {
                                    local.insert(t);
                                }
                            }
                        }
                    }
                }
                if !local.is_empty() {
                    extra_leaves.lock().unwrap().extend(local);
                }
            });
        }
    });
    for leaf in extra_leaves.into_inner().unwrap() {
        entries.insert(leaf);
    }

    let work: Vec<u64> = entries.into_iter().collect();
    let total_candidates = work.len();
    eprintln!(
        "[cf-aot] PE64 base=0x{:x} size=0x{:x} entry=0x{:x} pdata={} total_targets={} target={} jobs={}",
        pe.base,
        pe.size,
        vpe.entry,
        pe.pdata.len(),
        total_candidates,
        if use_aarch64 { "aarch64-linux-android" } else { "host" },
        nthreads
    );

    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("create output dir: {e}"))?;
    }
    let out_file = File::create(out_path).map_err(|e| format!("create {}: {e}", out_path.display()))?;
    let writer = Mutex::new(BufWriter::with_capacity(4 * 1024 * 1024, out_file));
    write_header(&mut *writer.lock().unwrap(), vpe.image.len() as u64)
        .map_err(|e| format!("write header: {e}"))?;

    let next_idx = AtomicUsize::new(0);
    let compiled = AtomicUsize::new(0);
    let eh_compiled = AtomicUsize::new(0);
    let decode_skipped = AtomicUsize::new(0);
    let compile_skipped = AtomicUsize::new(0);
    let panics_caught = AtomicUsize::new(0);
    let code_bytes = AtomicUsize::new(0);

    let isa = if use_aarch64 {
        Some(aarch64_android_isa())
    } else {
        None
    };

    std::thread::scope(|s| {
        for _ in 0..nthreads {
            s.spawn(|| {
                let mut batch: Vec<(u64, u32, CompiledCode)> = Vec::with_capacity(64);
                loop {
                    let i = next_idx.fetch_add(1, Ordering::Relaxed);
                    if i >= work.len() {
                        break;
                    }
                    let va = work[i];
                    let has_eh = pe.is_eh_entry(va);
                    let res = catch_unwind(AssertUnwindSafe(|| {
                        let decoded = match decode_function(&pe, va, 0) {
                            Ok(d) => d,
                            Err(_) => return Ok(None),
                        };
                        let cc = match isa {
                            Some(target_isa) => compile_function_for_isa(&decoded, 0, true, target_isa),
                            None => compile_function(&decoded, 0, true),
                        };
                        match cc {
                            Ok(c) => Ok(Some(c)),
                            Err(_) => Err(()),
                        }
                    }));
                    match res {
                        Ok(Ok(Some(cc))) => {
                            let len = cc.bytes.len();
                            let flags = if has_eh { FLAG_EH } else { 0 };
                            batch.push((va, flags, cc));
                            let n = compiled.fetch_add(1, Ordering::Relaxed) + 1;
                            if has_eh {
                                eh_compiled.fetch_add(1, Ordering::Relaxed);
                            }
                            code_bytes.fetch_add(len, Ordering::Relaxed);
                            if n % 10_000 == 0 {
                                eprintln!("[cf-aot] progress: {n}/{total_candidates} functions compiled...");
                            }
                        }
                        Ok(Ok(None)) => {
                            decode_skipped.fetch_add(1, Ordering::Relaxed);
                        }
                        Ok(Err(())) => {
                            compile_skipped.fetch_add(1, Ordering::Relaxed);
                        }
                        Err(_) => {
                            panics_caught.fetch_add(1, Ordering::Relaxed);
                        }
                    }
                    if batch.len() >= 64 {
                        let mut w = writer.lock().unwrap();
                        for (bva, bflags, bcc) in batch.drain(..) {
                            let _ = write_record(&mut *w, bva, bflags, &bcc);
                        }
                    }
                }
                if !batch.is_empty() {
                    let mut w = writer.lock().unwrap();
                    for (bva, bflags, bcc) in batch.drain(..) {
                        let _ = write_record(&mut *w, bva, bflags, &bcc);
                    }
                }
            });
        }
    });

    {
        use std::io::Write;
        let mut w = writer.lock().unwrap();
        w.flush().map_err(|e| format!("flush output: {e}"))?;
    }

    Ok(AotStats {
        total_candidates,
        compiled: compiled.load(Ordering::Relaxed),
        eh_compiled: eh_compiled.load(Ordering::Relaxed),
        decode_skipped: decode_skipped.load(Ordering::Relaxed),
        compile_skipped: compile_skipped.load(Ordering::Relaxed),
        panics_caught: panics_caught.load(Ordering::Relaxed),
        code_bytes: code_bytes.load(Ordering::Relaxed) as u64,
    })
}

fn usage() -> ! {
    eprintln!(
        "usage: cf-aot <CabinFactory-Win64-Shipping.exe> <output.bin> [--target aarch64|host] [--jobs N] [--base 0x140000000]"
    );
    std::process::exit(2);
}

fn main() {
    let args: Vec<String> = env::args().skip(1).collect();
    if args.len() < 2 {
        usage();
    }
    let input = PathBuf::from(&args[0]);
    let output = PathBuf::from(&args[1]);
    let mut use_aarch64 = true;
    let mut jobs = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(4);
    let mut base = DEFAULT_BASE;

    let mut i = 2;
    while i < args.len() {
        match args[i].as_str() {
            "--target" => {
                i += 1;
                let t = args.get(i).unwrap_or_else(|| usage());
                use_aarch64 = match t.as_str() {
                    "aarch64" | "arm64" => true,
                    "host" => false,
                    _ => usage(),
                };
            }
            "--jobs" => {
                i += 1;
                jobs = args
                    .get(i)
                    .and_then(|s| s.parse::<usize>().ok())
                    .unwrap_or_else(|| usage());
            }
            "--base" => {
                i += 1;
                let s = args.get(i).unwrap_or_else(|| usage());
                base = u64::from_str_radix(s.trim_start_matches("0x").trim_start_matches("0X"), 16)
                    .unwrap_or_else(|_| usage());
            }
            _ => usage(),
        }
        i += 1;
    }

    let t0 = Instant::now();
    let raw = fs::read(&input).unwrap_or_else(|e| {
        eprintln!("[cf-aot] failed to read {}: {e}", input.display());
        std::process::exit(1);
    });
    match compile_pe64_aot(&raw, base, &output, use_aarch64, jobs) {
        Ok(st) => {
            let out_len = fs::metadata(&output).map(|m| m.len()).unwrap_or(0);
            eprintln!(
                "[cf-aot] done in {:.1}s: compiled={}/{} (eh={}, decode_skip={}, compile_skip={}, panics={}) code={:.1} MiB bundle={:.1} MiB -> {}",
                t0.elapsed().as_secs_f64(),
                st.compiled,
                st.total_candidates,
                st.eh_compiled,
                st.decode_skipped,
                st.compile_skipped,
                st.panics_caught,
                st.code_bytes as f64 / (1024.0 * 1024.0),
                out_len as f64 / (1024.0 * 1024.0),
                output.display()
            );
            if st.compiled == 0 {
                eprintln!("[cf-aot] error: 0 functions compiled");
                std::process::exit(1);
            }
        }
        Err(e) => {
            eprintln!("[cf-aot] error: {e}");
            std::process::exit(1);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use cfjit::arena::{CodeTable, WxArena};
    use cfjit::cache::load_from_slice;

    /// Build a minimal valid PE64 binary in memory containing two x86-64 functions
    /// in `.text` (0x1000) and a `.pdata` RUNTIME_FUNCTION table in `.pdata` (0x2000).
    fn synthetic_pe64() -> Vec<u8> {
        let mut raw = vec![0u8; 0x3000];
        // DOS header
        raw[0..2].copy_from_slice(b"MZ");
        wr32(&mut raw, 0x3c, 0x80);
        // PE header at 0x80
        raw[0x80..0x84].copy_from_slice(b"PE\0\0");
        raw[0x84..0x86].copy_from_slice(&0x8664u16.to_le_bytes()); // AMD64
        raw[0x86..0x88].copy_from_slice(&2u16.to_le_bytes()); // 2 sections
        raw[0x94..0x96].copy_from_slice(&240u16.to_le_bytes()); // SizeOfOptionalHeader
        // Optional header at 0x98
        let opt = 0x98;
        raw[opt..opt + 2].copy_from_slice(&0x20bu16.to_le_bytes()); // PE32+
        wr32(&mut raw, opt + 16, 0x1000); // AddressOfEntryPoint
        wr64(&mut raw, opt + 24, DEFAULT_BASE); // ImageBase
        wr32(&mut raw, opt + 56, 0x3000); // SizeOfImage
        wr32(&mut raw, opt + 60, 0x200); // SizeOfHeaders
        wr32(&mut raw, opt + 108, 16); // NumberOfRvaAndSizes
        // DataDirectory[3] = Exception Directory (.pdata at 0x2000, 2 entries = 24 bytes)
        wr32(&mut raw, opt + 112 + 3 * 8, 0x2000);
        wr32(&mut raw, opt + 112 + 3 * 8 + 4, 24);

        // Section 0: .text at RVA 0x1000, raw 0x1000, size 0x1000, RX
        let s0 = opt + 240;
        raw[s0..s0 + 5].copy_from_slice(b".text");
        wr32(&mut raw, s0 + 8, 0x1000);
        wr32(&mut raw, s0 + 12, 0x1000);
        wr32(&mut raw, s0 + 16, 0x1000);
        wr32(&mut raw, s0 + 20, 0x1000);
        wr32(&mut raw, s0 + 36, 0x6000_0020);
        // Section 1: .pdata at RVA 0x2000, raw 0x2000, size 0x1000, R
        let s1 = s0 + 40;
        raw[s1..s1 + 6].copy_from_slice(b".pdata");
        wr32(&mut raw, s1 + 8, 0x1000);
        wr32(&mut raw, s1 + 12, 0x2000);
        wr32(&mut raw, s1 + 16, 0x1000);
        wr32(&mut raw, s1 + 20, 0x2000);
        wr32(&mut raw, s1 + 36, 0x4000_0040);

        // fn1 at 0x1000: mov eax, 42; add eax, ecx; ret
        let fn1: &[u8] = &[0xB8, 42, 0, 0, 0, 0x01, 0xC8, 0xC3];
        raw[0x1000..0x1000 + fn1.len()].copy_from_slice(fn1);
        // fn2 at 0x1020: xor eax, eax; inc eax; ret
        let fn2: &[u8] = &[0x31, 0xC0, 0xFF, 0xC0, 0xC3];
        raw[0x1020..0x1020 + fn2.len()].copy_from_slice(fn2);

        // .pdata entries
        wr32(&mut raw, 0x2000, 0x1000);
        wr32(&mut raw, 0x2004, 0x1000 + fn1.len() as u32);
        wr32(&mut raw, 0x2008, 0);
        wr32(&mut raw, 0x200c, 0x1020);
        wr32(&mut raw, 0x2010, 0x1020 + fn2.len() as u32);
        wr32(&mut raw, 0x2014, 0);

        raw
    }

    #[test]
    fn aot_cross_compiles_pe64_to_aarch64_and_host_roundtrip() {
        let pe = synthetic_pe64();
        let tmp_arm64 = env::temp_dir().join("cf_aot_test_arm64.bin");
        let st_arm = compile_pe64_aot(&pe, DEFAULT_BASE, &tmp_arm64, true, 2)
            .expect("aarch64 AOT compile failed");
        assert_eq!(st_arm.compiled, 2);
        assert!(st_arm.code_bytes > 0);
        let arm_bytes = fs::read(&tmp_arm64).unwrap();
        assert_eq!(&arm_bytes[0..8], b"CABINFJ1");
        let _ = fs::remove_file(&tmp_arm64);

        // Also compile for host ISA and verify `load_from_slice` loads both records cleanly.
        let tmp_host = env::temp_dir().join("cf_aot_test_host.bin");
        let st_host = compile_pe64_aot(&pe, DEFAULT_BASE, &tmp_host, false, 2)
            .expect("host AOT compile failed");
        assert_eq!(st_host.compiled, 2);
        let host_bytes = fs::read(&tmp_host).unwrap();
        let arena = WxArena::new();
        let table = CodeTable::new();
        let loaded = load_from_slice(&host_bytes, pe.len() as u64, &arena, &table);
        assert_eq!(loaded, 2);
        assert!(table.get_tagged(DEFAULT_BASE + 0x1000).is_some());
        assert!(table.get_tagged(DEFAULT_BASE + 0x1020).is_some());
        let _ = fs::remove_file(&tmp_host);
    }
}
