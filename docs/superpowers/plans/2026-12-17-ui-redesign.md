# UI Redesign Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove the top `"Best MP4"` preset selector and bottom chat-style link input bar, redesigning the home screen around the frosted drop/paste card with a `"Type URL"` fallback dialog and drawer subfolder setting.

**Architecture:** Update `activity_main.xml` to a minimal top bar (`btnMenu`, `"Snatch"` title, `engineReadyDot`), full-height `homeScroll` constrained to `parent` bottom, and a `"Type URL"` action inside `dropZoneBox`. Move the subfolder button into `drawer_history.xml` and update `MainActivity.kt` to remove obsolete view bindings and add `showTypeUrlDialog()`.

**Tech Stack:** Android Views, ViewBinding, Material Components 3, Kotlin Coroutines, Gradle (`./gradlew`).

**Spec:** `docs/superpowers/specs/2026-12-17-ui-redesign-design.md`

## Global Constraints
- Keep `DownloadEngine`, `DownloadForegroundService`, `ShareActivity`, and `OnboardingActivity` behavior intact.
- Preserve edge-to-edge top and bottom system bar inset padding (`homeScroll` / `homeContentColumn` receives bottom system bar inset when `bottomBarContainer` is removed).
- Keep manual URL entry (`showTypeUrlDialog()`) and save-subfolder configuration (`btnDrawerSubfolder`) accessible.

---

### Task 1: Update XML layouts and strings
**Files:**
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/layout/activity_main.xml`
- Modify: `app/src/main/res/layout/drawer_history.xml`

- [ ] **Step 1:** Add string resources for `"Type URL"` (`action_type_url`) and `"Save subfolder"` (`save_subfolder`) in `strings.xml`.
- [ ] **Step 2:** Update `activity_main.xml`:
  - Replace `btnPresetSelector` in `topBar` with `"Snatch"` `TextView` + `engineReadyDot`.
  - Remove `bottomBarContainer` and constrain `homeScroll` `layout_constraintBottom_toBottomOf="parent"`.
  - Add subtle `btnTypeUrl` pill/button inside `dropZoneBox`.
- [ ] **Step 3:** Add `btnDrawerSubfolder` in `drawer_history.xml` below the cookies row.

### Task 2: Update `MainActivity.kt`
**Files:**
- Modify: `app/src/main/java/com/linkgrabber/app/ui/MainActivity.kt`

- [ ] **Step 1:** Update `EdgeToEdgeHelper.applyTopAndBottomImeInsets` call to pass `binding.homeScroll` as `bottomWrapper` (since `homeScroll` has `clipToPadding="false"`).
- [ ] **Step 2:** Remove `btnPresetSelector`, `updatePresetLabel`, `setupBottomInputBar`, `updateSubmitOrStopButton`, and `etUrlInput` references.
- [ ] **Step 3:** Wire `binding.btnTypeUrl.setOnClickListener { showTypeUrlDialog() }` and `dropZoneBox` click to read clipboard or open `showTypeUrlDialog()` when clipboard has no URL.
- [ ] **Step 4:** Wire `binding.drawerContent.btnDrawerSubfolder` to `showSubfolderDialog()` and update its label to reflect `prefs.customSubfolder`.

### Task 3: Verify tests, build, and update connected Android device
- [ ] **Step 1:** Run `./gradlew testDebugUnitTest assembleDebug` and verify all tests and build pass.
- [ ] **Step 2:** Check `adb devices`, run `./gradlew installDebug` (or `adb install -r`), and launch `com.linkgrabber.app/.ui.MainActivity` on the connected device.
