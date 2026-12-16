# Contributing to RustyPhoneRar (RPR)

Thanks for your interest in contributing to **RustyPhoneRar**!

## Architecture & Vocabulary

Before making changes, please skim:
- [SPEC.md](SPEC.md) — Product specification and deep-module architecture.
- [GLOSSARY.md](GLOSSARY.md) — Canonical domain terms used across code and docs.

## Local Development Workflow

1. **Fork & clone** the repository.
2. **Rust Core (`rust-core/`):**
   ```bash
   cd rust-core
   cargo test --no-default-features --release --test stress_tests -- --nocapture
   ```
3. **Cross-compile Android `.so` libraries:**
   ```bash
   cargo ndk -P 26 -t arm64-v8a -t x86_64 -o ../android/app/src/main/jniLibs build --release
   ```
4. **Android App (`android/`):**
   ```bash
   cd android
   ./gradlew testDebugUnitTest assembleDebug
   ```

## Guidelines

- Keep UI surfaces uncluttered: place optional power controls under collapsible **Advanced (`Lanjutan ▾`)** sections.
- Preserve **100% lossless** behavior and **atomic writes (`.rprtmp`)** for every archive mutation.
- Keep `values/strings.xml` (English) and `values-in/strings.xml` (Indonesian) in sync.
- Never commit personal paths, signing keystores, `.env` files, or compiled binaries (`.apk`/`.so`).
