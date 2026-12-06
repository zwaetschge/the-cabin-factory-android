# The Cabin Factory für Android (Clean-Room Lazy JIT)

<p align="center">
  <img src="docs/icon_512.png" width="128" alt="The Cabin Factory Android Icon" />
</p>

*[English Version](README.md)*

Ein unabhängiger Clean-Room-**On-Device-Cranelift-Lazy-JIT-Port** (x86-64 → ARM64) für **The Cabin Factory** (Unreal Engine 5.4, Win64, Direct3D 11 `PCD3D_SM5`) auf Android (`arm64-v8a`, Vulkan 1.1+).

> **Rechtlicher Hinweis / Clean-Room:** Dieses Repository und die veröffentlichte APK enthalten **keinerlei** urheberrechtlich geschützten Spielcode, null geliftete Spielsymbole und keine Spiel-Assets. Du benötigst die Dateien deiner eigenen legalen PC-Kopie von *The Cabin Factory* (Steam oder DRM-frei).

---

## Funktionen

- **Clean-Room On-Device Cranelift Lazy JIT (`jit/`):** Dekodiert und kompiliert x86-64-`.pdata`-Funktionen bei Bedarf direkt auf dem Gerät zu nativem ARM64-Maschinencode (`0` geliftete Symbole in `libmain.so`).
- **Persistenter ASLR-sicherer Disk-Cache:** Kompilierte Funktionen werden in `Android/data/ch.plum.cabinfactory/files/user/jit_cache/` (`cfjit-v1-aarch64-<sha16>.bin`) anhand des `.text`-Section-Hashes zwischengespeichert (~4–6 s Warmstart). Im Launcher steht eine Schaltfläche **JIT-Cache leeren** bereit.
- **Versionsagnostisch (Steam & DRM-frei):** Funktioniert sowohl mit der Steam-Version (transparentes SteamStub-3.1-OEP-Restore rein im Arbeitsspeicher ohne Änderung der Originaldateien) als auch mit DRM-freien PC-Kopien.
- **Direct3D 11 → Vulkan (Mobil-optimiertes Lumen GI & TAA auf Adreno):** Nutzt die vorgekochten `PCD3D_SM5`-Shader der Unreal Engine 5.4 über DXVK Native 1.9.2b (`-d3d11 -nosplash`), inkl. Fence-basiertem `DxvkGpuEvent`, opakem Swapchain-Alpha (`o_color.a = 1.0f`), automatischem TAA (`r.AntiAliasingMethod=2`) gegen den Adreno-TSR-Stall, statischen MetaHuman-Groom-Haaren (`r.HairStrands.Simulation=0`) sowie einem mobil-optimierten Lumen-High- & 1-Ray-VSM-Profil (`Scalability.ini` / `Engine.ini`) für hohe FPS und geringere GPU-Last.
- **Ruckelfreies natives Audio:** Jitter-armer XAudio2.9-Software-Stereo-Mixer (256-Frame-Quantum, Condvar-Wakeup, 64-Buffer-Queue, `WAVEFORMATEXTENSIBLE`-Float-Unterstützung, `IXAudio2VoiceCallback::OnBufferEnd`-Streaming) über SDL3/AAudio (`0` Underruns).
- **Steuerung:** Native XInput-Gamepad-Unterstützung, automatisch ausblendendes Touch-Overlay (`PadView`), Kamera-Steuerung per Wischgeste, Tippen für Menüs sowie USB-/Bluetooth-Tastatur.
- **Zweisprachiger Launcher (DE/EN):** Folgt automatisch der Android-Systemsprache (Deutsch `values-de`, Englisch Standard).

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

1. `TheCabinFactory-Android-Lazy-0.1.3.apk` aus den [Releases](../../releases) herunterladen und installieren.
2. **The Cabin Factory** öffnen und die eigene PC-Kopie auf einem von drei Wegen importieren:
   - **Ordner wählen:** PC-Spielordner direkt per Android-Ordnerauswahl importieren.
   - **Datenpaket (ZIP) wählen:** Ein ZIP-/ZIP64-Archiv des Spielordners öffnen (oder in `Android/obb/ch.plum.cabinfactory/` ablegen für automatisches Entpacken).
   - **USB-Kopie:** Den Spielordner direkt nach `Android/data/ch.plum.cabinfactory/files/game/` kopieren.
3. Auf **Spielen** tippen. Beim ersten Start werden UE-5.4-Funktionen und Vulkan-Pipelines auf dem Gerät kompiliert; spätere Starts laden direkt aus dem JIT- und DXVK-Cache.

---

## Selbst bauen

Für den Clean-Room-Lazy-JIT-Build werden keinerlei Spieldateien benötigt:

```sh
./build.sh --lazy
```

Die signierte APK landet unter `out/TheCabinFactory-Android-Lazy-0.1.3.apk` (benötigt Docker).

---

## Lizenz & Danksagung

Clean-Room-Runtime, Launcher und JIT-Anbindung stehen unter der [MIT-Lizenz](LICENSE). Siehe [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) für die Lizenzen von Cranelift, `iced-x86`, DXVK Native und SDL3.
