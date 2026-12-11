package ai.antigem.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.theme.AntiGemShapes
import ai.antigem.theme.AppTheme
import ai.antigem.theme.BuiltInThemes
import ai.antigem.theme.ThemeManager
import ai.antigem.theme.isAppInDarkTheme
import ai.antigem.theme.themeCardWallpaper
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.searchTarget
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.components.GlassPreferences
import ai.antigem.ui.components.LiquidGlassSettingsSheet
import ai.antigem.ui.components.LiquidToggle
import ai.antigem.ui.components.LocalTalkBackOn
import ai.antigem.ui.components.a11yMinTouchTarget
import ai.antigem.ui.components.glassCard
import kotlin.math.roundToInt

/**
 * Settings → Themes: pick the light theme and the dark theme from previews of every built-in and custom theme.
 * Atop all themes sits the signature Liquid Glass Studio hero (Liquid Porcelain Light + Liquid Obsidian Dark,
 * live LiquidToggle controls, and the interactive Liquid Glass Optics customizer).
 */
@Composable
fun ThemeGallery(cardBg: Color, themeMode: String, onSetThemeMode: (String) -> Unit) {
    val lightId = ThemeManager.lightId
    val darkId = ThemeManager.darkId
    val custom = ThemeManager.customThemes
    val all = remember(custom) { ThemeManager.all() }
    var toDelete by remember { mutableStateOf<AppTheme?>(null) }
    var showGlassSheet by remember { mutableStateOf(false) }

    fun pick(t: AppTheme) {
        // a fixed mode switches to the picked theme's side so it shows at once; Auto keeps following the system
        ThemeManager.select(t, switchMode = false)
        val wantMode = if (t.dark) "DARK" else "LIGHT"
        if (themeMode != "SYSTEM" && themeMode != wantMode) onSetThemeMode(wantMode)
    }

    val flagshipLight = remember(all) { all.firstOrNull { it.id == BuiltInThemes.LIQUID_GLASS_LIGHT } }
    val flagshipDark = remember(all) { all.firstOrNull { it.id == BuiltInThemes.LIQUID_GLASS_DARK } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Signature Grand Liquid Glass Appearance Hero (atop all themes, works across Light & Dark + all other themes)
        if (flagshipLight != null && flagshipDark != null) {
            LiquidGlassHeroCard(
                flagshipLight = flagshipLight,
                flagshipDark = flagshipDark,
                isLightSelected = lightId == flagshipLight.id,
                isDarkSelected = darkId == flagshipDark.id,
                onPickLight = { pick(flagshipLight) },
                onPickDark = { pick(flagshipDark) },
                onOpenOpticalCustomizer = { showGlassSheet = true }
            )
        }

        // what shows behind the chat: the theme's wallpaper, none, or the user's picture
        ChatWallpaperCard(cardBg)
        SearchableSetting(
            SettingsSection.THEMES, L.settings.themeGallery.lightTheme, hint = L.settings.themeGallery.usedInLightModeAndBy,
            keywords = "colors palette day liquid porcelain glass"
        ) {
            GalleryHeader(L.settings.themeGallery.lightTheme, L.settings.themeGallery.usedInLightModeAndBy)
        }
        ThemeGrid(all.filter { !it.dark }, lightId, cardBg, ::pick) { toDelete = it }
        SearchableSetting(
            SettingsSection.THEMES, L.settings.themeGallery.darkTheme, hint = L.settings.themeGallery.usedInDarkModeAndBy,
            keywords = "colors palette night liquid obsidian glass"
        ) {
            GalleryHeader(L.settings.themeGallery.darkTheme, L.settings.themeGallery.usedInDarkModeAndBy)
        }
        ThemeGrid(all.filter { it.dark }, darkId, cardBg, ::pick) { toDelete = it }
        Text(
            L.settings.themeGallery.makeYourOwnAddTheTheme,
            fontSize = 11.5.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
    }

    if (showGlassSheet) {
        LiquidGlassSettingsSheet(onDismiss = { showGlassSheet = false })
    }

    toDelete?.let { t ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete “${t.name}”?") },
            text = { Text(L.settings.themeGallery.thisCustomThemeIsRemovedIf) },
            confirmButton = { TextButton(onClick = { ThemeManager.deleteCustom(t.id); toDelete = null }) { Text(L.common.delete) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(L.common.cancel) } }
        )
    }
}

/**
 * Grand flagship Liquid Glass card pinned atop ThemeGallery:
 * 1) One-tap dual Light/Dark signature theme picker (Liquid Porcelain & Liquid Obsidian).
 * 2) Live LiquidToggle for global AGSL refraction + Pure Black AMOLED toggle.
 * 3) One-tap launcher for the interactive Liquid Glass Optics customizer sheet.
 */
