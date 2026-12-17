# Product Requirements Document (PRD): LinkGrabber

## 1. Product Overview

**LinkGrabber** is a personal, zero-server, ultra-lightweight native Android utility app that captures shared or pasted links from YouTube, X (Twitter), Instagram, TikTok, and hundreds of other sites, downloading clean video (`.mp4`) and audio (`.m4a`) files locally on-device.

The interface follows a luminous, airy, minimalist light-mode aesthetic featuring soft pastel atmospheric gradients, floating frosted-glass circular/capsule controls, a conversational link-and-download timeline, and a floating pill input bar.

### Core Goals
* **Universal Link Support:** Handle any supported URL via the Android Share Sheet (`ACTION_SEND`) or direct paste.
* **Ultra-Lightweight Footprint:** Target **18–25 MB** final release APK (`arm64-v8a` only) with low cold-start RAM and zero backend hosting costs.
* **Zero-FFmpeg HD Output:** Merge split-stream 1080p/4K H.264 video and AAC audio using Android's built-in `MediaMuxer` (0 KB added to APK) and extract native `.m4a` audio without transcoding.
* **Resilient On-Device Extraction:** Bundle `yt-dlp` via `youtubedl-android` with one-tap nightly self-updates to recover instantly from platform API changes.

---

## 2. Visual Design System

The visual language reproduces an airy, soft-glow light-glass aesthetic using lightweight native Android drawables, subtle elevation shadows, and dynamic atmospheric gradients rather than heavy bitmap assets.

### Color Palette & Dynamic Atmospheric Gradients
* **Base Surface:** Pure crisp white `#FFFFFF`.
* **Idle / Home & Onboarding Glow (Pastel Sky Blue):** Smooth radial/linear wash transitioning from `#FFFFFF` into soft luminous sky blue (`#D8ECFF` to `#A8D4FF`) along the lower third behind the bottom CTA or input bar.
* **Active Fetch / Downloading Glow (Pastel Mint):** Shifts the canvas aura when a link is being extracted or downloaded, radiating soft pastel mint/aqua (`#9EEAC8` to `#D9F7EA`) from the top bar downward into `#FFFFFF`.
* **Floating Surface & Pills:** Pure white `#FFFFFF` (or `#E6FFFFFF` translucent frosted glass over tinted top gradients) with soft diffused drop shadows (`elevation: 4dp–8dp`, low-alpha ambient shadow) and subtle `1dp` `#40FFFFFF` highlight borders.
* **Primary Typography:** Deep charcoal `#1A1C1E` for headings, primary labels, and icons.
* **Secondary Typography:** Muted slate `#5F6368` for sublabels, preset variants, placeholders, and footer notes.
* **Accent Tokens:**
  * Engine-ready status dot: `#3B82F6` (`6dp` circle).
  * Primary action icon chip fill: `#E3F0FF`.
  * Cancel/Stop chip fill: `#E5E7EB`.
  * User/Storage badge circle: Warm amber `#E07A00` with bold white initial (`A`).

### Typography & Iconography
* **Font Family:** Clean geometric sans-serif using Android system fonts (avoid bundling multiple heavy font files).
  * Welcome Headline: `32sp`, Light/Regular (`400`), centered.
  * Top Selector Title: `18sp` Regular (primary mode in `#1A1C1E`, variant label in `#6B7280`).
  * Body & List Rows: `15sp–16sp` Regular, generous line spacing (`1.35x`).
  * Helper / Footer Copy: `12sp–13sp` muted slate with dotted-underline clickable spans where applicable.
* **Icons:** Crisp `20dp–22dp` monochrome thin-stroke (`1.5dp`) XML Vector Drawables only (no `material-icons-extended`, no raster PNGs).

### Component Geometry
* **Floating Top Circular Buttons:** `44dp × 44dp`, full circle (`radius = 22dp`).
* **Merged Top Right Pill (Active View):** `88dp × 44dp`, full capsule (`radius = 22dp`), housing two evenly spaced icon buttons.
* **Floating Bottom Input Bar:** Full-width with `16dp` horizontal margins, `56dp–60dp` height, full pill (`radius = 30dp`) floating cleanly above the bottom inset/keyboard.
* **Full-Width Onboarding CTA Button:** `56dp` height, full pill (`radius = 28dp`), pure white fill over the blue bottom wash.
* **Submitted Link Bubble:** Right-aligned rounded capsule (`radius = 24dp`), subtle translucent white fill, `16dp` horizontal padding, `12dp` vertical padding.

