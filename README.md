# Snatch

A fast, lightweight, 100% on-device Android media downloader built with Kotlin, `youtubedl-android`, and Android's native `MediaMuxer` (no bundled FFmpeg).

---

## Features

- **Share, Paste, or Type URLs**
  - One-tap clipboard paste drop box, **Type URL** dialog, and automatic copied-link detection banner.
  - Android **Share Sheet** integration (`ShareActivity`) with a live quality picker—or enable **Instant Share Auto-Download** to skip the picker.
- **Fast Extraction & Parallel Downloads**
  - Fast-path YouTube (`ANDROID_VR` Innertube) and Instagram extraction with `yt-dlp` fallback for broad site support (YouTube, X, Instagram, TikTok, and more).
  - Parallel video + audio stream downloading merged locally using Android's `MediaMuxer` (`NativeMediaMuxer`), keeping the APK small without FFmpeg.
- **Exact Quality, Size & Format Control**
  - Separated **Video** and **Audio** format lists with exact resolved file sizes and recommended quality.
  - Tap any title to rename before downloading.
  - Optional subtitle (`.srt` / `.vtt`) download toggle.
- **Playlists & Carousels**
  - YouTube playlist batch picker and Instagram carousel/photo extraction.
- **Storage, History & Reliability**
  - Saves directly to `Downloads/Snatch` (or a custom folder via Android Storage Access Framework) with automatic Gallery sync.
  - Background downloads via foreground service with live speed and byte progress.
  - Searchable, filterable download history drawer, duplicate link detection, **Wi-Fi Only** toggle, and `cookies.txt` import/clear.
  - Full Light & Dark mode support.
- **Self-Updating**
  - One-tap **Update Engine (Nightly)** for `yt-dlp`.
  - In-app GitHub OTA update checker & previous-version browser (`AtulSahu778/snatch`).

---

## Tech Stack

- **Language:** Kotlin (`minSdk 26` / Android 8.0+, `targetSdk 35` / Android 15, `arm64-v8a`)
- **UI:** AndroidX, Material Components (`ViewBinding`), Light/Dark theme (`values-night`)
- **Media Engine:** `io.github.junkfood02.youtubedl-android:library:0.18.1` (FFmpeg & aria2c excluded) + Android `MediaMuxer`
- **Concurrency:** Kotlin Coroutines + Foreground Service

---

## Building from Source

```bash
# Clone the repository
git clone https://github.com/AtulSahu778/snatch.git
cd snatch

# Build debug APK
./gradlew assembleDebug

# Build release APK (configure keystore.properties or env vars for release signing)
./gradlew assembleRelease
```

### Release Signing (Optional)

Create a `keystore.properties` file in the project root (gitignored) or set `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` environment variables:

```properties
storeFile=path/to/release.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

If no release keystore is configured, the `release` build falls back to debug signing.

---

## Author

**Atul Sahu**
- Website: [www.atulsahu.in](https://www.atulsahu.in)
- GitHub: [@AtulSahu778](https://github.com/AtulSahu778)
