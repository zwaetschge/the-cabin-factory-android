# Changelog

## 0.1.0 (2026-12-06) — Clean-Room On-Device Cranelift Lazy JIT

- **Initial Android `arm64-v8a` release** for *The Cabin Factory* (Unreal Engine 5.4, Win64, Direct3D 11 `PCD3D_SM5`).
- **Clean-Room Lazy JIT Engine (`jit/`)**:
  - Compiles x86-64 `.pdata` functions on-device via Cranelift directly to ARM64 machine code with zero lifted game code or game assets in the APK (`0` lifted symbols).
  - Persistent ASLR-safe relocatable disk cache (`cfjit-v1-aarch64-<sha16>.bin`) keyed on the `.text` section hash for instant warm boots.
  - Full SSE2/SSE3/SSSE3/SSE4.1/SSE4.2 ISA lowering (`movddup`, `movsldup`, `movshdup`, `addsubps`/`addsubpd`, `lddqu`, `movntdqa`, `phadd*`/`phsub*`, `pmaddubsw`, `pmulhrsw`, `psign*`, `phminposuw`, `crc32`, plus 8/16/32/64-bit `MUL`/`IMUL`/`DIV`/`IDIV`).
  - Version-agnostic support for both **Steam** (transparent in-memory SteamStub 3.1 x64 OEP restore, AppID `3311740`) and **DRM-free** PC installations without modifying original game files on disk.
- **Win64 & Unreal Engine 5.4 Runtime (`runtime/src/`):**
  - Direct3D 11 & DXGI over Vulkan via DXVK Native 1.9.2b (`-d3d11 -nosplash`), with Android/Adreno fixes:
    - Fence-backed `DxvkGpuEvent` (`isInUse(DxvkAccess::Write)`) replacing broken Adreno host `vkGetEventStatus` polling.
    - Opaque swapchain present alpha (`o_color.a = 1.0f`) so Android SurfaceFlinger displays UE 5.4's `DXGI_FORMAT_R10G10B10A2_UNORM` Tonemapper output (which writes `alpha = 0`).
    - Version-agnostic in-memory `r.AntiAliasingMethod=2` (`ECVF_ReadOnly`) TAA pin + automatic `Engine.ini`/`GameUserSettings.ini` seeding on launch to bypass Adreno's 475–1185 ms stall on UE 5.4 TSR's 1024-thread, 75–207-barrier `TSRRejectShadingCS` shader.
  - Exact MSVC x64 `MSVCP140` `basic_streambuf`/`basic_ios`/`basic_ostream`/`std::cerr` layout and virtual dispatch.
  - POSIX loopback Winsock + `WSACreateEvent`/`WSAWaitForMultipleEvents` for `FCurlHttpManager`.
  - Native XAudio2.9 software stereo mixer with `WAVEFORMATEXTENSIBLE` IEEE-float support, `IXAudio2VoiceCallback::OnBufferEnd` streaming delivery, and smooth SDL3/AAudio background lifecycle.
  - Full XInput hardware gamepad + auto-hiding touch `PadView` + first-person look/tap + keyboard input.
- **Bilingual Android Launcher (EN/DE):**
  - Automatic English (`res/values/strings.xml`) and German (`res/values-de/strings.xml`) UI following system language.
  - Folder import (SAF), ZIP/ZIP64 companion data pack extraction (`FileChannel`), resolution cap toggle (`1280` px default), and *Clear JIT Cache* button.
- **Device Verification (Odin 3 · Snapdragon 8 Elite / Adreno 830):**
  - Locked **60.0 FPS** in 3D gameplay at 1280×720 Medium/High TAA (`p50 = 16.6 ms`, `p95 = 18.3–18.6 ms`, `p99 = 18.8–19.7 ms`, `max = 19.0–19.9 ms`), live audio (`peak 0.59–0.98`), ~4–6 s warm boot, ~1.06 GB PSS, clean background/resume lifecycle.
