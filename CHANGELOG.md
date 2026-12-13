# Changelog

## 0.1.4 (2026-12-13) — On-Demand `DD-Turnip-Emu`, Gyro Aiming, Plum Branding, 16-KiB Packaging & Dual-Mode AOT

- **On-Demand `Droid-Deck/Drivers` (`DD-Turnip-Emu`) & Custom Vulkan Driver Support (`CustomDriverManager.java`, `vk_driver.cpp`):**
  - Removed any bundled `libvulkan_turnip.so` from `jniLibs/` (clean 15 MB APK, zero GPL-3.0 bundling).
  - Added 1-tap `Download / Update DD-Turnip` in the Launcher (fetches latest `DD-Turnip-Emu-v*.zip` + mandatory `.sha256` verification into `files/drivers/dd-turnip-<ver>/`, preserving `meta.json`, `NOTICE`, and `LICENSES/`), alongside `Auto | Turnip (DD-Turnip) | System | Custom (SAF .zip/.so)`.
  - Pre-flight ELF64 AArch64, `meta.json` `minApi`, and `PT_LOAD` page-size alignment checks plus `.vk_boot_pending` crash-guard fallback to System Vulkan and single-line active driver/Mesa version logging in `vk_driver_last.txt` and Copy/Export Log headers.
  - Hardware-tuned `Auto` mode: prefers on-demand `DD-Turnip-Emu` on Adreno 6xx/7xx and System Qualcomm Vulkan on Adreno 8xx (a830/a840) after live Odin 3 testing showed Mesa Turnip 27 producing 32×32 Lumen ScreenProbeGather tile artifacts in UE 5.4 DXVK 1.9.2b (`Turnip` and `Custom` remain selectable manually); Mali/Immortalis/Xclipse stay on System. Added `d3d11.floatControls = False` in `dxvk.conf`.
- **Gyro Aiming & Input Polish (`CabinActivity.java`, `PadView.java`, `Launcher.java`):**
  - Added optional **Gyro Aiming** in the Launcher (EN + DE, default Off: `Off | While Aiming (L2/LT) | Always On`, sensitivity `50%–200%`, orientation-aware `Sensor.TYPE_GYROSCOPE` with `0.03 rad/s` deadzone and clean `onPause` unregister; hidden on devices without a gyroscope).
  - Added `FLAG_KEEP_SCREEN_ON`, display cutout support, Xiaomi/POCO phantom-gamepad sensor filtering, automatic touch-overlay hiding on physical gamepad input, and dedicated `:game` process teardown for clean relaunches without Force Stop.
- **Launcher Branding, SD-Card Support, 16-KiB Alignment & Diagnostics:**
  - Added official trimmed transparent **Plum Productions** logo (`res/drawable-nodpi/plum_productions_logo.png`, `1086×933`) in a responsive `186 dp` Top-Hero layout clickable to `https://github.com/zwaetschge`, plus Android 15 edge-to-edge system-bar inset padding.
  - Added removable microSD auto-discovery (`getExternalFilesDirs`) and 1-tap **Copy Log (100 Lines)** + **Export Log (GitHub)** via SAF (`ACTION_CREATE_DOCUMENT`).
  - Enabled 16-KiB ELF & APK packaging (`-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`, `useLegacyPackaging = false`, `zipalign -P 16 4`) and v2+v3 signing (`--v4-signing-enabled false`, same persistent signing key, `versionCode = 6`).
- **Dual-Mode Self-Build AOT (`tools/build.sh`, `jit/src/bin/cf_aot.rs`):**
  - Reproducible Docker Self-Build ARM64 AOT path (`./build.sh "/path/to/The Cabin Factory"`) with automatic Lazy-JIT fallback alongside the prebuilt clean-room Lazy-JIT APK (`0` lifted symbols).
