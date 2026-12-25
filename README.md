# 🌹 Lilyflower Gallery

**AI-powered media gallery for Android & Linux** — with a striking Red/White & Charcoal theme.

Lilyflower is a cross-platform gallery app that organizes your **photos** and **videos** into separate sections, shows full **date/time & EXIF details** for every file, and lets you search your entire storage with **plain English descriptions** — powered entirely by **on-device AI** (no cloud, fully private).

> Try it: type `"white dog with black spots"` and watch it find the dalmatian in your photos.

## ✨ Features

| Feature | Description |
| :--- | :--- |
| 📷 **Photos section** | Date-grouped grid (Today, Yesterday, Month/Year), pinch-to-zoom columns, quick selection, favorites |
| 🎬 **Videos section** | Separate tab with duration/resolution overlays, inline fast preview, filters by length & resolution |
| 🤖 **AI search bar (bottom)** | Floating natural-language search using on-device MobileCLIP semantic matching + quick tag chips (🐶 Dogs, 🌅 Sunsets, 🧾 Receipts…) |
| 🎨 **Dominant color search** | K-Means palette extraction per image — filter media by color swatch |
| 👤 **People view** | On-device face clustering (no face data ever leaves your device) |
| 🧹 **Smart cleanup** | Finds blurry shots, screenshots, near-duplicates & large files to reclaim storage |
| 🔒 **Private vault** | AES-256 encrypted folder locked with biometrics (Android) / password (Linux) |
| 📊 **Details sheet** | Exact **date & time** (e.g. `Fri, Dec 25, 2026 • 4:15:30 PM`), location/GPS, camera & lens EXIF, video codecs/FPS/bitrate, file path, size, dimensions |
| 🌗 **Red themes** | *Ruby White* (light: `#D32F2F` on white/warm-gray) and *Charcoal Crimson* (dark: `#FF5252` on deep charcoal) |

## 🛠️ Tech Stack

- **Flutter** (Dart) — single codebase for Android + Linux desktop (GTK)
- **SQLite + sqlite-vec** — local media index, EXIF metadata & 512-dim AI vector index
- **ONNX Runtime** — on-device inference for MobileCLIP (semantic search) & face embeddings
- **media_kit** (libmpv) — hardware-accelerated video playback on both platforms
- **EXIF parsing** — capture date/time, GPS, camera model, aperture, ISO, shutter, focal length
- **AES-256 + flutter_secure_storage** — vault encryption

## 📱 Screens

*Photos* · *Videos* · *AI Search* · *Details* · *People* · *Cleanup* · *Vault*

```
┌─────────────────────────────────────┐
│  Lilyflower            📷 🎬 👤 🧹 🔒 │
├─────────────────────────────────────┤
│  Today · Dec 25, 2026               │
│  ┌───┐ ┌───┐ ┌───┐ ┌───┐           │
│  │   │ │   │ │   │ │   │           │
│  └───┘ └───┘ └───┘ └───┘           │
│  Yesterday · Dec 24, 2026           │
│  ┌───┐ ┌───┐ ┌───┐                  │
│  │▶12│ │   │ │   │                  │
│  └───┘ └───┘ └───┘                  │
├─────────────────────────────────────┤
│ 🔍 "white dog with black spots"  🎙️ │
│ 🐶 Dogs · 🌅 Sunsets · 🧾 Receipts  │
└─────────────────────────────────────┘
```

## 🏗️ Architecture

```
lib/
├── main.dart                 # app entry, theme setup (Ruby White / Charcoal Crimson)
├── app/
│   ├── app.dart              # root widget, routing
│   └── theme.dart            # Red/White + Red/Charcoal color system
├── core/
│   ├── db/                   # SQLite schema, DAOs, vector index
│   ├── scanner/              # storage scanning, EXIF extraction, video metadata
│   └── ai/                   # CLIP text/image encoders, face embeddings, k-means color
├── features/
│   ├── photos/               # photos grid, viewer
│   ├── videos/               # videos grid, player (media_kit)
│   ├── search/               # bottom AI search bar + results
│   ├── details/              # date/time + EXIF details sheet
│   ├── people/               # face clusters
│   ├── cleanup/              # smart cleanup assistant
│   └── vault/                # encrypted private vault
```

## 🚀 Getting Started

### Prerequisites

- [Flutter SDK](https://docs.flutter.dev/get-started/install) 3.32+ (with Android or Linux desktop support enabled)
- For Android: Android SDK 34+, min API 24
- For Linux: GTK3 development libraries

### Run

```bash
# Linux desktop
flutter create --platforms linux .
flutter run -d linux

# Android
flutter create --platforms android .
flutter run
```

### Build

```bash
# Linux
flutter build linux --release

# Android APK / AAB
flutter build apk --release
flutter build appbundle --release
```

## 🔐 Privacy

Lilyflower is **offline-first**. All media scanning, EXIF parsing, face detection, and semantic search run **100% on your device**. No photos, videos, or embeddings are ever uploaded to any server.

## 📜 Roadmap

- [x] Project scaffolding & theme system
- [ ] Storage scanner + EXIF metadata pipeline
- [ ] Photos & videos sections with date grouping
- [ ] Full details sheet (date/time, EXIF, file info)
- [ ] MobileCLIP on-device semantic search
- [ ] Dominant color extraction & search
- [ ] Video keyframe scene indexing
- [ ] Face clustering (People view)
- [ ] Smart cleanup assistant
- [ ] Encrypted vault

## 📄 License

MIT
