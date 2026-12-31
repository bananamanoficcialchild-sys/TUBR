# TUBR

<p align="center">
  <img src="assets/tubr-logo.png" width="128" height="128" alt="TUBR logo" />
</p>

<p align="center">
  <a href="https://github.com/bananamanoficcialchild-sys/TUBR/releases/latest/download/TUBR_latest_arm64-v8a.apk">
    <img src="assets/download-tubr-button.svg" alt="Download TUBR · Latest APK" width="300" height="52" />
  </a>
</p>
<p align="center">
  <a href="https://github.com/bananamanoficcialchild-sys/TUBR/releases/latest/download/TUBR_latest_universal.apk">Universal APK (older / 32-bit)</a>
  &nbsp;·&nbsp;
  <a href="https://github.com/bananamanoficcialchild-sys/TUBR/releases/latest">Latest Release Notes</a>
</p>

**TUBR** is a standalone, side-by-side Android build based on NewTube `v1.17.35` with a minimalist geometric logo, a **permanent signing key** (so future updates always install cleanly right on top), an upgraded built-in **Anti-block** DPI bypass engine, and **gated Anti-block-only updates**.

- **Package ID:** `io.github.bananamanoficcialchild.tubr` *(installs right alongside NewTube without replacing or modifying it)*
- **App name:** `TUBR`
- **Built-in Anti-block:** Embedded `libciadpi.so` (`hufrea/byedpi` v0.17.3, MIT) + Encrypted DNS-over-HTTPS (`1.1.1.1`, `8.8.8.8`, `9.9.9.9`, `94.140.14.14`) + RFC 8446 TLS Record-Layer Splitting fallback (~45 KB added per ABI, 0% overhead when OFF, zero root, zero VPN icon)
- **Self-updates:** Checks `tubr.json` on this repository's Releases page. Releases tagged with `antiblock_only: true` use a dedicated `antiBlockHash` and only notify users who have **Anti-block** turned ON.

## Permanent Signing Certificate
- **SHA-256:** `01:70:8B:68:5E:6D:FD:2E:0C:54:DB:DA:64:FA:23:44:85:A4:44:BD:4E:10:6C:6B:73:DA:C7:BB:2A:1F:77:93`
- Stored permanently in GitHub Actions Secrets (`TUBR_KEYSTORE_BASE64`, `TUBR_KEYSTORE_PASSWORD`, `TUBR_KEY_ALIAS`, `TUBR_KEY_PASSWORD`).

## Publishing Updates
Run **Actions → Build and Release TUBR → Run workflow**:
- **Normal update for everyone:** `base_tag: v1.17.35`, `new_tag: v1.0.1`, `antiblock_only: false`
- **Anti-block-only update:** `base_tag: v1.17.35`, `new_tag: v1.0.2`, `antiblock_only: true`