- **Device Verification (Odin 3 · Snapdragon 8 Elite / Adreno 830, Android 15):**
  - Verified 1-tap `DD-Turnip-Emu v1.6.0` (`Mesa 27.0.0-devel git-dbfb907dbf`) SHA-256 download & `.vk_boot_pending` clear, `186 dp` Plum Productions logo legibility, artifact-free **48.3 FPS** 3D elevator mirror scene in `Auto` mode (`System Vulkan 1.3.284`), exact **48.0 kHz** AAudio MMAP (`peak 0.581`, `q 3328..4096`, `0` underruns), touch look, and clean Background → Resume 3D recovery.

## 0.1.3 (2026-12-06) — GPU, Lumen & Thermal Performance Optimization

- **Mobile-Tuned Lumen High Profile (`android/native/android_main.c`):**
  - Switched default scalability from **Lumen Ultra (`3`)** at `100 %` scale to **Lumen High (`2`)** + **Lumen High Reflections (`2`)** at **`67 %` TAA-upscaled internal resolution** (with High textures/view distance/TAA and Medium shadows/effects/post-process), plus automatic one-time migration (`.cfg_perf_v3`) for existing installs.
  - Added tuned `Saved/Config/Windows/Scalability.ini` and `Engine.ini` overrides for Adreno mobile GPUs:
    - Lumen GI: Global-SDF-only tracing (`r.Lumen.TraceMeshSDFs=0`), 4× sparser Screen Probe Gather (`DownsampleFactor=32`, `TracingOctahedronResolution=4`, `SpatialFilterNumPasses=1`, `ShortRangeAO=0`), reduced Surface Cache radiosity & update overhead (`ProbeSpacing=8`, `HemisphereProbeResolution=2`, `DirectLighting/Radiosity.UpdateFactor=64`) while preserving `ScreenTraces=1` for full ceiling/interior bounce light.
    - Lumen Reflections: quarter-res temporally accumulated traces (`DownsampleFactor=4`, `MaxRoughnessToTrace=0.50`, `FrontLayer.Allow=0`).
    - Virtual Shadow Maps kept GPU-driven (avoiding `RenderThread` CPU stalls) with 1-ray SMRT (`SMRT.RayCount*=1`, `ResolutionLodBias*=2.0`, `MaxPhysicalPages=512`), plus disabled motion blur/DoF/lens flare/chromatic aberration/redundant SSAO, 1× HairStrands visibility MSAA (`SamplePerPixel=1`, `Voxelization=0`), and `r.Nanite.MaxPixelsPerEdge=2`.
- **DXVK Pipeline Efficiency (`android/native/android_main.c`):**
  - Re-enabled `d3d11.relaxedBarriers = True` (verified artifact-free with Lumen) and added `d3d11.constantBufferRangeCheck = False`.
- **Zero JIT Cache Recompilation:** No PE/JIT changes — upgrading players reuse their existing ARM64 JIT disk cache immediately.
- **Device Verification (Odin 3 · Snapdragon 8 Elite / Adreno 830):**
  - GPU utilization dropped from **99 % (thermal-throttled)** to **67–72 %** on the factory floor / **81–82 %** in the double-rendered elevator mirror.
  - **56–60 FPS** on factory floor & Cabin 1, **49–50 FPS** in elevator mirror, **60 FPS** in title menu, exact **48.0 kHz** audio (`q = 3328..4096`, `qlow = 0`, `underruns = 0`).

## 0.1.2 (2026-12-06) — True Zero-Chop AAudio MMAP & Adaptive Audio Queue

