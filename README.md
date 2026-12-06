# The Cabin Factory for Android (Clean-Room Lazy JIT)

<p align="center">
  <img src="docs/icon_512.png" width="128" alt="The Cabin Factory Android icon" />
</p>

*[Deutsche Version](README.de.md)*

An independent, clean-room **on-device x86-64 → ARM64 Cranelift Lazy JIT** compatibility port for **The Cabin Factory** (Unreal Engine 5.4, Win64, Direct3D 11 `PCD3D_SM5`) on Android (`arm64-v8a`, Vulkan 1.1+).

> **Legal / Clean-Room Notice:** This repository and its released APK contain **zero** copyrighted game code, zero lifted game symbols, and zero game assets. You must supply the files from your own legal PC copy of *The Cabin Factory* (Steam or DRM-free).

---

## Features

- **Clean-Room On-Device Cranelift Lazy JIT (`jit/`):** Decodes and compiles x86-64 `.pdata` functions on demand into native ARM64 machine code (`0` lifted game symbols in `libmain.so`).
- **Persistent ASLR-Safe Disk Cache:** Compiled functions are cached in `Android/data/ch.plum.cabinfactory/files/user/jit_cache/` (`cfjit-v1-aarch64-<sha16>.bin`) keyed on the `.text` section hash for ~4–6 second warm boots. Includes a **Clear JIT Cache** button in the launcher.
- **Version-Agnostic (Steam & DRM-Free):** Works with both Steam (transparent in-memory SteamStub 3.1 x64 OEP restore, leaving disk files untouched) and DRM-free PC installations.
- **Direct3D 11 → Vulkan (Lumen GI & TAA on Adreno):** Runs UE 5.4's cooked `PCD3D_SM5` shaders via DXVK Native 1.9.2b (`-d3d11 -nosplash`), with fence-backed `DxvkGpuEvent`, strict UAV/compute barriers (`d3d11.relaxedBarriers = False`) for full Lumen Global Illumination & Reflections, opaque swapchain present alpha (`o_color.a = 1.0f`), automatic TAA (`r.AntiAliasingMethod=2`) to avoid Adreno's TSR barrier stall, and static MetaHuman Groom hair (`r.HairStrands.Simulation=0`) to avoid GPU HairStrands compute explosion.
- **Zero-Stutter Native Audio:** Low-jitter XAudio2.9 software stereo mixer (256-frame quantum, condvar wakeup, 64-buffer queue, `WAVEFORMATEXTENSIBLE` float support, `IXAudio2VoiceCallback::OnBufferEnd` streaming) over SDL3/AAudio (`0` underruns).
- **Controls:** Native XInput hardware gamepad support, auto-hiding on-screen touch overlay (`PadView`), touch drag first-person look, tap-to-click UI, and USB/Bluetooth keyboard support.
- **Bilingual Launcher (EN/DE):** Automatically follows Android system language (English default, German `values-de`).

---

## Screenshots & Verified Performance (Odin 3 · Snapdragon 8 Elite / Adreno 830)

| Title Screen | Elevator Mirror (Lumen GI + Groom Hair) |
|---|---|
| ![Title Screen](docs/screen_title.png) | ![Elevator Mirror](docs/screen_elevator.png) |

| Cabin 1 Porch & Factory (Lumen GI) | Bilingual Launcher (DE/EN) |
|---|---|
| ![Cabin 1 Porch](docs/screen_factory.png) | ![Launcher](docs/screen_launcher.png) |

- **Framerate (1280×720, UE 5.4 Lumen Ultra GI + Lumen High Reflections, TAA):** **38–40 FPS** in the elevator mirror scene, **46–60 FPS** on the factory floor and inside Cabin 1 (or **60.0 FPS locked** with Global Illumination set to Medium/Off).
- **Warm-Cache Boot:** ~4–6 seconds from Play tap to interactive Title Screen (`156 MB` ARM64 JIT cache + `3.6 MB` Vulkan pipeline cache).
- **Audio & Lifecycle:** XAudio2.9 48.000 kHz stereo streaming over AAudio MMAP (`peak 0.42–1.00`, `q = 3328..4096`, **`0` low-queue events / `0` underruns**), ~1.06 GB PSS / 1.20 GB RSS, seamless background/resume.

---

## Requirements

- **Device:** Android 10+ (`minSdk 29`), `arm64-v8a`, Vulkan 1.1+ GPU, **12+ GB RAM recommended** (Unreal Engine 5.4).
- **Game Data:** Your own PC installation of *The Cabin Factory* (~3.5 GB), containing:
  - `CabinFactory/Binaries/Win64/CabinFactory-Win64-Shipping.exe`
  - `CabinFactory/Content/Paks/CabinFactory-Windows.{pak,ucas,utoc}` & `global.{ucas,utoc}`
  - `Engine/Content/...`

---

## Installation

1. Download and install `TheCabinFactory-Android-Lazy-0.1.2.apk` from [Releases](../../releases).
2. Open **The Cabin Factory** and import your PC copy using one of three methods:
   - **Choose Folder:** Select your PC game folder directly via Android's folder picker.
   - **Choose Data Pack (ZIP):** Select a ZIP/ZIP64 archive of your PC game folder (or place it in `Android/obb/ch.plum.cabinfactory/` for automatic unpacking).
   - **USB Copy:** Copy the game folder directly into `Android/data/ch.plum.cabinfactory/files/game/`.
3. Tap **Play**. The first launch compiles UE 5.4 functions & Vulkan pipelines on-device; subsequent launches reuse the cached JIT code and DXVK state cache.

---

## Building from Source

No copyrighted game files are needed to build the Clean-Room Lazy JIT APK:

```sh
./build.sh --lazy
```

The signed APK is written to `out/TheCabinFactory-Android-Lazy-0.1.2.apk` (requires Docker).

---

## License & Credits

Clean-room runtime, launcher, and JIT glue are released under the [MIT License](LICENSE). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for Cranelift, `iced-x86`, DXVK Native, and SDL3 licenses.