---

## 3. Screen-by-Screen UI & UX Specification

### Screen 1: Onboarding & First-Run Setup
Shown once on first launch to initialize permissions cleanly.
* **Visual Layout:** Pure white top transitioning smoothly into the pastel sky-blue bottom wash.
* **Header:** Centered 4-point multicolored geometric app icon, followed by the large headline `"Let's get started"` and a single-line subtitle `"Share, extract, and save media cleanly."`
* **3-Row Feature & Control Summary:** Left-aligned icon-and-text rows with generous vertical spacing:
  1. *Settings Gear Icon:* `"You're in full control of video quality, audio format, and storage paths at any time."`
  2. *History Clock Icon:* `"Downloads save directly to Downloads/LinkGrabber and sync automatically with your Gallery."`
  3. *Lightbulb Icon:* `"Runs 100% locally on your device via yt-dlp with one-tap engine updates—no external servers."`
* **Footer & CTA:** Small centered muted caption (`"Notification permission is used to keep background downloads alive. Configure storage or update engine anytime."` with dotted-underline quick links) directly above a full-width floating white pill button labeled **`Get started`**.
* **Action:** Tapping `Get started` requests `POST_NOTIFICATIONS` (Android 13+), triggers initial `YoutubeDL` binary unpacking in the background, and navigates to Screen 2.

### Screen 2: Home & Quick-Link Canvas (Idle State)
The default launcher screen when the user opens the app directly.
* **Background:** White upper half blending smoothly into the pastel sky-blue gradient glow across the lower half behind the floating input bar and soft keyboard.
* **Floating Top Bar:**
  * *Left:* Circular floating white button with minimalist two-line menu icon (`=`) opening the Download History & Settings drawer.
  * *Center-Left:* Inline format preset dropdown (e.g., **`Best MP4`** `1080p ▾`) paired with a tiny blue dot (`#3B82F6`) indicating the `yt-dlp` engine is initialized and ready.
  * *Right:* Two separate circular floating buttons—a dashed/sparkle utility icon (toggles **Instant Auto-Download Mode** on share) and the solid warm-amber circular badge (opens Storage/Engine status sheet).
* **Smart Action / Suggestion Rows (Above Input Bar):** Up to 3 clean, borderless horizontal rows with a thin-line icon on the left and single-line text on the right:
  1. *Dynamic Clipboard Row (if URL detected):* Clipboard icon + `"Download copied link (youtube.com/...)"`
  2. *Quick Format Action:* Video icon + `"Paste link for 1080p HD MP4"`
  3. *Audio Action:* Music/Wave icon + `"Extract clean M4A audio from link"`
* **Floating Bottom Input Pill:**
  * *Left:* `+` button (opens compact options popover: custom resolution picker, cookies file toggle, or save subfolder).
  * *Center:* Single-line text input with hint `"Paste or share a link"`.
  * *Right:* Monochrome clipboard-paste icon + circular soft-blue primary action button (`#E3F0FF`) with a download/extract glyph to submit the URL.

### Screen 3: Active Fetch & Download Feed (Processing State)
Triggered immediately after submitting a link from Screen 2 or tapping a quick action.
* **Dynamic Background Shift:** Smoothly crossfades to the soft pastel mint-green top atmospheric aura fading into crisp white below.
* **Floating Top Bar:**
  * *Left:* Circular mint-tinted frosted glass button (`=`).
  * *Center-Left:* Format preset dropdown (`Best MP4 1080p ▾`).
  * *Right:* Merged translucent frosted capsule pill holding two icons—**New Link / Clear** icon on the left and **`...` Overflow Menu** (Update `yt-dlp` Nightly, Clear Feed, Settings) on the right.
