# Soundmi — Amazon Appstore (Fire TV & Fire OS) Submission Guide

**App Name:** Soundmi  
**Publisher:** Shift and Change Media  
**Package ID:** `com.shiftandchangemedia.soundmi`  
**Version:** `1.0.0` (`versionCode = 1`)  
**Release Track:** Fire OS (Fire TV Sticks, Fire TV Cube, Fire TV Smart TVs, Fire Tablets)

---

## 1. Files Included in This Submission Kit

| File | Where to Upload in Amazon Developer Console |
| :--- | :--- |
| `Soundmi-v1.0.0.apk` | **APK Files** tab (Fire OS release track) |
| `app-icon-114x114.png` | **Images & Multimedia** → Small App Icon (`114×114`) |
| `app-icon-512x512.png` | **Images & Multimedia** → Large App Icon (`512×512`) |
| `tv-banner-1280x720.png` | **Images & Multimedia** → Fire TV App Icon (`1280×720`) |
| `firetv-background-1920x1080.png` | **Images & Multimedia** → Fire TV Background Image (`1920×1080`) |
| `PRIVACY_POLICY.html` | Hosted live at `https://ekoleojo.github.io/soundmi/privacy-policy.html` — paste into **General Information → Privacy Policy URL** |
| `screenshots/screenshot-1-player-lyrics-1920x1080.png` | **Images & Multimedia** → Screenshot 1 (`1920×1080`) |
| `screenshots/screenshot-2-theater-mode-1920x1080.png` | **Images & Multimedia** → Screenshot 2 (`1920×1080`) |
| `screenshots/screenshot-3-network-sources-1920x1080.png` | **Images & Multimedia** → Screenshot 3 (`1920×1080`) |
| `Soundmi-v1.0.0.aab` | *(Bonus)* Google Play Store App Bundle (on GitHub Release & Drive) |
| `feature-graphic-1024x500.png` | *(Bonus)* Google Play Store Feature Graphic |
| `soundmi-release.keystore` | Stored privately in your Google Drive kit (not committed to GitHub) |

> **Tip for live Fire TV captures:** Three crisp `1920×1080` PNG screenshots are included in `store-assets/screenshots/`. If you also want to capture live hardware screenshots directly from your Fire TV Stick over ADB:
> ```bash
> adb connect <FIRE_TV_IP>:5555
> adb exec-out screencap -p > screenshot_1.png
> ```

---

## 2. Ready-to-Paste Store Listing Copy

### App Title
```
Soundmi — TV & Tablet Music Player
```

### Short Description (Max 1200 chars)
```
Soundmi is a lightweight landscape music player crafted for Fire TV and tablets with live synced lyrics, Full-Screen TV Theater Mode, and playback from Local/USB storage, Google Drive, Local Network (DLNA, SMB, WebDAV), and Bluetooth audio.
```

### Long Description
```
Turn your Fire TV or tablet into a dedicated living-room music deck with Soundmi by Shift and Change Media.

Designed from the ground up for 10-foot TV remote navigation and wide landscape screens, Soundmi delivers a fast, ultra-lightweight (~2.7 MB) listening experience with zero ads and zero accounts required.

KEY FEATURES
• Enlarged Landscape Player & Full-Screen Lyrics Theater Mode: Switch with one click into a living-room Theater view featuring large album artwork, live spectrum bars, and sofa-readable auto-scrolling synced lyrics.
• Smart Synced Lyrics: Automatically reads embedded tags (MP3, FLAC, M4A), local sidecar .lrc files, and attached lyrics, with optional one-tap online lyrics search (LRCLIB) and permanent per-song attachment.
• Play From Anywhere:
  – Local Storage & USB OTG Drives: Instant library scan and direct folder browsing.
  – Google Drive: Stream publicly shared audio files and folders, or connect via TV-friendly OAuth 2.0 Device Code sign-in (no Google Play Services required).
  – Local Network (LAN / NAS): Auto-discover DLNA/UPnP media servers (Plex, Jellyfin, Kodi, Synology), browse SMB2/SMB3 Windows & NAS shares, WebDAV/HTTP folders, and M3U/PLS radio streams.
  – Built-in Wi-Fi Remote & Cast: Open Soundmi's local Wi-Fi companion page from your phone or computer to cast MP3/FLAC files, attach .lrc lyrics, paste Drive/NAS links without typing on a TV remote, and control playback.
• Bluetooth Audio & 5-Band Equalizer: Live audio output monitoring, AVRCP remote playback controls, auto-pause on disconnect, and 6 curated Equalizer + Bass Boost presets (Flat, Warm TV, Bass Boost, Vocal Clear, Acoustic, Late Night).

Published by Shift and Change Media.
```

