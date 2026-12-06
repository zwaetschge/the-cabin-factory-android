# Recompilation Status — The Cabin Factory (Android Clean-Room Lazy JIT)

## Overview
- **Game:** *The Cabin Factory* (International Cat Studios / Future Friends Games)
- **Engine:** Unreal Engine 5.4 (`CabinFactory-Win64-Shipping.exe`, Win64 PE32+, Direct3D 11 `PCD3D_SM5` + `PCD3D_SM6`)
- **Mode:** Clean-Room On-Device Cranelift Lazy JIT (`arm64-v8a` on Android, `x86_64` on Linux host)
- **Lifted Symbols in APK:** `0` (zero copyrighted game code or assets shipped)
- **Supported Copies:** Version-agnostic — both Steam (transparent in-memory SteamStub 3.1 x64 OEP restore, AppID `3311740`) and DRM-free PC installations verified.

## Key Engineering Milestones
1. **Transparent SteamStub 3.1 x64 Loader (`runtime/src/modules.c`):** Detects unencrypted SteamStub 3.1 (`.bind`) in memory and restores the original entry point (`0x148ae1310 -> 0x14623ae10`) without touching disk files; DRM-free builds (`0x1462308f0`) load directly.
2. **Cranelift Lazy JIT ISA & Cache Fixes (`jit/src/`):**
   - `.text`-only PE SHA-16 cache key (ASLR-safe, deterministic disk cache hits across restarts).
   - Fixed 8-bit and 16-bit `MUL`/`IMUL`/`DIV`/`IDIV` lowering in `lower.rs` (required by UE 5.4's `libpng` decoder).
   - Added complete SSE3/SSSE3/SSE4.1/SSE4.2 lowering in `lower_ext.rs` (`movddup`, `movsldup`, `movshdup`, `addsubps`/`addsubpd`, `lddqu`, `movntdqa`, `phadd*`/`phsub*`, `pmaddubsw`, `pmulhrsw`, `psign*`, `phminposuw`, `crc32`).
   - Lock-free signal-safe `CodeTable::lookup_host_pc` for crash diagnostics.
3. **UE 5.4 Runtime Compatibility (`runtime/src/`):**
   - Exact MSVC x64 `MSVCP140` `basic_streambuf`/`basic_ios`/`basic_ostream`/`std::cerr` layout and virtual `overflow` dispatch (`ue5_compat.c`).
   - Fixed `GetRawInputDeviceInfoA` ANSI vs UTF-16 buffer overflow (`user32.c`).
   - POSIX loopback Winsock + Win32 manual-reset `WSACreateEvent`/`WSAWaitForMultipleEvents` + `ioctlsocket` ordinal `#10` for `FCurlHttpManager` (`win_extra.c`, `k32_sync.c`).
   - CPUID leaf 1 ECX SSE4.2 + CMPXCHG16B feature bits (`w64_jit.c`).
   - `dbghelp.dll!ImageNtHeader`, `_getcwd`/`_wgetcwd`, `ole32.dll!IIDFromString`, `GDI32.dll!CreateRectRgn`/`PtInRegion`.
   - XAudio2.9 `WAVEFORMATEXTENSIBLE` IEEE-float support + `IXAudio2VoiceCallback::OnBufferEnd` streaming delivery (`xaudio2.c`) over smooth SDL3/AAudio (`android_main.c`).
4. **Graphics (`gfx/hp_d3d11.cpp`, `gfx/dxvk/prepare.py`, `runtime/src/modules.c`, `android/native/android_main.c`):**
   - Direct3D 11 (`-d3d11 -nosplash`, `PCD3D_SM5` cooked shaders) over DXVK Native 1.9.2b Vulkan 1.1+.
   - Fence-backed `DxvkGpuEvent` (`isInUse(DxvkAccess::Write)`) eliminating Adreno `vkGetEventStatus` stalls.
   - Opaque swapchain present alpha (`o_color.a = 1.0f`) fixing Android SurfaceFlinger hiding UE 5.4's `DXGI_FORMAT_R10G10B10A2_UNORM` 3D Tonemapper output (`alpha = 0`).
   - Version-agnostic in-memory `r.AntiAliasingMethod=2` (`ECVF_ReadOnly`) TAA pin + per-launch `Engine.ini` refresh & first-launch `GameUserSettings.ini` defaults, eliminating Adreno 830's 475–1185 ms stall on UE 5.4 TSR's 1024-thread, 75–207-barrier `TSRRejectShadingCS`.

## Verification Status
- **Host Linux x86-64 Lazy JIT:**
  - Steam copy (`sha16=f408c8126e357a8b`, `pdata=430814`): Boots cleanly, 131,000+ functions compiled & cached (`167 MB`), D3D11 `0xb000` device + swapchain presented, XAudio2.9 48 kHz stereo float audio active, reaches main menu (`EXIT=0`).
  - DRM-free copy (`sha16=22db0a1ba12e7547`, `pdata=430584`): Cold-JIT boots cleanly to D3D11 `0xb000` (`EXIT=0`).
- **Android `arm64-v8a` (`ch.plum.cabinfactory`) — Verified on Odin 3 (Snapdragon 8 Elite / Adreno 830):**
  - Clean-Room APK `0.1.0` (`3.9 MB`, `0` lifted symbols, 16 KB page-size aligned, EN/DE bilingual launcher, SHA-256 `2d8a1435284289682051b5392380a861f170ed4bd7820e664d4f866542f182d0`).
  - **60.0 FPS locked** in 3D gameplay (1280×720, UE 5.4 Medium/High, TAA): `p50 = 16.6 ms`, `p95 = 18.3–18.6 ms`, `p99 = 18.8–19.7 ms`, `max = 19.0–19.9 ms` (`150/150` frames `< 20 ms`).
  - **Audio:** XAudio2.9 48 kHz stereo float over SDL3/AAudio verified (`peak 0.593 / 0.983 / 0.863`).
  - **Controls & Lifecycle:** Title menu tap, first-person touch camera look, warm boot (~4–6 s, `149.3 MB` ARM64 JIT cache), ~1.06 GB PSS / 1.20 GB RSS, and background/resume (`KEYCODE_HOME` → relaunch back to 60 FPS) all verified.
