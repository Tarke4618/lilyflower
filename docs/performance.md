# Lilyflower 1.0.1 performance

These measurements compare the published 1.0 Linux distribution with the 1.0.1 candidate. They describe this machine and fixture. Library size, storage, codecs and device hardware all affect timings.

## Package sizes

| Package | 1.0 | 1.0.1 |
| --- | ---: | ---: |
| Universal Android APK | 90.1 MiB | 86.9 MiB |
| Standalone ARM64 APK | — | 70.2 MiB |
| Linux x86-64 tar.gz | 111.9 MiB | 105.3 MiB |

The 1.0 files are published builds. The 1.0.1 sizes come from local release builds before APK signing. The universal APK supports 64-bit ARM, 32-bit ARM and x86-64. The ARM64 package contains the same model and features, with native libraries for one architecture.

## Desktop measurements

Medians of five runs per version, alternating builds on the same Linux x86-64 laptop (Ryzen 3 5300U, 7.1 GiB of system memory visible to Linux, OpenJDK 21). Each run starts a new JVM with a 384 MiB heap limit and a new data directory. The filesystem cache was left enabled.

| Operation | 1.0 | 1.0.1 |
| --- | ---: | ---: |
| Scan 120 photos and 8 clips | 716 ms | 440 ms |
| Refresh the unchanged folder | 529 ms | 14.3 ms |
| Decode 15 uncached JPEG previews | 572 ms | 135 ms |
| Index the bundled 16 items | 1.55 s | 0.88 s |
| Encode the first description | 139 ms | 72 ms |
| Encode a different description in the same session | 82.9 ms | 4.26 ms |
| Encode a previously used description | 87.4 ms | 0.15 ms |
| Score 2,048 indexed items | 4.80 ms | 1.75 ms |
| SQLite database after checkpoint | 8,384 KiB | 1,436 KiB |
| Peak resident memory during the benchmark | 336 MiB | 224 MiB |

The scan uses eight copies of the same 1.0 sample directory for both builds. Each build indexes its own bundled samples, including its own version of the silent clip. The JPEG measurement averages three passes over the 15 sample photos at a 336-pixel maximum edge, bypassing the thumbnail cache. Search encoding times exclude the UI’s 150 ms typing delay, filtering, scoring and drawing. The two warm measurements average ten queries per run. The scoring test averages 30 passes over the same synthetic vectors, with reproducible keys and a fixed random seed. Database sizes exclude transient SQLite shared memory and the write-ahead log.

In a separate graphical test, the first photos appeared in **1.55 s**, down from **2.17 s**. Three seconds after the photos appeared, resident memory was **212 MiB**, down from **334 MiB**. Peak resident memory up to that point fell from 338 to 247 MiB. These are medians of five alternating launches of each distribution’s `bin/lilyflower --sample` under Xvfb with software rendering. A screenshot threshold detected when photos filled part of the 1160 × 790 window. Memory came from `VmRSS` and `VmHWM` in `/proc`. Android performance was not measured in this test.

### Selecting and reviewing files

Lilyflower collects selected items in grid order, stopping at the last match. **Select all** can reuse the grid list. Selection review, deletion and Android Trash track checkboxes in a bit set. A second bit set records favorite positions when needed. Toggling a checkbox updates the byte total immediately. Confirmation builds the list of checked files in the original order.

In a **50,000-item** selection with 5,000 favorites, changing one checkbox after **Keep favorites** took **0.06 ms** and allocated **6.1 KiB**, down from 10.8 ms and 784 KiB. Opening the review took 4.7 ms instead of 1.6 ms because it records favorite positions up front. Opening, protecting favorites and confirming together took **7.3 ms**, down from 16.5 ms.

This Linux comparison used the previous list operations and the new review class on the same synthetic selection. Each result is the median of five alternating OpenJDK 17 launches with a 128 MiB heap, each measuring 51 calls after nine warm-ups. The timings cover selection logic only, excluding rendering, system dialogs and file operations.

A separate test compared the range and day controls with the earlier 1.0.1 build at `c9666b8`. For 50,000 items, selecting a range from the last item to the first took **9.7 ms**, down from 12.2 ms. **Select all** took 4.9 ms, down from 6.9 ms. Applying the day control to the same number of items took 4.5 ms, down from 14.6 ms. It now builds one set of file identifiers directly from the grid and allocated 1.8 MiB instead of 5.0 MiB.

Computing **Selection details** for those files fell from 12.2 ms to 3.3 ms and from 584 KiB to 28 KiB allocated. The new calculation counts folders and finds the first and last dated files in one pass. The fixture included 6,250 videos, 500 folders and some undated files. The counts, duration and date bounds matched. These results use five alternating launches with OpenJDK 17, a 128 MiB heap and the packaged JVM compilation setting. Each launch measured 31 calls after seven warm-ups. The test ran the packaged selection methods and reproduced the earlier inline day and details calculations outside Compose.

Confirmation now reads only the checked rows. With ten checked items spread across 50,000 rows, gathering the files took **0.028 ms**, down from 0.99 ms at `9912ddf`. With just one unchecked row, it took 1.51 ms versus 1.43 ms. Checking every row still reuses the original list without allocating a copy. These are medians using the same five-launch method. They measure the shared selection code on Linux, excluding file operations and Android consent dialogs.

### Choosing an album

Albums, the sidebar and the Copy and Move dialogs share folder counts and up to three cover references per folder. The first time you pick a destination, Lilyflower sorts the folders by name. It reuses that order until the library changes.

