# Soundmi — by Shift and Change Media

**Soundmi** (`com.shiftandchangemedia.soundmi`) is a lightweight landscape audio player built for **Amazon Fire TV Stick**, **Android TV**, **Android Tablets**, and **Android Phones**.

## Deliverables
- **Signed Release APK** (Amazon Appstore / Fire TV / Direct Android): `Soundmi-v1.0.0.apk`
- **Signed Release AAB** (Google Play Store): `Soundmi-v1.0.0.aab`
- **Store Graphics** (`store-assets/`):
  - `app-icon-512x512.png` (Play Store & Amazon Appstore icon)
  - `feature-graphic-1024x500.png` (Play Store feature graphic)
  - `tv-banner-1280x720.png` & `tv-banner-320x180.png` (Fire TV & Android TV banners)
- **Privacy Policy**: `PRIVACY_POLICY.md`

## Features
- **Enlarged Landscape Split View + 1-Click Full-Screen TV Lyrics Theater Mode** with TV overscan safe margins and full Fire TV D-pad remote control.
- **Synced & Attached Lyrics**: User-attached `.lrc`/text, local sidecar `.lrc`, embedded MP3/FLAC/M4A tags, optional LRCLIB online search, tap-to-seek, and phone upload via Wi-Fi Remote.
- **All Audio Sources**: Local storage & Fire TV USB OTG, Google Drive (public links + TV-native OAuth 2.0 Device Code without Play Services), Local Network (DLNA/UPnP, SMB2/SMB3, WebDAV/HTTP, M3U/PLS, built-in Wi-Fi Remote & Audio Cast on port `8765`), and Bluetooth audio monitoring + AVRCP controls.
- **5-Band Equalizer & Bass Boost** with 6 presets and memory-safe album artwork downsampling for low-RAM TV sticks.

## Rebuilding
```bash
gradle assembleRelease bundleRelease
```