* **Conversational Download Timeline:**
  * *Submitted Link Bubble (Right-Aligned):* Soft frosted rounded pill displaying the sanitized URL (or platform badge + short link).
  * *Extraction & Progress Block (Left-Aligned):*
    * **Phase 1 (Fetching Info):** Minimal animated `...` pulsing dots on the left while `YoutubeDL.getInfo()` runs.
    * **Phase 2 (Downloading / Muxing):** Smoothly transitions into a clean, minimalist media card displaying:
      * Video thumbnail (rounded `16dp` corners, loaded lightweight or hidden in Ultra-Lite toggle), title, platform, and duration.
      * Live stage label (`Downloading video 68%` → `Downloading audio` → `Merging via MediaMuxer` → `Saved to Downloads/LinkGrabber`).
      * Slim mint/blue linear progress indicator + ETA.
      * Interactive format switch chips (`1080p MP4`, `720p MP4`, `Audio M4A`) if manual confirmation is enabled.
    * **Phase 3 (Completed):** Clean confirmation chip with **`Open`**, **`Share`**, and **`Delete`** inline pill buttons.
* **Floating Bottom Input Pill (Active Mode):**
  * Displays `+` on the left, `"Paste another link"` in the center (allowing queueing), and replaces the right send button with a circular soft-gray **Stop / Cancel button (`□`)** wired directly to `YoutubeDL.getInstance().destroyProcessById(processId)`.

### Screen 4: Transparent Share Sheet Overlay (`ShareActivity`)
Triggered whenever the user taps **Share → LinkGrabber** inside YouTube, X/Twitter, Instagram, TikTok, or any browser.
* **Visual Style:** Transparent dimmed backdrop over the source app with a floating rounded bottom card (`cornerRadius = 28dp`) carrying the same white-to-pastel-sky-blue bottom gradient and frosted pill controls from Screens 1–3.
* **Behavior:**
  * Extracts the URL via regex (`https?://\S+`) and strips surrounding promotional share text automatically.
  * **Default Mode:** Pops up compact format pills (**`Best MP4`**, **`720p Fast`**, **`Audio M4A`**) + live title/duration preview. Tapping a pill starts the foreground service download immediately and dismisses the sheet cleanly back to the user's feed.
  * **Instant Mode (Optional Toggle):** Skips the sheet completely, starts downloading using the top-bar default preset in the background, and shows a brief toast + progress notification.

### Screen 5: Slide-Out Drawer & Engine Settings Sheet
Accessed from the floating `=` circular button or the top-right utility/overflow buttons.
* **Download History List:** Clean chronological list of saved files (title, format badge, file size, tap to open via `FileProvider`, swipe/tap to delete).
* **Engine Controls:**
  * Current `yt-dlp` version display + **`Update Engine (Nightly)`** pill button.
  * Toggle for **Instant Share Auto-Download**.
  * Default Preset selector (`Best MP4`, `720p MP4`, `Audio M4A`).
  * Optional **Import `cookies.txt`** button (for login-gated Instagram Reels/Stories or age-restricted X posts via Android SAF document picker—no heavy WebView required for v1).

---

## 4. Functional Requirements & Media Pipeline

### 4.1 URL Sanitization & Engine Initialization
* Initialize `YoutubeDL.getInstance().init(applicationContext)` inside a custom `Application` class on `Dispatchers.IO` so cold start remains instantaneous.
* Regex extract `https?://\S+` from both `Intent.EXTRA_TEXT` (`ACTION_SEND`) and manual clipboard/input pastes.
* Support one-tap updates via `YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.NIGHTLY)` with inline status feedback.

### 4.2 Zero-FFmpeg Download & Native `MediaMuxer` Strategy
To eliminate the ~20–30 MB `ffmpeg` binary (and avoid the `libc++_shared.so` packaging defect in `ffmpeg:0.18.1`), all downloads follow a three-path native pipeline:

1. **Single-Stream Platforms & Fast 720p (`720p Fast MP4` / Instagram / X / TikTok):**
   * Request flag: `-f "best[ext=mp4][vcodec^=avc1]/best[ext=mp4]/best"`
   * Downloads directly as a single playable `.mp4` with zero post-processing.
