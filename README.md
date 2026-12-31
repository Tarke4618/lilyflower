# Lilyflower

An offline photo and video gallery for **Android** and **Linux**. Search by describing a scene, browse by day, or filter by color. Try “a dog in a blanket” in the sample gallery to see how it works without sharing your library.

[Download the Android APK](https://github.com/Tarke4618/lilyflower/releases/download/v1.0/lilyflower-1.0.apk) · [Download for Linux x86-64](https://github.com/Tarke4618/lilyflower/releases/download/v1.0/lilyflower-1.0-linux-x86_64.tar.gz) · [Release notes and checksums](https://github.com/Tarke4618/lilyflower/releases/tag/v1.0)

The downloads above are the published **1.0** release. This branch contains the **1.0.1** candidate, with [gallery actions and photo editing](#organize-share-and-edit), [faster offline search and folder refresh](docs/performance.md), and a smaller ARM64 APK option.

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

- **Photos and Videos** have separate timelines. Videos show a wide preview, running time and file name. Open **View options** to change tile size or sort by date, size or name. **Albums** shows up to three recent items from each folder. Albums with the same name show their differing parent folders.
- **Search** spans all accessible photos and videos. Try `waves on a beach`, `June 2026`, `IMG_1234`, or `videos yesterday`. Tap a suggestion in the sample gallery, or combine a description with a color, year, favorites or video length. English descriptions work best.
- **Viewer** supports swiping, double-tap zoom, pinch-to-zoom and **Zoom** / **Reset** buttons. Select **Details** for the timestamp, file size, dimensions and available camera or video data. When capture time is unavailable, Lilyflower labels the fallback time or shows that it is unknown.
- **Favorites** are local bookmarks that follow files you move or rename in Lilyflower. Android plays videos in the app; Linux opens the desktop video player.
- **Settings** shows indexing progress and lets you choose white, charcoal or your system theme. Sample items have labeled example dates and stay separate from your files.

## Organize, share and edit

Open a photo or video for **Share**, **Favorite**, **Details**, **Delete** and **More**. When there’s room, the toolbar also shows **Edit** for a photo or **Open with** for a video. These actions are always available in **More**.

For a batch, tap **Select** or long-press a tile. Tap more items individually, check a whole day, or long-press a second tile to include everything between them. **Select all** and **Clear all** work on the current view. The toolbar includes **Copy** and, when space permits, **Move**.

Tap the count above the grid or choose **More → Review selection** to see just the selected files. Check the previews, names, albums and total size. In a mixed selection, choose **Photos only** or **Videos only** to narrow the batch. **Apply** updates the grid selection. **Cancel** keeps your original choices. Tap **ⓘ** for dates, album count and total video duration.

<p align="center">
  <img width="30%" alt="Multiple photos selected with Share, Favorite, Copy, Delete and More actions" src="docs/screenshots/selection.webp">
  <img width="30%" alt="More actions for a single Android photo, including move and rename" src="docs/screenshots/more.webp">
  <img width="30%" alt="Editing a square crop of a photo on Android" src="docs/screenshots/editor.webp">
</p>

- **Share** sends the selected files to Android’s share sheet (up to 500 at once). On Linux, copy files or paths to the clipboard or attach them to an email. Lilyflower checks the whole selection before handing it to another app. If a file has changed or disappeared, review the refreshed selection and try again.
- **Copy** saves another copy. **More → Move to album** relocates the originals. If your library has more than five albums, search by album name or parent folder. When no album matches, choose **Create** to reuse your search as the new album name. Review the name before confirming. New albums go in `DCIM` on Android and inside the open folder on Linux. For long batches, **Stop after this file** keeps the completed work.
- **More → Show in album** jumps to the item’s folder. After copying, moving or renaming files in the current library, choose **View album** to scroll to the first result and briefly highlight the saved items. The labels show the actual file names, including any added to avoid a collision.
- **More → Rename** changes a single file’s name and keeps its extension. **More** also offers external opening and a slideshow for two or more photos. Android adds **Edit in another app** and **Set as** for compatible apps.
- **Edit** or **More → Edit photo** lets you crop, zoom, reposition, rotate and flip. **Save copy** creates a JPEG or PNG in `DCIM/Lilyflower` on Android or beside the original on Linux. Choose **View** to inspect the saved photo. The editor shows the export limit, up to 4,096 pixels on the longest side depending on memory. The original stays intact. Edited copies are still images and may omit metadata.

### Delete and restore

**Delete** always asks for confirmation. For a batch, scroll through the previews and uncheck any items you want to keep. **Keep favorites** unchecks all favorites at once. **Cancel** or declining the first system request returns to the original selection. If only part of the batch succeeds, the remaining checked items stay selected.

| Library | What happens |
| --- | --- |
| Android 11 and later | Move files to system trash. Use **Undo** or **Settings → Trash** to restore accessible items before Android removes them. |
| Android 7–10 | **Delete permanently** cannot be undone. Android 10 may ask for temporary access to each containing folder. Choose that exact folder or cancel. |
| Linux | Move files to desktop Trash. Choose **Open Trash** in the confirmation or **Settings → Open desktop Trash**. Restore files in the file manager, then refresh. If Trash is unavailable, Lilyflower leaves the originals in place. |
| Sample gallery | **Remove** hides examples. Use **Undo** or **Settings → Restore samples** to bring them back. |

### Linux shortcuts

Right-click or **Ctrl+click** to toggle a tile. **Shift+click** selects a range. Use **Ctrl+A** to select a timeline, **Ctrl+C** to copy files, **Ctrl+Shift+C** to copy paths, **F2** to rename one item and **Delete** to open the confirmation. **Ctrl+F** searches, **Ctrl+R** refreshes and **Home** jumps to the top. In the viewer, use **←** / **→** to navigate, **Z** to zoom or reset, **Space** to pause or resume a slideshow and **Esc** to go back.

![Lilyflower on Linux: a photo timeline in the charcoal theme](docs/screenshots/linux.webp)

## How search and privacy work

The gallery can be used as soon as files are listed. Visual search gradually indexes the library while the app is open. It compares the text with photos and a representative preview from each video. Results are approximate: it can miss a scene elsewhere in a clip or a subject outside the preview crop. Names and dates remain searchable even if visual search is off.

The Rust engine stores media identifiers, color information and compact 512-dimensional feature vectors in local SQLite. Changed and inaccessible items are removed from the index on the next successful scan. On Android 11+ and Linux, a copy made in Lilyflower can reuse the original’s search data when the next scan verifies both files. Edits are indexed separately. Turn **Visual search** off to clear the index for the current library. Browsing and indexing leave originals untouched. Favorites and settings are kept separately.

Android stores this data in app-private storage and requests no Internet permission. Changes to your library use Android’s media permissions and system approval dialogs. Only Android 7–9 may request legacy storage write permission when you use a file action. Sharing grants read access to the selected items. Linux uses `$XDG_DATA_HOME/lilyflower` or `~/.local/share/lilyflower` by default. Each refresh checks the filesystem. Moving or renaming an unchanged file on the same filesystem can reuse its metadata and visual index entry.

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

The debug APK is in `android/build/outputs/apk/debug/`. Set `LILY_ABIS=x86_64` for a single-ABI emulator build. For release packages, unset `LILY_ABIS` and run `./gradlew -PabiPackages :android:assembleRelease`. GitHub Actions checks the universal and standalone ARM64 builds. The dedicated signing step runs on release tags. See [release engineering](docs/releasing.md).

| Directory | Responsibility |
| --- | --- |
| `shared/` | Kotlin Compose UI, file actions, photo editing, filters, model inference and sample gallery |
| `core-engine/` | Rust CLIP tokenizer, palette extraction, incremental SQLite index, similarity scoring and Linux exclusive rename |
| `android/` | MediaStore, permissions, EXIF, Media3 playback, sharing and trash |
| `linux/` | Folder scanning, image decoding, FFmpeg, desktop file operations and JVM tests |
| `tools/` | Model preparation, Rust cross-compilation, package checks, benchmarks and Android device tests |

## Credits

Lilyflower code is [MIT licensed](LICENSE). The [TinyCLIP model](https://huggingface.co/wkcn/TinyCLIP-ViT-40M-32-Text-19M-LAION400M), tokenizer data, fonts, icons, photography and sample clip have their own [licenses and credits](shared/licenses/). The sample photos are from Unsplash via Lorem Picsum; the silent sample clip is from MDN.