@Composable
private fun LiquidGlassHeroCard(
    flagshipLight: AppTheme,
    flagshipDark: AppTheme,
    isLightSelected: Boolean,
    isDarkSelected: Boolean,
    onPickLight: () -> Unit,
    onPickDark: () -> Unit,
    onOpenOpticalCustomizer: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = isAppInDarkTheme()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard(shape = AntiGemShapes.large, accentGlow = scheme.primary, elevated = true)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(scheme.primary.copy(alpha = 0.28f), scheme.secondary.copy(alpha = 0.22f))
                        )
                    )
                    .border(1.dp, scheme.primary.copy(alpha = 0.38f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Liquid Glass Studio",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface
                )
                Text(
                    text = "Real-time lens refraction across every theme — plus signature Light & Dark glass palettes",
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    color = scheme.onSurfaceVariant
                )
            }
        }

        // Dual flagship switcher: Liquid Porcelain (Light) + Liquid Obsidian (Dark)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlagshipThemePill(
                title = flagshipLight.name,
                subtitle = "Light Glass",
                isLight = true,
                selected = isLightSelected,
                onClick = onPickLight,
                modifier = Modifier.weight(1f)
            )
            FlagshipThemePill(
                title = flagshipDark.name,
                subtitle = "Dark Glass",
                isLight = false,
                selected = isDarkSelected,
                onClick = onPickDark,
                modifier = Modifier.weight(1f)
            )
        }

        // Master Liquid Glass Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(scheme.onSurface.copy(alpha = 0.05f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = "Use Liquid Glass",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface
                )
                Text(
                    text = "${GlassPreferences.blurDp.roundToInt()} dp blur · ${GlassPreferences.refractionDp.roundToInt()} dp lens · ${(GlassPreferences.tintAlpha * 100f).roundToInt()}% tint",
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant
                )
            }
            LiquidToggle(
                checked = GlassPreferences.enabled,
                onCheckedChange = { GlassPreferences.updateEnabled(it) }
            )
        }

        // Pure Black AMOLED Toggle (Dark mode only)
        if (isDark) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.onSurface.copy(alpha = 0.05f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Pure Black Canvas",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "True OLED black behind dark glass chrome",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant
                    )
                }
                LiquidToggle(
                    checked = GlassPreferences.pureBlackMode,
                    onCheckedChange = { GlassPreferences.updatePureBlackMode(it) }
                )
            }
        }

        // Customize Glass Optics Button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(
                    Brush.horizontalGradient(
                        listOf(scheme.primary.copy(alpha = 0.16f), scheme.secondary.copy(alpha = 0.14f))
                    ),
                    CircleShape
                )
                .border(1.dp, scheme.primary.copy(alpha = 0.35f), CircleShape)
                .clickable(onClick = onOpenOpticalCustomizer)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Tune,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = "Customize Glass Optics",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = scheme.primary
            )
        }
    }
}

