# Design Canvas Integration Guide

The upgraded Jetpack Compose **Design Canvas** module lives in:
- `app/src/main/java/ai/antigem/ui/design/DesignCanvasModels.kt`
- `app/src/main/java/ai/antigem/ui/design/DesignCodeExporter.kt`
- `app/src/main/java/ai/antigem/ui/design/DesignCanvasViewModel.kt`
- `app/src/main/java/ai/antigem/ui/design/DesignCanvasScreen.kt`

## Features Included
- **Agent Live Call Bar**: Hands-free voice bar inside the canvas with mute toggle, live status/caption, and one-tap **Share Selected Element / Full Canvas** context push. Hooks directly into `ai.antigem.data.voice.AgyVoiceCall`.
- **Pinned Review Comments**: Drop numbered comment bubbles directly on the canvas or on any element, reply in threads, resolve/reopen, toggle pin visibility, or tap **Apply with AI** to send that exact comment + node JSON to Chat.
- **Targeted "Change This" Edits**: Select any single element for instant one-tap transforms (`Pill Shape`, `Accent Fill`, `Ghost Outline`, `Soft Card`, `Bold Title`, `Compact`) or send a surgical AI edit instruction scoped strictly to that element.
- **Full Design Workspace**: Direct corner drag resizing, smart center/edge alignment guides, Align-in-Frame controls, Device Frame Switcher (Phone/Tablet/Desktop/Watch/Card), Fill/Border/Text color swatches, typography controls, Layers z-ordering & lock/visibility, Preview Mode, Templates, and live export to **Jetpack Compose**, **HTML + Tailwind CSS**, and **JSON Design Tokens**.

## Wire into the Pages feature (5 small edits)

### 1. `app/src/main/java/ai/antigem/AppViewMode.kt`
```kotlin
enum class AppViewMode {
    CHAT,
    IDE,
    TERMINAL,
    // ...existing entries...
    DESIGN,
}
```

### 2. `app/src/main/java/ai/antigem/ui/components/PageOverview.kt`
Inside `overviewPage(id: String)`:
```kotlin
"design" -> OverviewPage("design", AppViewMode.DESIGN, "Design", Icons.Outlined.DesignServices)
```

### 3. `app/src/main/java/ai/antigem/ui/components/FloatingSwitcherWidget.kt`
```kotlin
"design" -> currentViewMode == AppViewMode.DESIGN
```
and
```kotlin
"design" -> Icons.Outlined.DesignServices
```

### 4. `app/src/main/java/ai/antigem/data/preferences/BottomNavigation.kt`
Add `"design"` to the default `overview` / `pages` list (and migrate existing installs once, matching `teams` / `notes` / `network`).

### 5. `app/src/main/java/ai/antigem/MainActivity.kt`
Restore `"DESIGN" -> AppViewMode.DESIGN` and mount the pane with `AgyVoiceCall` connected:
```kotlin
import ai.antigem.data.voice.AgyVoiceCall
import ai.antigem.ui.design.DesignCanvasScreen

PaneBox(
    visibleMode == AppViewMode.DESIGN,
    modifier = Modifier.pageSnapshotSource(AppViewMode.DESIGN, pageOverviewInUse)
) {
    DesignCanvasScreen(
        onAskAi = { prompt ->
            nav.open(AppViewMode.CHAT)
            // Forward `prompt` into the active ChatViewModel composer/send action
        },
        onOpenInIde = { filename, code ->
            nav.open(AppViewMode.IDE)
        },
        onStartLiveCall = {
            if (AgyVoiceCall.state.value.active) {
                AgyVoiceCall.setMinimized(false)
            } else {
                // Trigger your existing VoiceCallLauncher.launch(this@MainActivity)
            }
        },
        onEndLiveCall = {
            if (AgyVoiceCall.state.value.inCall) {
                AgyVoiceCall.end()
            }
        }
    )
}
```
