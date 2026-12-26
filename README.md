# Lilyflower

An offline photo and video gallery for **Android** and **Linux**. Search by describing a scene, browse by day, or filter by color. Try “a dog in a blanket” in the sample gallery to see how it works without sharing your library.

[Download the Android APK](https://github.com/Tarke4618/lilyflower/releases/download/v1.0/lilyflower-1.0.apk) · [Download for Linux x86-64](https://github.com/Tarke4618/lilyflower/releases/download/v1.0/lilyflower-1.0-linux-x86_64.tar.gz) · [Release notes and checksums](https://github.com/Tarke4618/lilyflower/releases/tag/v1.0)

<p align="center">
  <img width="30%" alt="Lilyflower welcome screen on Android" src="docs/screenshots/welcome.webp">
  <img width="30%" alt="Search by description, color, and media type on Android" src="docs/screenshots/search.webp">
  <img width="30%" alt="Sample photo with its date, time, and file details on Android" src="docs/screenshots/details.webp">
</p>

## Start here

**Android 7.0 or later** · Install the signed APK. Select **Open my gallery**, then choose how much access to grant. On Android 14 and later you can share selected items and change that selection with **Manage**. Version 1.0 has a new package name, `io.github.tarke4618.lilyflower`, and installs alongside the old preview.

**Linux x86-64** · Use a desktop with glibc 2.34 or later, a desktop Java runtime (17 or later), FFmpeg with `ffprobe`, and a video player. Extract the archive, keep its directories together, and launch `bin/lilyflower`. Choose a folder, or pass a directory as the first command-line argument. The scanner skips hidden files and symbolic links. Use **Refresh** after changing files.

Both downloads include TinyCLIP. No model download, account or API key is needed on first launch.

## Using the gallery

- **Photos and Videos** have separate timelines. Open **View options** to change tile size or sort by date, size or name. **Albums** groups items by folder.
- **Search** spans all accessible photos and videos. Try `waves on a beach`, `June 2026`, `IMG_1234`, or `videos yesterday`. Combine descriptions with a color, year, favorites or video length. English descriptions work best.
- **Viewer** supports swiping, double-tap zoom and pinch-to-zoom. Use the arrow keys and Escape on Linux. Select **Details** for the timestamp, file size, dimensions and available camera or video data. When capture time is unavailable, Lilyflower labels the fallback time or shows that it is unknown.
- **Favorites** are local bookmarks. Long-press a tile to select multiple items. Share a selection through Android’s share sheet. Android plays videos in the app; Linux opens the desktop video player.
- **Settings** shows indexing progress and lets you choose white, charcoal or your system theme. Sample items have labeled example dates and stay separate from your files.

![Lilyflower on Linux: a photo timeline in the charcoal theme](docs/screenshots/linux.webp)

## How search and privacy work

The gallery can be used as soon as files are listed. Visual search gradually indexes the library while the app is open. It compares the text with photos and a representative preview from each video. Results are approximate: it can miss a scene elsewhere in a clip or a subject outside the preview crop. Names and dates remain searchable even if visual search is off.

The Rust engine stores media identifiers, color information and 512-dimensional feature vectors in local SQLite. Changed and inaccessible items are removed from the index on the next successful scan. Turn **Visual search** off to clear the index for the current library. Originals are read-only. Favorites and settings are kept separately. Android stores this data in app-private storage and requests no Internet permission. Linux uses `$XDG_DATA_HOME/lilyflower` or `~/.local/share/lilyflower` by default. Sharing or opening a file in another program gives that program access to the selected file.

## Build and test

Use a Linux x86-64 host with JDK 21, a C compiler, Rust stable (1.88+), Python 3.12, FFmpeg and `ffprobe`. The Gradle wrapper is included. The first build downloads the pinned, checksum-verified [TinyCLIP ONNX model](https://huggingface.co/onnx-community/TinyCLIP-ViT-40M-32-Text-19M-LAION400M-ONNX) and splits its image and text encoders. Build outputs and model weights are excluded from Git.

```sh
python3 -m venv .venv
. .venv/bin/activate
python -m pip install -r tools/requirements.txt
cargo test --manifest-path core-engine/Cargo.toml --locked
./gradlew -PdesktopOnly :linux:test :linux:distTar
./gradlew -PdesktopOnly :linux:run --args=--sample
```

For Android, set `ANDROID_HOME` to the SDK root, accept the SDK licenses and install:

```sh
sdkmanager 'platforms;android-36' 'build-tools;35.0.0' 'build-tools;36.0.0' 'ndk;28.2.13676358'
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
./gradlew :android:assembleDebug
```

The debug APK is in `android/build/outputs/apk/debug/`. Set `LILY_ABIS=x86_64` for a single-ABI emulator build. Release builds are unsigned until the dedicated signing step. See [release engineering](docs/releasing.md).

| Directory | Responsibility |
| --- | --- |
| `shared/` | Kotlin Compose UI, browsing, filters, model inference, bundled sample gallery |
| `core-engine/` | Rust CLIP tokenizer, palette extraction, incremental SQLite index and similarity scoring |
| `android/` | MediaStore, permissions, EXIF, Media3 playback and sharing |
| `linux/` | Folder scanning, image decoding, FFmpeg, desktop integration and JVM tests |
| `tools/` | Model preparation, Rust cross-compilation and Android device smoke tests |

## Credits

Lilyflower code is [MIT licensed](LICENSE). The [TinyCLIP model](https://huggingface.co/wkcn/TinyCLIP-ViT-40M-32-Text-19M-LAION400M), tokenizer data, fonts, icons, photography and sample clip have their own [licenses and credits](shared/licenses/). The sample photos are from Unsplash via Lorem Picsum; the silent sample clip is from MDN.