2. **Split-Stream HD Video (`Best Video MP4` — 1080p / 1440p / 4K YouTube):**
   * Step A: Query `getInfo(request)` to check whether the best MP4 video stream is separate from audio.
   * Step B: If split, download best H.264/AVC `.mp4` video stream (`bestvideo[ext=mp4][vcodec^=avc1]`) and best `.m4a` AAC audio stream (`bestaudio[ext=m4a]`) into `context.cacheDir/mux_temp/<jobId>/`.
   * Step C: Run a custom Kotlin `NativeMediaMuxer` helper using Android's `MediaExtractor` + `android.media.MediaMuxer` (`MUXER_OUTPUT_MPEG_4`) to copy both video and audio tracks with exact presentation timestamps into the final `.mp4` without re-encoding.
   * Step D: Move the merged `.mp4` into public `Downloads/LinkGrabber/`, delete temporary cache streams immediately, and notify `MediaScannerConnection.scanFile()`.
   * *Fallback:* If a platform only offers non-H.264/incompatible codecs that `MediaMuxer` rejects, gracefully fall back to the highest-quality pre-muxed `.mp4` stream so downloads never dead-end.
3. **Audio-Only Mode (`Audio M4A`):**
   * Request flag: `-f "bestaudio[ext=m4a]/bestaudio"`
   * Saves clean, native Android-playable `.m4a` directly with zero transcoding overhead.

### 4.3 Background Service & Cancellation
* Execute downloads inside a dedicated **`DownloadForegroundService`** (`foregroundServiceType="dataSync"`) backed by Kotlin Coroutines (`SupervisorJob + Dispatchers.IO`) and a sequential or 2-concurrent-max queue.
* Emit live state updates (`StateFlow<DownloadTaskState>`) observed by both Screen 3 (`MainActivity`) and the persistent system notification.
* Notification displays title, percentage progress bar, current stage, and a **`Cancel`** action button calling `YoutubeDL.getInstance().destroyProcessById(processId)` and cleaning up `.part` / temp cache files.

---

## 5. Technical Architecture & Strict Lightweight Constraints

### Locked-In Tech Stack
| Layer | Specification | Rationale |
| :--- | :--- | :--- |
| **Language** | **Kotlin** (2.0+) | Native performance, direct access to `MediaMuxer` and `ACTION_SEND` overlays |
| **UI Framework** | **Android XML Views + ViewBinding + Material Components** | ~2–3 MB smaller APK and lower cold-start memory than Compose; custom `GradientDrawable` shaders + `MaterialCardView` floating pills reproduce the exact light-glass UI |
| **Media Engine** | **`io.github.junkfood02.youtubedl-android:library:0.18.1`** (Maven Central) | Maintained `yt-dlp` wrapper with nightly updates; **strictly exclude** `ffmpeg` and `aria2c` |
| **HD Muxing** | **Android `MediaExtractor` + `MediaMuxer`** | Native OS API; **0 KB** binary overhead |
| **Concurrency & State** | **Kotlin Coroutines + `StateFlow`** | Lightweight reactive UI state and background I/O |
| **Thumbnails** | **Lightweight `HttpURLConnection` + `BitmapFactory`** | Avoid heavy image library bloat; cache small thumbnails in memory/disk cache only |
| **Local History** | **Lightweight JSON file in `filesDir`** | Avoid heavy Room/KSP annotation overhead for a simple personal download log |
| **Build & Shrinking** | **Gradle Kotlin DSL + JDK 17 + R8** | `minSdk = 26`, `targetSdk = 35`, `arm64-v8a` only |

### Strict Size & Build Guardrails
* **ABI Lock:** `defaultConfig { ndk { abiFilters += listOf("arm64-v8a") } }` — single architecture for modern Android phones.
* **Prohibited Dependencies:** Do NOT add `youtubedl-android:ffmpeg`, `youtubedl-android:aria2c`, `material-icons-extended`, JitPack repositories, or raster PNG backgrounds.
* **Release Shrinking:** Enable `isMinifyEnabled = true` and `isShrinkResources = true` in `release` with explicit `-keep` rules for `com.yausername.youtubedl_android.**` and `com.fasterxml.jackson.**` so R8 does not break `VideoInfo` deserialization.
* **Manifest Flags:** Set `android:extractNativeLibs="true"` and `android:requestLegacyExternalStorage="true"` on `<application>`, and declare `INTERNET`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, and `FOREGROUND_SERVICE_DATA_SYNC`.
* **Target Size Budget:** Release `arm64-v8a` APK **≤ 25 MB**.