- **Root-Cause Fix for Choppy Audio (`android/native/android_main.c`, `runtime/src/xaudio2.c`):**
  - Diagnosed why v0.1.1 audio still dropped to ~39.5 kHz (~18% silence chops) under 3D load: with `SDL_HINT_ANDROID_LOW_LATENCY_AUDIO=0`, Android AudioFlinger returned `frameCount = 5766` and SDL3 chose a 60 ms pull size (`device->sample_frames = 2883`). When SDL3 performed two back-to-back pulls (`5766` frames) against v0.1.1's `TARGET_Q = 3584`, `g_astream` drained to `0` and SDL3 padded the remainder with silence.
  - Enabled AAudio low-latency MMAP playback by default (`SDL_HINT_ANDROID_LOW_LATENCY_AUDIO=1`, overrideable via `W64_AUDIO_LL=0`), querying the real device pull size via `SDL_GetAudioDeviceFormat` (`768` frames / `16 ms` on Odin 3).
  - Made `xa_mixer_thread` adapt its queue target to `max(4096, dev_frames * 3)` with `nice -16` (`ANDROID_PRIORITY_AUDIO`) and `2 ms` wakeup cadence — guaranteeing zero underflows on both MMAP low-latency devices (`q = 3328..4096`) and non-MMAP fallback devices (`q = 2886..8904`).
  - **Device Verification (Odin 3 · Snapdragon 8 Elite / Adreno 830):** Exact **48.000 kHz** continuous audio delivery (`239,616–240,384` frames per 5.00 s window, `q = 3328..4096`, `qlow = 0`, `underruns = 0`) across 3D gameplay and voiceover.

## 0.1.1 (2026-12-06) — Audio, Lumen Lighting & Groom Hair Fixes

- **Zero-Stutter XAudio2.9 Streaming Mixer (`runtime/src/xaudio2.c`):**
  - Rewrote the software audio mixer to eliminate periodic stutter/glitches during UE 5.4 voice streaming and shader/JIT spikes:
    - Expanded per-voice buffer queue (`XA_MAX_BUFS` `16 → 64`), raised mixer thread priority (`setpriority(-10)`), and switched to a `CLOCK_MONOTONIC` condvar woken immediately on `SubmitSourceBuffer`/`Start`.
    - Matched the mix quantum (`256` frames = `5.33 ms`, exact divisor of UE 5.4's `1024`-frame buffers) with a 75 ms SDL3 target queue (`3584` frames) and eliminated zero-padding block injection when waiting on callbacks.
    - Fixed a 1-sample zero gap at every buffer boundary and switched to immediate buffer retirement + SDL3 push before firing `IXAudio2VoiceCallback::OnBufferEnd`.
    - Verified on Odin 3: continuous 48 kHz streaming with **`0` underruns and `0` waits** across gameplay.
- **Lumen Global Illumination & Reflections (`android/native/android_main.c`):**
  - Disabled `d3d11.relaxedBarriers` (`d3d11.relaxedBarriers = False`) in `dxvk.conf`: strict UAV/compute barriers prevent missing indirect bounce lighting in UE 5.4 Lumen Screen Probe Gather on Adreno 830.
  - Upgraded default `GameUserSettings.ini` scalability to **`sg.GlobalIlluminationQuality=3` (Lumen Ultra)** and **`sg.ReflectionQuality=2` (Lumen High)**, plus a one-time automatic upgrade migration (`.cfg_lumen_v1`) for existing v0.1.0 installs.
- **MetaHuman Groom Hair Fix (`runtime/src/modules.c`, `android/native/android_main.c`):**
  - Generalized the clean-room version-agnostic UTF-16LE CVar RAM scan to pin `r.HairStrands.Simulation=0` (`ECVF_ReadOnly`, alongside `r.AntiAliasingMethod=2`), plus `Engine.ini` seeding.
  - Fixes the Adreno 830 / DXVK compute explosion of Niagara GPU HairStrands XPBD simulation (which previously turned Glenda's hair in the elevator mirror into a wild frizz cloud) while preserving full UE 5.4 Groom hair rendering and CPU Chaos cloth physics. Override with `W64_HAIR_SIM=1` if desired.
- **Device Verification (Odin 3 · Snapdragon 8 Elite / Adreno 830):**
  - Clean MetaHuman Groom hair, full Lumen GI/reflections (elevator mirror, factory floor, cabin porch & interior), **38–40 FPS** in elevator / **46–60 FPS** in factory & Cabin 1 at 1280×720, and **0 audio underruns / 0 waits**.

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
