# Security Policy & Supply-Chain Protection

## Core Guarantee

**Upstream repositories (`storytold/*`) can NEVER auto-publish code to users.**

Even if an upstream repository is compromised or receives a malicious commit on `main`, users of **OpenArt Hub Android** are protected by five independent gates:

1. **No automatic CI triggers:** `.github/workflows/build-release-apks.yml` intentionally has **no `schedule:` (cron)** trigger and never tracks upstream `main` automatically.
2. **Read-only audit script (`scripts/check-upstream.sh`):** Lists commits and flags risky changes (`build.rs`, `proc-macro`, network crates, `std::process::Command`, `unsafe`, binary blobs) before any code is pinned.
3. **Exact 40-char commit pinning (`apps-manifest.json`):** CI refuses to build any app whose `pinned_commit` is missing or not a valid 40-character hex SHA, and explicitly asserts `git rev-parse HEAD == pinned_commit` after checkout.
4. **Single maintainer release keystore:** Every APK is signed by the repository owner's release keystore stored in GitHub Secrets. Android rejects any tampered or differently signed update targeting the same `com.openart.*` package name.
5. **Client-side SHA-256 verification:** On Android, OpenArt Hub only reads the maintainer-curated `android-catalog.json` (never unreviewed upstream releases) and verifies the exact SHA-256 digest before writing or installing any downloaded APK.

## Reporting Vulnerabilities

If you discover a security issue in `artcraft-android-shell`, a pinned upstream revision, or the release pipeline, please open a private security advisory on GitHub rather than a public issue.
