# Lilyflower 1.0.1 performance

These measurements compare the published 1.0 Linux distribution with the 1.0.1 candidate. They describe this machine and fixture. Library size, storage, codecs and device hardware all affect timings.

## Package sizes

| Package | 1.0 | 1.0.1 |
| --- | ---: | ---: |
| Universal Android APK | 90.1 MiB | 86.9 MiB |
| Standalone ARM64 APK | — | 70.2 MiB |
| Linux x86-64 tar.gz | 111.9 MiB | 105.2 MiB |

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

### Moving an album

A separate Linux test compared two 1.0.1 builds to isolate the metadata cache change. Each run scanned eight copies of the 16-item sample album, renamed their parent directory on the same filesystem, then scanned again. The median rescan across five runs fell from **252 ms to 8.7 ms**. The earlier cache stored each path and ran `ffprobe` again for all eight videos. The new cache used file identities, avoided all eight repeat probes and occupied 8,548 bytes, down from 23,160 bytes for these paths. The gallery still checked that all 128 files were present and readable.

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
- Each stored image vector uses 576 bytes: 512 signed bytes and 16 floating-point scales. The upgrade test opened a real 1.0 database with 16 items, kept all 16 IDs and color masks, and skipped re-encoding those files. The largest change in similarity across the 111 descriptions was 0.00119. All 42 queries with results kept the same qualifying items and first match in this small fixture. Close scores can change order or cross a threshold in other libraries.
- Linux uses Skia to decode JPEGs close to their display size, applying orientation and sRGB conversion. Decoding tests cover all eight EXIF orientations. The resized pixels can differ slightly from the old decoder. In a separate comparison of **fresh** indexes before and after the decoder change, 43 of 44 queries with results kept the same first match. This test includes randomized descriptions and measures consistency, not relevance to real users.
