# The Cabin Factory für Android (Clean-Room Lazy JIT & Self-Build AOT)

<p align="center">
  <img src="docs/icon_512.png" width="128" alt="The Cabin Factory Android Icon" />
</p>

*[English Version](README.md)*

Ein unabhängiger Clean-Room-**Dual-Mode-Port** (**vorgefertigte Clean-Room-Lazy-JIT-APK** + **reproduzierbarer Self-Build-ARM64-AOT-Pfad mit Lazy-JIT-Fallback**) für **The Cabin Factory** (Unreal Engine 5.4, Win64, Direct3D 11 `PCD3D_SM5`) auf Android (`arm64-v8a`, Vulkan 1.1+).

> **Rechtlicher Hinweis / Clean-Room:** Dieses Repository und die veröffentlichte Lazy-JIT-APK enthalten **keinerlei** urheberrechtlich geschützten Spielcode, null geliftete Spielsymbole und keine Spiel-Assets. Du benötigst die Dateien deiner eigenen legalen PC-Kopie von *The Cabin Factory* (Steam oder DRM-frei).

---

## Funktionen

- **Dual-Mode-Ausführung (Lazy JIT + Self-Build AOT):**
  - **Vorgefertigte Clean-Room Lazy JIT (`./build.sh --lazy`):** Dekodiert und kompiliert x86-64-`.pdata`-Funktionen bei Bedarf direkt auf dem Gerät zu nativem ARM64-Maschinencode (`0` geliftete Symbole in `libmain.so`).
  - **Self-Build AOT (`./build.sh "/pfad/zu/The Cabin Factory"`):** Kreuzkompiliert alle `.pdata`-Funktionen, den OEP (inkl. unverschlüsseltem SteamStub-3.1-OEP-Restore), TLS-Callbacks, Exporte und direkte Leaf-Aufrufe deiner eigenen `CabinFactory-Win64-Shipping.exe` vorab am PC per Cranelift (`cf-aot`) zu nativem ARM64-Maschinencode in `libmain.so` — ohne Erststart-JIT-Ruckler und mit automatischem **Lazy-JIT-Fallback** für nicht erfasste oder dynamische Ziele.
- **Persistenter ASLR-sicherer Disk-Cache:** Kompilierte Funktionen werden in `Android/data/ch.plum.cabinfactory/files/user/jit_cache/` (`cfjit-v1-aarch64-<sha16>.bin`) anhand des `.text`-Section-Hashes zwischengespeichert (~4–6 s Warmstart). Im Launcher steht eine Schaltfläche **JIT-Cache leeren** bereit.
- **Versionsagnostisch (Steam & DRM-frei):** Funktioniert sowohl mit der Steam-Version (transparentes SteamStub-3.1-OEP-Restore rein im Arbeitsspeicher ohne Änderung der Originaldateien) als auch mit DRM-freien PC-Kopien.
- **Direct3D 11 → Vulkan (Mobil-optimiertes Lumen GI & TAA auf Adreno):** Nutzt die vorgekochten `PCD3D_SM5`-Shader der Unreal Engine 5.4 über DXVK Native 1.9.2b (`-d3d11 -nosplash`), inkl. Fence-basiertem `DxvkGpuEvent`, opakem Swapchain-Alpha (`o_color.a = 1.0f`), automatischem TAA (`r.AntiAliasingMethod=2`) gegen den Adreno-TSR-Stall, statischen MetaHuman-Groom-Haaren (`r.HairStrands.Simulation=0`) sowie einem mobil-optimierten Lumen-High- & 1-Ray-VSM-Profil (`Scalability.ini` / `Engine.ini`) für hohe FPS und geringere GPU-Last.
- **Ruckelfreies natives Audio:** Jitter-armer XAudio2.9-Software-Stereo-Mixer (256-Frame-Quantum, Condvar-Wakeup, 64-Buffer-Queue, `WAVEFORMATEXTENSIBLE`-Float-Unterstützung, `IXAudio2VoiceCallback::OnBufferEnd`-Streaming) über SDL3/AAudio (`0` Underruns).
- **Steuerung:** Native XInput-Gamepad-Unterstützung, automatisch ausblendendes Touch-Overlay (`PadView`), optionales **Gyro-Zielen** (`Aus | Beim Zielen (L2/LT) | Immer an`, Empfindlichkeit `50%–200%`), Kamera-Steuerung per Wischgeste, Tippen für Menüs sowie USB-/Bluetooth-Tastatur.
- **Vulkan-Treiber-Manager (On-Demand `DD-Turnip-Emu` & Eigene Treiber):** 1-Tap-Downloader/Updater mit SHA-256-Prüfung für `Droid-Deck/Drivers` (`DD-Turnip-Emu`), Import eigener Adrenotools-`.zip`/`.so`-Treiber per SAF, `Auto | Turnip | System | Eigener`, Pre-Flight-Prüfung (`minApi`/Page-Size) sowie `.vk_boot_pending`-Absturzschutz.
- **Zweisprachiger Launcher (DE/EN):** Folgt automatisch der Android-Systemsprache (Deutsch `values-de`, Englisch Standard), inkl. SD-Karten-Erkennung (`getExternalFilesDirs`), 1-Tap-Protokoll kopieren und Log-Export für GitHub (SAF).

