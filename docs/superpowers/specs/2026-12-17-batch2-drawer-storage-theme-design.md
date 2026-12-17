# Batch 2 — Drawer, Storage & Dark Mode Design

## Intent & Why
Give users full control over where files are saved, mobile data usage, browsing past downloads, and comfortable night-time viewing.

## Goals, Non-Goals, Anti-Goals
- **Goals:**
  - Drawer history search box, `All / Video / Audio` filter chips, and `"Clear"` action with confirmation.
  - **Wi-Fi Only** toggle (`AppPreferences.isWifiOnly`) enforced before starting a download in `DownloadForegroundService`.
  - **Custom Save Folder (SAF)** via `OpenDocumentTree` (`AppPreferences.customTreeUri` / `customTreeLabel`), persisted with `takePersistableUriPermission` and handled in `StorageSaver.saveToDownloads` via `DocumentsContract`.
  - Full system **Dark Mode** (`values-night/colors.xml` + `values-night/themes.xml`) with all hardcoded hex colors in drawables/icons/layouts replaced by semantic `@color/...` tokens and adaptive status/navigation bar icon contrast in `EdgeToEdgeHelper`.
- **Non-Goals:** Cloud sync, carousel/playlist multi-item downloads (Batch 3), OTA updates (Batch 4).
- **Anti-Goals:** Breaking default `MediaStore.Downloads` saving when no SAF folder is picked, or leaving light icons unreadable on dark backgrounds.

## Design Decisions
1. **Wi-Fi Only (`AndroidManifest.xml`, `AppPreferences.kt`, `DownloadForegroundService.kt`):**
   - Request `ACCESS_NETWORK_STATE`; check `ConnectivityManager` (`TRANSPORT_WIFI` or `NET_CAPABILITY_NOT_METERED`) before running `DownloadEngine.executeDownload`. If unmetered Wi-Fi is unavailable, mark task failed with `"Wi-Fi Only is enabled — connect to Wi-Fi and tap Retry"`.
2. **SAF Save Folder (`AppPreferences.kt`, `StorageSaver.kt`, `MainActivity.kt`):**
   - `StorageSaver.saveToDownloads` reads `treeUriString: String? = AppPreferences(context).customTreeUri`. When non-blank, writes via `DocumentsContract.createDocument` inside the persisted tree (or falls back with clear error if permission lost), and `deleteSavedMedia` supports `DocumentsContract.deleteDocument`.
3. **Drawer History Search, Filters & Clear (`drawer_history.xml`, `MainActivity.kt`):**
   - Search `EditText` + `All / Video / Audio` filter pills + `"Clear"` button in header. Extracted pure filter function `filterHistoryItems(items, query, filter)` for unit testing.
4. **Dark Mode (`values/colors.xml`, `values-night/colors.xml`, `values-night/themes.xml`, drawables, `EdgeToEdgeHelper.kt`):**
   - Replace hardcoded hex colors in `bg_*.xml`, `ic_*.xml`, and layouts with semantic color resources; add `values-night` palette and `DayNight`/dark theme; make `EdgeToEdgeHelper.enable` default to automatic night-mode detection when `lightBars` is unspecified.