@Composable
private fun FlagshipThemePill(
    title: String,
    subtitle: String,
    isLight: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val bgBrush = if (isLight) {
        Brush.linearGradient(listOf(Color(0xFFEAF2FF), Color(0xFFF8FAFF), Color(0xFFEDE7FF)))
    } else {
        Brush.linearGradient(listOf(Color(0xFF0A1428), Color(0xFF090D18), Color(0xFF171330)))
    }
    val fg = if (isLight) Color(0xFF0F172A) else Color(0xFFF3F6FF)
    val subFg = if (isLight) Color(0xFF475569) else Color(0xFF94A3B8)
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(bgBrush, shape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) accent else fg.copy(alpha = 0.16f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(if (isLight) Color.White.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isLight) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                contentDescription = null,
                tint = if (isLight) Color(0xFF2563EB) else Color(0xFF7DD3FC),
                modifier = Modifier.size(15.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 10.sp,
                color = subFg,
                maxLines = 1
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = L.common.inUse,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun GalleryHeader(title: String, hint: String) {
    Column {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(hint, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
    }
}

@Composable
private fun ThemeGrid(themes: List<AppTheme>, selectedId: String, cardBg: Color, onPick: (AppTheme) -> Unit, onDelete: (AppTheme) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        themes.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { t ->
                    ThemeCard(t, t.id == selectedId, cardBg, Modifier.weight(1f), { onPick(t) }, if (t.builtIn) null else ({ onDelete(t) }))
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * A small live preview: the theme's background, a card with text lines and a button, your bubble, and status dots.
 * Also used by the floating [ThemeQuickPanel].
 */
@Composable
internal fun ThemeCard(t: AppTheme, selected: Boolean, cardBg: Color, modifier: Modifier, onClick: () -> Unit, onDelete: (() -> Unit)?) {
    val c = remember(t) { ThemeManager.resolvedColors(t).mapValues { Color(it.value.toInt()) } }
    fun col(k: String, d: Color = Color.Gray) = c[k] ?: d
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    val isFlagship = t.id == BuiltInThemes.LIQUID_GLASS_DARK || t.id == BuiltInThemes.LIQUID_GLASS_LIGHT
    Column(
        modifier
            // a theme opened from Settings search
            .searchTarget(SettingsSection.THEMES, t.name)
            .clip(shape)
            .background(cardBg)
            .border(if (selected) 2.dp else 1.dp, if (selected) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape)
            .clickable { onClick() }
    ) {
        // the theme's background, and its wallpaper when it has one
        Box(Modifier.fillMaxWidth().height(84.dp).background(col("background")).themeCardWallpaper(t).padding(8.dp)) {
            // a frosted glass-tinted card with two text lines and a button
            Column(
                Modifier
                    .fillMaxWidth(0.72f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(col("card", col("surface")).copy(alpha = if (isFlagship) 0.82f else 0.96f))
                    .border(
                        width = 0.75.dp,
                        color = if (t.dark) Color.White.copy(alpha = if (isFlagship) 0.22f else 0.08f)
                                else Color.White.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(8.dp)
                    )
                    .padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(Modifier.fillMaxWidth(0.8f).height(5.dp).clip(RoundedCornerShape(50)).background(col("on_background")))
                Box(Modifier.fillMaxWidth(0.55f).height(4.dp).clip(RoundedCornerShape(50)).background(col("text_secondary", col("on_surface_variant"))))
                Box(Modifier.width(30.dp).height(10.dp).clip(RoundedCornerShape(50)).background(col("primary")))
            }
            // your message bubble
            Box(
                Modifier.align(Alignment.TopEnd).width(34.dp).height(14.dp)
                    .clip(RoundedCornerShape(7.dp)).background(col("user_bubble", col("surface_variant")))
            )
            // a code strip and the status colors
            Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(RoundedCornerShape(4.dp)).background(col("code_bg")).padding(horizontal = 4.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf("syntax_keyword", "syntax_string", "syntax_function").forEach { k ->
                        Box(Modifier.width(9.dp).height(3.dp).clip(RoundedCornerShape(50)).background(col(k)))
                    }
                }
                Spacer(Modifier.width(6.dp))
                listOf("success", "warning", "danger", "info").forEach { k ->
                    Box(Modifier.padding(end = 3.dp).size(7.dp).clip(CircleShape).background(col(k)))
                }
            }
            // Badge in the preview's top-right corner (flagship sparkle, default star, world landscape, or custom brush)
            when {
                isFlagship -> {
                    Box(
                        Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(19.dp)
                            .clip(CircleShape).background(accent)
                            .border(1.5.dp, col("background"), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.AutoAwesome, "Liquid Glass Signature", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp))
                    }
                }
                BuiltInThemes.recommendedRank(t) == 0 -> {
                    Box(
                        Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(18.dp)
                            .clip(CircleShape).background(accent)
                            .border(1.5.dp, col("background"), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Star, L.settings.themeGallery.defaultTheme, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp))
                    }
                }
                ai.antigem.theme.themeHasWallpaper(t) -> {
                    Box(
                        Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(18.dp)
                            .clip(CircleShape).background(accent)
                            .border(1.5.dp, col("background"), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Landscape, L.settings.chatWallpaper.withAWallpaper, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp))
                    }
                }
                !t.builtIn -> {
                    Box(
                        Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(18.dp)
                            .clip(CircleShape).background(MaterialTheme.colorScheme.tertiary)
                            .border(1.5.dp, col("background"), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Brush, L.settings.themeGallery.customTheme, tint = MaterialTheme.colorScheme.onTertiary, modifier = Modifier.size(11.dp))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.name, fontSize = 12.5.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface)
            }
            if (onDelete != null) {
                // TalkBack on: a 48dp target around the same 18dp icon
                Box(Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(18.dp).clip(CircleShape).clickable { onDelete() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Delete, L.common.delete, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(4.dp))
            }
            if (selected) Icon(Icons.Filled.CheckCircle, L.common.inUse, tint = accent, modifier = Modifier.size(18.dp))
        }
    }
}
