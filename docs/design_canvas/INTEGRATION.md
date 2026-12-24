# Design Canvas Integration Guide

The standalone Jetpack Compose **Design Canvas** module is ready in:
- `app/src/main/java/ai/antigem/ui/design/DesignCanvasModels.kt`
- `app/src/main/java/ai/antigem/ui/design/DesignCodeExporter.kt`
- `app/src/main/java/ai/antigem/ui/design/DesignCanvasViewModel.kt`
- `app/src/main/java/ai/antigem/ui/design/DesignCanvasScreen.kt`

Zero extra Gradle dependencies are required (uses only Compose Material 3, standard `material-icons-extended`, and Android's built-in `org.json`).

## Wire into the Pages feature (5 small edits)

### 1. `app/src/main/java/ai/antigem/AppViewMode.kt`
Add `DESIGN` to the `AppViewMode` enum (never rely on ordinals):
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
Add `"design"` inside `overviewPage(id: String)`:
```kotlin
"design" -> OverviewPage("design", AppViewMode.DESIGN, "Design", Icons.Outlined.DesignServices)
```

### 3. `app/src/main/java/ai/antigem/ui/components/FloatingSwitcherWidget.kt`
Add `"design"` to the active-mode check and icon mapping:
```kotlin
"design" -> currentViewMode == AppViewMode.DESIGN
```
and
```kotlin
"design" -> Icons.Outlined.DesignServices
```

### 4. `app/src/main/java/ai/antigem/data/preferences/BottomNavigation.kt`
Include `"design"` in the default `overview` / `pages` list (and add a one-time migration like `teams` / `notes` / `network` so existing installs see the new Design card inside **Pages**).

### 5. `app/src/main/java/ai/antigem/MainActivity.kt`
Map `"DESIGN"` in deep-link/state restoration and render the page inside the pane host:
```kotlin
"DESIGN" -> AppViewMode.DESIGN
```
and
```kotlin
PaneBox(visibleMode == AppViewMode.DESIGN, modifier = Modifier.pageSnapshotSource(AppViewMode.DESIGN, pageOverviewInUse)) {
    DesignCanvasScreen(
        onAskAi = { prompt ->
            // Switch to Chat and pre-fill or send the design JSON prompt
            nav.open(AppViewMode.CHAT)
        },
        onOpenInIde = { filename, code ->
            // Optional: write buffer to IDE and switch to AppViewMode.IDE
            nav.open(AppViewMode.IDE)
        }
    )
}
```