### Product Feature Bullets (Paste one per bullet line)
```
Lightweight landscape audio player built for Fire TV D-pad remotes and tablets
Live auto-scrolling synced lyrics with 1-click Full-Screen TV Theater Mode
Play MP3, FLAC, WAV, AAC, M4A, OGG & Opus from Local storage, USB drives & SD cards
Stream from Google Drive, DLNA/UPnP, SMB/NAS shares, WebDAV/HTTP & M3U playlists
Built-in Wi-Fi Companion Remote to cast files, attach .lrc lyrics & paste links from your phone
5-Band Equalizer with 6 TV/music presets & Bluetooth audio output monitoring
```

### Keywords
```
music player, audio player, fire tv music, lyrics player, synced lyrics, flac player, mp3 player, dlna, smb, nas, google drive music, bluetooth audio, equalizer, soundmi
```

### Category
- **Primary Category:** `Music & Audio`

---

## 3. Step-by-Step Amazon Developer Console Submission

1. Sign in (or create a free developer account) at **https://developer.amazon.com/apps-and-games**.
2. Go to **Developer Console → App List → Add a New App → Android**.
3. **General Information**:
   - App title: `Soundmi`
   - Category: `Music & Audio`
   - Customer support email / website: Shift and Change Media contact email
   - Privacy Policy URL: Host `PRIVACY_POLICY.html` on your site or GitHub Pages and enter the HTTPS URL.
4. **Availability & Pricing**:
   - Select **Free** (or your desired pricing) and target countries.
   - Under Device Support, ensure **Amazon Fire TV** (and **Fire Tablets / Non-Amazon Android** if desired) are checked.
5. **Description**:
   - Paste the Short Description, Long Description, Feature Bullets, and Keywords from Section 2 above.
6. **Images & Multimedia**:
   - Upload `app-icon-114x114.png`, `app-icon-512x512.png`, `tv-banner-1280x720.png`, `firetv-background-1920x1080.png`, and at least **3 real `1920×1080` screenshots**.
7. **Content Rating**:
   - Select **None** for violence, cartoon violence, sexual content, profanity, drugs, gambling, and user-generated social chat.
   - Answer **No** to personal data collection / account creation.
   - Note: Since users play their own music/streams, rating will be **All Ages / Guidance Suggested (internet access)**.
8. **APK Files**:
   - Upload `Soundmi-v1.0.0.apk`.
   - Confirm **Apply Amazon DRM? → No** (recommended for lightweight music players so offline playback never stalls).
   - Confirm **Export Compliance → Yes** (uses standard HTTPS/TLS encryption).
9. **Testing Instructions for Amazon Reviewer** (Optional helpful note):
   > "Soundmi is a landscape TV and tablet audio player for local/USB audio, Google Drive, LAN (DLNA/SMB/WebDAV), and Bluetooth audio. Full D-pad remote navigation is supported across all screens. No login is required to launch or play local audio, public streams, or test Theater Mode."
10. Click **Submit App** — Fire OS reviews on the Amazon Appstore typically complete in **1–3 business days**.
