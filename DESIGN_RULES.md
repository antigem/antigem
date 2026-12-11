# AntiGem Design Rules — Liquid Glass & Material 3 Expressive

This document defines the canonical UI/UX contract for AntiGem. Before making UI changes, follow these rules and run the audit checklist below.

## 1. Visual Grammar
- **Primary Anchor**: Material 3 Expressive + Refractive Liquid Glass (Haze 2.2 on Android 12+ / API 31+, zero-allocation tinted scrim + hairline rim fallback on API 24–30 and low-RAM devices).
- **Spatial Calm**: Content (chat transcript, code blocks, chat list) owns the full edge-to-edge canvas. Chrome floats above content in restrained Liquid Glass capsules rather than opaque slabs with 1px dividers.
- **No Bordered Box Soup**: Never nest `Surface` inside `Surface` with competing `1.dp` `BorderStroke` outlines. Use tonal contrast, generous spacing, or Liquid Glass elevation instead.

## 2. Token Registry
| Concern | Source of Truth | Never Do |
|---|---|---|
| Colors | `MaterialTheme.colorScheme.*` & `AppColors.*` (`theme/AppTheme.kt`) | Hardcoded `Color(0xFF...)` in feature composables |
| Typography | `MaterialTheme.typography.*` (`theme/Type.kt`) | Inline `fontSize = 12.5.sp` / `9.5.sp` magic numbers |
| Shapes | `MaterialTheme.shapes.*` & `AntiGemShapes` (`theme/Shape.kt`) | Scattered `RoundedCornerShape(7.dp)` / `10.dp` literals |
| Spacing | `MaterialTheme.spacing.*` (`theme/Spacing.kt`) | Arbitrary `padding(13.dp)` / `padding(7.dp)` literals |
| Glass | `Modifier.liquidGlass(...)`, `GlassCircleButton`, `GlassPill`, `GlassBottomFade` (`ui/components/GlassSurface.kt`) | Raw `Modifier.blur()` on foreground text/cards |

## 3. Hard Anti-Slop Rules
1. **Touch Targets >= 48dp**: Every interactive button/icon must maintain at least a `48.dp` touch target (`Modifier.minimumInteractiveComponentSize()` or `48.dp` container).
2. **Edge-to-Edge Always On**: Both status bar and navigation bar stay transparent; lists apply `WindowInsets` via `contentPadding` so content scrolls smoothly behind floating glass chrome.
3. **Zero Decorative Infinite Animations**: No `rememberInfiniteTransition` glows/shimmers for static chrome. Motion must convey state changes (`AnimatedVisibility`, `animateContentSize`, spring detents) and honor system reduced-motion settings.
4. **No Card-in-Card Nesting**: Maximum 1 surface container depth; never combine `shadowElevation` + `BorderStroke` on the same card unless rendering the Liquid Glass specular rim.
5. **Theme & Accessibility Parity**: Every surface must pass WCAG-AA contrast in both Light and Dark themes (including custom wallpapers) and carry TalkBack `contentDescription` / `stateDescription`.

## 4. Verification Gate
Run before opening a PR:
- `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --console=plain`
- Static ban-pattern audit on modified files: no new `Color(0x`, no `rememberInfiniteTransition` decoration, no `< 48.dp` interactive icon buttons, no nested bordered `Surface` wrappers.
