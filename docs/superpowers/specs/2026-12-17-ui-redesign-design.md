# UI Redesign — Focused Drop-Canvas

## Intent & Why
Users pick their desired quality directly from the fetched preview card after pasting a link. Removing the top `"Best MP4"` preset picker and the bottom chat-style link input bar eliminates redundant controls and makes the home screen cleaner and more focused.

## Goals, Non-Goals, Anti-Goals
- **Goals:** Minimal top bar, prominent frosted drop/paste card as the primary entry point, inline quality preview + downloads list, and manual URL / save-subfolder access without permanent bars.
- **Non-Goals:** Changing `DownloadEngine`, `DownloadForegroundService`, `ShareActivity`, or `OnboardingActivity` behavior.
- **Anti-Goals:** Losing the ability to type a URL manually when the clipboard is empty, or breaking edge-to-edge bottom navigation-bar insets on `homeScroll`.

## Constraints
- Existing `EdgeToEdgeHelper` applies top and bottom system bar insets; with `bottomBarContainer` removed, `homeScroll` must receive bottom system bar inset padding directly.
- `MainActivity` must no longer reference removed views (`btnPresetSelector`, `tvPresetTitle`, `tvPresetVariant`, `bottomBarContainer`, `etUrlInput`, `btnPasteIcon`, `btnOptionsPlus`, `btnSubmitOrStop`).

## Approaches Considered
1. **Focused Drop-Canvas (Chosen):** Minimal top bar (`btnMenu`, `"Snatch"` title, `engineReadyDot`), prominent `dropZoneBox` with a `"Type URL"` fallback action opening a lightweight dialog, and save-subfolder moved to `drawer_history.xml`.
2. **Ultra-Minimal Clipboard-Only:** Clipboard + drag-and-drop only, no manual URL dialog or subfolder setting. Rejected because users get stuck if their clipboard is empty.

## Design Decisions
- **Top bar (`activity_main.xml`):** Keep `btnMenu` on the left; replace `btnPresetSelector` with a clean `"Snatch"` title `TextView` and `engineReadyDot` beside it.
- **Main canvas (`activity_main.xml`):** Remove `bottomBarContainer` completely and constrain `homeScroll` to `parent` bottom. Enrich `dropZoneBox` with clear tap-to-paste copy and a subtle `"Type URL"` button that opens a simple URL-entry `AlertDialog`.
- **Drawer (`drawer_history.xml`):** Add a `"Save subfolder"` button below the cookies row so users can still configure `prefs.customSubfolder`.
- **Insets (`MainActivity.kt` / `EdgeToEdgeHelper.kt`):** Apply top inset to `topBar` and bottom inset to `homeContentColumn` (or `homeScroll` with `clipToPadding="false"`).
