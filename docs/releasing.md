# Release engineering

The Android version name and archive version come from `lilyflowerVersion` in `gradle.properties`. Increase `lilyflowerCode` for each Android update. Keep `core-engine/Cargo.toml` and its lockfile in sync with the semantic version.

1. Add `docs/releases/<version>.md` with the download names and any migration notes.
2. Run `cargo fmt --check`, `cargo clippy --locked --all-targets -- -D warnings` and `cargo test --locked` in `core-engine`. From the project root run `./gradlew :linux:test :linux:distTar :android:lintRelease :android:assembleRelease`.
3. Push the changes to `main` or a `release/*` branch. The [workflow](../.github/workflows/android-release.yml) builds both packages and tests a disposable signed copy of the optimized APK on Android 15. Inspect `android-screens` for screenshots and failure logs. The `packages` artifact contains an **unsigned** APK for the signing job.
4. After the checks pass on the intended commit, push an annotated tag exactly matching `v<version>`. The tag build runs all checks again. The isolated publish job signs and verifies the APK, generates `SHA256SUMS` and creates the GitHub release. Manual dispatch and branch pushes cannot publish. Never move a published tag.

## Signing

The publish job requires `LILYFLOWER_KEYSTORE_BASE64` (a base64-encoded PKCS#12 store with the `lilyflower` alias) and `LILYFLOWER_STORE_PASSWORD` as encrypted GitHub Actions secrets. Store and key passwords must match. Keep the original store and password backed up privately. Losing the key breaks Android upgrades. Never commit signing material or expose it to pull request builds.

The public signing certificate for `io.github.tarke4618.lilyflower` has this SHA-256 fingerprint:

```
5b2f8486e8674466158e316cb0b7001559dfa3009f40d7054b2cf2ab9e84c6a8
```

To verify a downloaded release, place both artifacts beside `SHA256SUMS`, run `sha256sum -c SHA256SUMS`, then use the SDK’s `apksigner verify --verbose --print-certs lilyflower-1.0.apk`. Compare its certificate digest with the value above.

## Search model updates

`tools/models.py` verifies the source ONNX and byte-pair merge data before exporting the two encoders. When changing the model or its preprocessing, update the pinned revision, checksums, model extraction directory, index version, license notices and test expectations together. A different encoder must never reuse an incompatible SQLite index.