### Recommended Project Structure
```text
app/src/main/
├── AndroidManifest.xml
├── java/com/linkgrabber/app/
│   ├── LinkGrabberApp.kt               # Async YoutubeDL initialization
│   ├── ui/
│   │   ├── OnboardingActivity.kt       # Screen 1 (Welcome + Permissions)
│   │   ├── MainActivity.kt             # Screens 2 & 3 (Idle Home <-> Active Mint Feed)
│   │   ├── ShareActivity.kt            # Screen 4 (Transparent Floating Bottom Sheet)
│   │   ├── HistoryDrawerController.kt  # Slide-out history & settings sheet
│   │   └── PresetPopupHelper.kt        # Top-bar dropdown selector ("Best MP4 ▾")
│   ├── engine/
│   │   ├── UrlExtractor.kt             # Regex sanitizer & platform tagger
│   │   ├── DownloadEngine.kt           # YoutubeDL getInfo / execute / nightly updater
│   │   └── NativeMediaMuxer.kt         # Zero-FFmpeg H.264 + M4A MP4 muxer
│   ├── service/
│   │   └── DownloadForegroundService.kt# Background runner, notifications, cancellation
│   └── data/
│       ├── DownloadHistoryStore.kt     # Lightweight JSON persistence
│       └── AppPreferences.kt           # SharedPreferences (onboarding, preset, instant mode)
└── res/
    ├── drawable/                       # Custom sky-blue & mint gradient shaders, floating pill shapes, thin-stroke vector icons
    ├── layout/                         # activity_onboarding, activity_main, activity_share, item_download_card, drawer_history
    └── values/                         # Light-glass colors, edge-to-edge transparent status/nav bar themes
```

---

## 6. Antigravity Implementation Phases & Acceptance Criteria

### Phase 1: Toolchain Check & Project Scaffold
1. Verify JDK 17, `ANDROID_HOME`, and Android CLI/ADB in the terminal.
2. Scaffold the Gradle Kotlin DSL project with `library:0.18.1` (Maven Central), `arm64-v8a` ABI filter, ViewBinding, R8 config, and edge-to-edge transparent system bars.
3. Verify `./gradlew assembleDebug` compiles cleanly.

### Phase 2: Pixel-Accurate UI Layer
1. Build the custom atmospheric gradient drawables (Sky-Blue lower wash for Onboarding/Home; Mint-Green top wash for Active state) and floating frosted-pill shapes (`44dp` circular buttons, merged top-right pill, `56dp` floating input capsule, right-aligned link bubble).
2. Implement `OnboardingActivity`, `MainActivity` (smooth crossfade between Idle Sky-Blue state and Active Mint state), and transparent `ShareActivity`.
3. Verify zero layout clipping with soft keyboard open (`adjustResize` / `WindowInsetsCompat`) and clean edge-to-edge padding.

### Phase 3: Core Download Engine & `NativeMediaMuxer`
1. Implement `DownloadEngine`, `NativeMediaMuxer`, `DownloadForegroundService`, and `MediaScannerConnection` sync.
2. Wire live `StateFlow` progress updates, animated `...` loading dots, Stop (`□`) button cancellation, and one-tap Nightly `yt-dlp` updates.

### Phase 4: Release Shrinking, Size Audit & On-Device Testing
1. Run `./gradlew assembleRelease` (with debug/personal signing config) and verify exact APK size is **≤ 25 MB**.
2. Install onto connected Android device via ADB/Device Hub and validate:
   * Onboarding flows smoothly into Home and never repeats after completion.
   * Sharing a YouTube 1080p link opens the floating Share Sheet, merges H.264 + M4A via `MediaMuxer` with synchronized audio/video, and appears immediately in the Android Gallery.
   * Sharing an Instagram Reel and X/Twitter video downloads directly as `.mp4`.
   * Audio-Only mode downloads a playable `.m4a` file.
   * Tapping Stop (`□`) mid-download halts `yt-dlp` cleanly and deletes temporary files.
   * Tapping `Update Engine (Nightly)` completes without error.