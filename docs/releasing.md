# Release engineering

The Android version name and archive version come from `lilyflowerVersion` in `gradle.properties`. Increase `lilyflowerCode` for each Android update. Keep `core-engine/Cargo.toml` and its lockfile in sync with the semantic version.

1. Add `docs/releases/<version>.md` with the download names and any migration notes.
2. Run `cargo fmt --check`, `cargo clippy --locked --all-targets -- -D warnings` and `cargo test --locked` in `core-engine`. From the project root, unset `LILY_ABIS` and run `./gradlew -PabiPackages :linux:test :linux:distTar :android:lintRelease :android:assembleRelease`.
3. Push the changes to `main` or a `release/*` branch. The [workflow](../.github/workflows/android-release.yml) tests the extracted Linux archive and checks the ABI lists of the standalone ARM64 and universal APKs. Android 7, 10 and 15 AOSP emulators test disposable signed copies of the universal APK on x86-64 without Google Play services. Inspect `android-screens-api24`, `android-screens-api29` and `android-screens` for screenshots and failure logs. The `packages` artifact contains **unsigned** APKs for the signing job.
4. After the checks pass on the intended commit, push an annotated tag exactly matching `v<version>`. The tag build runs all checks again. The isolated publish job signs both APKs with the same certificate, verifies them, generates `SHA256SUMS` and creates the GitHub release. Manual dispatch and branch pushes cannot publish. Never move a published tag.

## File action checks

Use fresh disposable emulators and temporary desktop libraries. `tools/smoke_android.py` creates test files in DCIM, grants media access and exercises real copy, move, rename and deletion. It verifies the original bytes after editing, retrieves `export.jpg` with ADB and checks the expected 853 × 853 crop in both the JPEG header and **Details**. It also creates an album containing both a photo and video.

In the sample gallery, the test selects a range across two days, opens the selection count, checks that **Apply** is disabled for an empty draft and cancels a partial selection. It confirms removal with **Keep favorites**, checks that only the starred photo remains and uses **Undo**. Each screenshot is checked for missing or corrupt PNG chunks before saving. Retrying a capture never repeats the file action.

For device files, the test opens **Edit** directly from the selection toolbar, cancels without losing the selection and checks that **Move** appears for a batch. It saves an edit from the viewer. It switches between **Photos only** and **Videos only** and checks the received bytes after sharing just the video and then the mixed pair. Before deletion, it unchecks every item, checks that the disabled confirmation cannot proceed, then cancels a partially checked batch. The Android 10 test accepts only the designated test album in the system folder picker. On Android 11 and later the test declines a narrowed trash request, checks the selection and original files, then exercises Undo, clearing a restore selection and restoring a favorite after restarting the app.

The Android 15 test also creates two `Camera` folders with the same immediate parent name. It checks the album labels, clears a selection and verifies that the search field has keyboard focus. It then clears an unsuccessful search, types a year without refocusing the field and verifies the copy in the chosen folder. A second search checks that a proposed album is created only after confirmation. Review `album-picker.png`, `album-empty.png`, `album-filter.png`, `album-destination.png` and `album-create.png` for this sequence.

`tools/share-test/` builds a separate receiver with no storage or network permissions. It reads the URIs from the share sheet, checks for unexpected write grants and returns checksums of the received files. This APK is used only for emulator tests.

Linux tests use temporary directories, including a second filesystem when `/dev/shm` is available. `tools/AlbumCopyBenchmark.java` checks the extracted package by copying the bundled fixtures and comparing the bytes, color masks and scores in both albums. For manual tests of desktop Trash, isolate `XDG_DATA_HOME` in a disposable profile on the same filesystem as the test library. Verify the trashed bytes and the corresponding `.trashinfo` records.

## Signing

The publish job requires `LILYFLOWER_KEYSTORE_BASE64` (a base64-encoded PKCS#12 store with the `lilyflower` alias) and `LILYFLOWER_STORE_PASSWORD` as encrypted GitHub Actions secrets. Store and key passwords must match. Keep the original store and password backed up privately. Losing the key breaks Android upgrades. Never commit signing material or expose it to pull request builds.

The public signing certificate for `io.github.tarke4618.lilyflower` has this SHA-256 fingerprint:

```
5b2f8486e8674466158e316cb0b7001559dfa3009f40d7054b2cf2ab9e84c6a8
```

To verify a downloaded release, place the three downloads beside `SHA256SUMS`, run `sha256sum -c SHA256SUMS`, then use the SDK’s `apksigner verify --verbose --print-certs <apk>` for each APK. Compare each certificate digest with the value above.

## Search model updates

`tools/models.py` verifies the source ONNX and byte-pair merge data before exporting `image.onnx`, `text.onnx` and `tokens.zip`. The text encoder takes `token_rows`, the exact vocabulary rows formerly gathered inside the graph. The build checks that every compressed page round-trips to the original bytes. Linux ships the ZIP alongside the encoders. Android puts the pages directly in `assets/tokens/` so the app can read them without writing the entire vocabulary to disk. `tools/check_models.py` checks the encoders and all 772 pages across packages.

The 1.0.1 cache uses SQLite `user_version=3` inside the existing `*-v1.db` files. The first open packs 1.0 embeddings in a transaction and reclaims free pages. Early version 2 caches already contain compact vectors. A scan associates matching rows with a Linux file identity or Android 11+ media generation. Later scans invalidate replacements even when the path, modification timestamp and size still match. Earlier Android versions rely on the URI, timestamp and size. A downgrade to 1.0 requires clearing the visual index files while the app is closed. Preferences and favorites are separate.

When changing the model or its preprocessing, update the pinned revision, checksums, model extraction directory, index version, license notices and test expectations together. A different encoder must never reuse an incompatible SQLite index.