---

## Screenshots & verifizierte Performance (Odin 3 · Snapdragon 8 Elite / Adreno 830)

| Titelbildschirm | Aufzug-Spiegel (Lumen GI + Groom-Haare) |
|---|---|
| ![Titelbildschirm](docs/screen_title.png) | ![Aufzug-Spiegel](docs/screen_elevator.png) |

| Cabin 1 & Fabrikhalle (Lumen GI) | Zweisprachiger Launcher (DE/EN) |
|---|---|
| ![Cabin 1](docs/screen_factory.png) | ![Launcher](docs/screen_launcher.png) |

- **Framerate (1280×720, mobil-optimiertes UE 5.4 Lumen High GI & Reflexionen, TAA):** **56–60 FPS** in der Fabrikhalle und in Cabin 1 (**67–72 % GPU-Last**), **49–50 FPS** in der doppelt gerenderten Aufzug-Spiegel-Szene (**81 % GPU-Last**), **60 FPS** im Menü.
- **Warmstart (Cache warm):** ca. 4–6 Sekunden vom Tippen auf *Spielen* bis zum Titelbildschirm (`156 MB` ARM64-JIT-Cache + `3,6 MB` Vulkan-Pipeline-Cache).
- **Audio & Lifecycle:** XAudio2.9-48,000-kHz-Stereo-Audio über AAudio MMAP (`Peak 0,42–1,00`, `q = 3328..4096`, **`0` Low-Queue-Events / `0` Underruns**), ca. 1,06 GB PSS / 1,20 GB RSS, sauberer Hintergrund-/Resume-Wechsel.

---

## Voraussetzungen

- **Gerät:** Android 10+ (`minSdk 29`), `arm64-v8a`, Vulkan-1.1+-GPU, **12+ GB RAM empfohlen** (Unreal Engine 5.4).
- **Spieldaten:** Deine eigene PC-Installation von *The Cabin Factory* (ca. 3,5 GB) mit:
  - `CabinFactory/Binaries/Win64/CabinFactory-Win64-Shipping.exe`
  - `CabinFactory/Content/Paks/CabinFactory-Windows.{pak,ucas,utoc}` & `global.{ucas,utoc}`
  - `Engine/Content/...`

---

## Installation

1. `TheCabinFactory-Android-Lazy-0.1.4.apk` aus den [Releases](../../releases) herunterladen und installieren.
2. **The Cabin Factory** öffnen und die eigene PC-Kopie auf einem von drei Wegen importieren:
   - **Ordner wählen:** PC-Spielordner direkt per Android-Ordnerauswahl importieren.
   - **Datenpaket (ZIP) wählen:** Ein ZIP-/ZIP64-Archiv des Spielordners öffnen (oder in `Android/obb/ch.plum.cabinfactory/` ablegen für automatisches Entpacken).
   - **USB-Kopie:** Den Spielordner direkt nach `Android/data/ch.plum.cabinfactory/files/game/` kopieren.
3. Auf **Spielen** tippen. Beim ersten Start werden UE-5.4-Funktionen und Vulkan-Pipelines auf dem Gerät kompiliert; spätere Starts laden direkt aus dem JIT- und DXVK-Cache.

---

## Selbst bauen (Dual-Mode)

Benötigt Docker (Linux, macOS oder Windows mit WSL2 / Git Bash).

### Option A: Clean-Room Lazy-JIT-APK (keine Spieldateien beim Build nötig)

```sh
./build.sh --lazy
```

Erzeugt `out/TheCabinFactory-Android-Lazy-<version>.apk` (`0` spielabgeleitete Symbole oder Bytes).

### Option B: Self-Build AOT-APK (mit Lazy-JIT-Fallback, aus deiner eigenen PC-Kopie)

Übergib deinen PC-Spielordner (oder direkt `CabinFactory-Win64-Shipping.exe`). Deine Spieldateien werden im Docker-Container ausschließlich lesend (`:ro`) eingebunden und niemals verändert oder ins Repository übernommen:

```sh
./build.sh "/pfad/zu/The Cabin Factory"
# oder direkt:
./build.sh "/pfad/zu/CabinFactory-Win64-Shipping.exe"
```

Unter Windows (WSL2) gib den `/mnt/c/...`-Pfad in der WSL2-Shell an (z. B. `./build.sh "/mnt/c/Program Files (x86)/Steam/steamapps/common/The Cabin Factory"`).

`tools/build.sh` kompiliert über `cf-aot` parallel auf allen CPU-Kernen die x86-64-Funktionen vorab zu nativem ARM64-Code (`build/aot/cf_aot_arm64.bin`), linkt das AOT-Bundle zusammen mit dem Lazy-JIT-Fallback in `libmain.so` und erzeugt `out/TheCabinFactory-Android-AOT-<version>.apk` sowie `out/SHA256SUMS.txt`. Weniger RAM? Nutze `JOBS=4 ./build.sh ...`.

---

## Lizenz & Danksagung

Clean-Room-Runtime, Launcher und JIT-Anbindung stehen unter der [MIT-Lizenz](LICENSE). Siehe [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) für die Lizenzen von Cranelift, `iced-x86`, DXVK Native und SDL3.
