# The Cabin Factory for Android (Clean-Room Lazy JIT & Self-Build AOT)

<p align="center">
  <img src="docs/icon_512.png" width="128" alt="The Cabin Factory Android icon" />
</p>

*[Deutsche Version](README.de.md)*

An independent, clean-room **Dual-Mode** compatibility port (**Prebuilt Clean-Room Lazy JIT** + **Reproducible Self-Build ARM64 AOT with Lazy-JIT Fallback**) for **The Cabin Factory** (Unreal Engine 5.4, Win64, Direct3D 11 `PCD3D_SM5`) on Android (`arm64-v8a`, Vulkan 1.1+).

> **Legal / Clean-Room Notice:** This repository and its released Lazy-JIT APK contain **zero** copyrighted game code, zero lifted game symbols, and zero game assets. You must supply the files from your own legal PC copy of *The Cabin Factory* (Steam or DRM-free).

---

## Features

- **Dual-Mode Execution (Lazy JIT + Self-Build AOT):**
  - **Prebuilt Clean-Room Lazy JIT (`./build.sh --lazy`):** Decodes and compiles x86-64 `.pdata` functions on demand into native ARM64 machine code (`0` lifted game symbols in `libmain.so`).
  - **Self-Build AOT (`./build.sh "/path/to/The Cabin Factory"`):** Cross-compiles all `.pdata` functions, OEP (including unencrypted SteamStub 3.1 OEP recovery), TLS callbacks, exports, and direct-call leaf functions of your own `CabinFactory-Win64-Shipping.exe` ahead of time on your PC via Cranelift (`cf-aot`) into native ARM64 machine code embedded in `libmain.so` — eliminating first-run shader/JIT compilation stutter while keeping automatic **Lazy-JIT fallback** for any unharvested/dynamic target.
- **Persistent ASLR-Safe Disk Cache:** Compiled functions are cached in `Android/data/ch.plum.cabinfactory/files/user/jit_cache/` (`cfjit-v1-aarch64-<sha16>.bin`) keyed on the `.text` section hash for ~4–6 second warm boots. Includes a **Clear JIT Cache** button in the launcher.
- **Version-Agnostic (Steam & DRM-Free):** Works with both Steam (transparent in-memory SteamStub 3.1 x64 OEP restore, leaving disk files untouched) and DRM-free PC installations.
- **Direct3D 11 → Vulkan (Mobile-Tuned Lumen GI & TAA on Adreno):** Runs UE 5.4's cooked `PCD3D_SM5` shaders via DXVK Native 1.9.2b (`-d3d11 -nosplash`), with fence-backed `DxvkGpuEvent`, opaque swapchain present alpha (`o_color.a = 1.0f`), automatic TAA (`r.AntiAliasingMethod=2`) to avoid Adreno's TSR barrier stall, static MetaHuman Groom hair (`r.HairStrands.Simulation=0`), and a mobile-tuned Lumen High + 1-ray VSM profile (`Scalability.ini` / `Engine.ini`) for high FPS and lower GPU load.
- **Zero-Stutter Native Audio:** Low-jitter XAudio2.9 software stereo mixer (256-frame quantum, condvar wakeup, 64-buffer queue, `WAVEFORMATEXTENSIBLE` float support, `IXAudio2VoiceCallback::OnBufferEnd` streaming) over SDL3/AAudio (`0` underruns).
- **Controls:** Native XInput hardware gamepad support, auto-hiding on-screen touch overlay (`PadView`), optional **Gyro Aiming** (`Off | While Aiming (L2/LT) | Always On`, sensitivity `50%–200%`), touch drag first-person look, tap-to-click UI, and USB/Bluetooth keyboard support.
- **Vulkan Driver Manager (On-Demand `DD-Turnip-Emu` & Custom SAF):** 1-tap SHA-256-verified downloader/updater for `Droid-Deck/Drivers` (`DD-Turnip-Emu`), custom Adrenotools `.zip`/`.so` import, `Auto | Turnip | System | Custom` selection, pre-flight `minApi`/page-size checks, and `.vk_boot_pending` crash-guard fallback.
- **Bilingual Launcher (EN/DE):** Automatically follows Android system language (English default, German `values-de`), with SD-card auto-detection (`getExternalFilesDirs`), 1-tap Copy Log, and Export Log for GitHub (SAF).

---

## Screenshots & Verified Performance (Odin 3 · Snapdragon 8 Elite / Adreno 830)

| Title Screen | Elevator Mirror (Lumen GI + Groom Hair) |
|---|---|
| ![Title Screen](docs/screen_title.png) | ![Elevator Mirror](docs/screen_elevator.png) |

| Cabin 1 Porch & Factory (Lumen GI) | Bilingual Launcher (DE/EN) |
|---|---|
| ![Cabin 1 Porch](docs/screen_factory.png) | ![Launcher](docs/screen_launcher.png) |

- **Framerate (1280×720, Mobile-Tuned UE 5.4 Lumen High GI & Reflections, TAA):** **56–60 FPS** on the factory floor and Cabin 1 (**67–72 % GPU load**), **49–50 FPS** in the double-rendered elevator mirror scene (**81 % GPU load**), **60 FPS** in menus.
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

1. Download and install `TheCabinFactory-Android-Lazy-0.1.4.apk` from [Releases](../../releases).
2. Open **The Cabin Factory** and import your PC copy using one of three methods:
   - **Choose Folder:** Select your PC game folder directly via Android's folder picker.
   - **Choose Data Pack (ZIP):** Select a ZIP/ZIP64 archive of your PC game folder (or place it in `Android/obb/ch.plum.cabinfactory/` for automatic unpacking).
   - **USB Copy:** Copy the game folder directly into `Android/data/ch.plum.cabinfactory/files/game/`.
3. Tap **Play**. The first launch compiles UE 5.4 functions & Vulkan pipelines on-device; subsequent launches reuse the cached JIT code and DXVK state cache.

---

## Building from Source (Dual-Mode)

Requires Docker (Linux, macOS, or Windows via WSL2 / Git Bash).

### Option A: Clean-Room Lazy JIT APK (no game files required at build time)

```sh
./build.sh --lazy
```

Produces `out/TheCabinFactory-Android-Lazy-<version>.apk` (`0` game-derived symbols or bytes).

### Option B: Self-Build AOT APK (with Lazy-JIT fallback, from your own PC copy)

Pass your PC installation folder (or `CabinFactory-Win64-Shipping.exe` directly). Your game files are mounted read-only inside Docker and never modified or committed:

```sh
./build.sh "/path/to/The Cabin Factory"
# or directly:
./build.sh "/path/to/CabinFactory-Win64-Shipping.exe"
```

On Windows (WSL2), pass the `/mnt/c/...` path inside your WSL2 shell (for example `./build.sh "/mnt/c/Program Files (x86)/Steam/steamapps/common/The Cabin Factory"`).

`tools/build.sh` runs `cf-aot` across all host CPU cores to cross-compile the game's x86-64 functions to native ARM64 (`build/aot/cf_aot_arm64.bin`), links the AOT bundle into `libmain.so` alongside the Lazy-JIT fallback, and outputs `out/TheCabinFactory-Android-AOT-<version>.apk` + `out/SHA256SUMS.txt`. Lower RAM? Use `JOBS=4 ./build.sh ...`.

---

## License & Credits

Clean-room runtime, launcher, and JIT glue are released under the [MIT License](LICENSE). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for Cranelift, `iced-x86`, DXVK Native, and SDL3 licenses.
