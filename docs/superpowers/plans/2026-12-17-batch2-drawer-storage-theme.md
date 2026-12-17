# Batch 2 — Drawer, Storage & Dark Mode Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add drawer history search/filters/clear, Wi-Fi Only enforcement, SAF custom save folder support, and full system Dark Mode.

**Architecture:** Persist `isWifiOnly`, `customTreeUri`, and `customTreeLabel` in `AppPreferences`; enforce Wi-Fi in `DownloadForegroundService`; write/delete SAF tree files via `DocumentsContract` in `StorageSaver`; add pure `filterHistoryItems` helper + UI controls in `drawer_history.xml` and `MainActivity`; tokenize all XML hex colors and add `values-night`.

**Tech Stack:** Android Views, ViewBinding, Material 3, `DocumentsContract`, `ConnectivityManager`, JUnit4.

**Spec:** `docs/superpowers/specs/2026-12-17-batch2-drawer-storage-theme-design.md`

---

### Task 1: Wi-Fi Only & SAF Custom Save Folder
**Files:**
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/java/com/linkgrabber/app/data/AppPreferences.kt`
- Modify: `app/src/main/java/com/linkgrabber/app/service/DownloadForegroundService.kt`
- Modify: `app/src/main/java/com/linkgrabber/app/engine/StorageSaver.kt`

### Task 2: History Search, Filters & Clear History + Drawer Controls
**Files:**
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/layout/drawer_history.xml`
- Modify: `app/src/main/java/com/linkgrabber/app/ui/MainActivity.kt`
- Modify: `app/src/main/java/com/linkgrabber/app/data/DownloadHistoryStore.kt`
- Test: `app/src/test/java/com/linkgrabber/app/engine/UrlExtractorTest.kt`

### Task 3: Full Dark Mode (`values-night` + Semantic Color Tokens)
**Files:**
- Modify: `app/src/main/res/values/colors.xml`
- Create: `app/src/main/res/values-night/colors.xml`
- Create: `app/src/main/res/values-night/themes.xml`
- Modify: `app/src/main/res/drawable/*.xml` (hardcoded hexes -> `@color/...`)
- Modify: `app/src/main/res/layout/activity_main.xml`, `activity_share.xml`, `item_download_card.xml`
- Modify: `app/src/main/java/com/linkgrabber/app/ui/EdgeToEdgeHelper.kt`, `MainActivity.kt`, `OnboardingActivity.kt`

### Task 4: Verify Tests, Build, and Update Connected Device
- [ ] Run `.\gradlew.bat testDebugUnitTest assembleDebug`
- [ ] Install on `WSEMZLGUTKAYDIKJ` and launch `MainActivity`.