With **50,000 items in 500 folders**, preparing the first Copy list fell from **21.2 ms to 3.0 ms** compared with the previous 1.0.1 build. Subsequent lists took 0.13 ms, down from 4.09 ms, and allocated 22 KiB per call, down from 2,092 KiB. Building the folder data during a changed scan took 1.96 ms instead of 1.81 ms and allocated 186 KiB instead of 125 KiB. Unchanged scans keep the existing data.

This Linux test used five alternating launches per build on OpenJDK 17 with a 128 MiB heap limit. The synthetic library contained 50 folders named `Camera` in different paths. The test selected ten items including photos and videos, checked counts, covers, parent labels and destination order, and checked that Move omitted source folders. Repeat timings and thread allocations are medians of 21 calls after three warm-ups, then medians across launches. They exclude rendering and disk access.

### Moving an album

A separate Linux test compared two 1.0.1 builds to isolate the metadata cache change. Each run scanned eight copies of the 16-item sample album, renamed their parent directory on the same filesystem, then scanned again. The median rescan across five runs fell from **252 ms to 8.7 ms**. The earlier cache stored each path and ran `ffprobe` again for all eight videos. The new cache used file identities, avoided all eight repeat probes and occupied 8,548 bytes, down from 23,160 bytes for these paths. The gallery still checked that all 128 files were present and readable.

### Copying an indexed album

A second comparison between 1.0.1 builds measured **Copy to album** with 15 photos and one video. The median time from starting the copy until both albums were searchable fell from **783 ms to 33 ms** across five alternating runs per build. Writing the files took about 20 ms in both builds. The subsequent scan fell from 63 to 8 ms and the index update from 702 to 4 ms. These local timings exclude drawing the UI and the initial indexing of the originals.

The Linux scanner can reuse EXIF data and video probe results for copies it has verified. Tracing `ffprobe` confirmed a single call for the original video and none for the copy. On Linux and Android 11+, the next scan checks the source and destination identities before SQLite transfers the color mask and packed vector. Each destination has its own index entry. Missing identities, changed files and edited photos use the normal indexing path.

Run this test against an extracted 1.0.1 build with `new` set as below. It checks the copied bytes, color masks and search scores for all 16 pairs.

```sh
mkdir -p build/bench
javac --release 17 -cp "$new/lib/*" -d build/bench tools/AlbumCopyBenchmark.java
java -Djava.awt.headless=true -Xmx192m -XX:TieredStopAtLevel=1 \
  -cp "build/bench:$new/lib/*" AlbumCopyBenchmark
```

### Reproduce the desktop benchmark

Use a JDK, FFmpeg, `ffprobe` and GNU `time`. Set `old` and `new` to the **extracted** application directories containing `bin`, `lib`, `models` and `sample`. Run from the repository root:

```sh
old=/path/to/lilyflower-1.0-linux-x86_64
new=/path/to/lilyflower-1.0.1-linux-x86_64
mkdir -p build/bench
javac --release 17 -cp "$old/lib/*" -d build/bench tools/GalleryBenchmark.java
for run in 1 2 3 4 5; do
  for app in "$old" "$new"; do
    echo "Run $run: $app"
    /usr/bin/time -f 'Peak RSS: %M KiB' java -Djava.awt.headless=true -Xmx384m \
      -cp "build/bench:$app/lib/*" GalleryBenchmark "$old/sample"
  done
done
```

The benchmark copies only the bundled examples into a temporary gallery, checks the top match for “a dog in a blanket”, then removes its temporary files. Running against the original Java API keeps the workload the same for both distributions.

## Storage and search quality

- Android copies 57.6 MiB of model data into private storage after both encoders have been used, down from 81.7 MiB. The app reads the compressed token pages directly from the APK. These amounts exclude the APK itself, native libraries and user-dependent index files.
- The vocabulary still has 49,408 rows. The model export checks every row against the pinned weights. A separate comparison with 1.0 returned identical token IDs and text embeddings for 111 descriptions, including Unicode and long inputs.
- New visual index entries use a consistent 336-pixel preview request. A cached grid thumbnail is reused only if it was requested at that size. This keeps the choice of grid layout from changing the input to the model.
- The Linux video viewer shows the cached tile while loading a frame up to 896 pixels across. FFmpeg limits frames to the original dimensions and passes thumbnails through memory. In a separate test of the sample clip, the median time to decode an 896-pixel frame fell from 184 to 143 ms. The old and new paths produced identical pixels at 224, 336, 512, 896 and 960 pixels. Each measurement used three JVM launches with an 80 MiB heap limit and five timed decodes per size after one warm-up.
- Each stored image vector uses 576 bytes: 512 signed bytes and 16 floating-point scales. The upgrade test opened a real 1.0 database with 16 items, kept all 16 IDs and color masks, and skipped re-encoding those files. The largest change in similarity across the 111 descriptions was 0.00119. All 42 queries with results kept the same qualifying items and first match in this small fixture. Close scores can change order or cross a threshold in other libraries.
- Linux uses Skia to decode JPEGs close to their display size, applying orientation and sRGB conversion. Decoding tests cover all eight EXIF orientations. The resized pixels can differ slightly from the old decoder. In a separate comparison of **fresh** indexes before and after the decoder change, 43 of 44 queries with results kept the same first match. This test includes randomized descriptions and measures consistency, not relevance to real users.
