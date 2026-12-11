package ai.antigem.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.i18n.L
import ai.antigem.theme.AntiGemShapes
import ai.antigem.theme.ThemeManager
import ai.antigem.ui.components.GlassPreferences
import ai.antigem.ui.components.LiquidGlassSettingsSheet
import ai.antigem.ui.components.LiquidToggle
import ai.antigem.ui.components.LocalTalkBackOn
import ai.antigem.ui.components.a11yMinTouchTarget
import ai.antigem.ui.components.liquidGlass

/**
 * A floating Liquid Glass theme picker (opened from the sidebar). It covers only the bottom of the screen and takes
 * no touches outside itself, so the sidebar and the chat stay visible (and usable) behind it: a tap on a theme applies
 * it at once and the whole app shows it right away. Includes a live Liquid Glass toggle and quick optics customizer.
 */
@Composable
fun ThemeQuickPanel(themeMode: String, onSetThemeMode: (String) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onClose)
    val dark = ThemeManager.isDark
    val selectedId = if (dark) ThemeManager.darkId else ThemeManager.lightId
    val custom = ThemeManager.customThemes
    val themes = remember(custom, dark) { ThemeManager.all().filter { it.dark == dark } }
    val listState = rememberLazyListState()
    var showGlassSheet by remember { mutableStateOf(false) }

    // show the theme in use (with one neighbour before it) when the panel opens or the side changes
    LaunchedEffect(dark) {
        val i = themes.indexOfFirst { it.id == selectedId }
        if (i > 0) listState.scrollToItem(i - 1)
    }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .liquidGlass(shape = AntiGemShapes.large)
    ) {
        Column(Modifier.padding(top = 10.dp, bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Palette, null, tint = primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(L.common.themes, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = onSurface)
                Spacer(Modifier.weight(1f))
                ModeToggle(themeMode, onSetThemeMode)
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .a11yMinTouchTarget(LocalTalkBackOn.current)
                        .minimumInteractiveComponentSize()
                        .size(36.dp)
                ) {
                    Icon(Icons.Outlined.Close, L.common.close, tint = onSurface.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    L.settings.themeQuick.tapAThemeToTryIt,
                    style = MaterialTheme.typography.labelSmall,
                    color = onSurface.copy(alpha = 0.65f),
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(primary.copy(alpha = 0.14f))
                            .border(0.8.dp, primary.copy(alpha = 0.35f), CircleShape)
                            .clickable { showGlassSheet = true }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "Customize Glass Optics",
                            tint = primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Glass",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primary
                        )
                    }
                    LiquidToggle(
                        checked = GlassPreferences.enabled,
                        onCheckedChange = { GlassPreferences.updateEnabled(it) }
                    )
                }
            }
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(themes, key = { it.id }) { t ->
                    ThemeCard(
                        t, t.id == selectedId, MaterialTheme.colorScheme.surface, Modifier.width(138.dp),
                        onClick = { ThemeManager.select(t, switchMode = false) }, onDelete = null
                    )
                }
            }
        }
    }

    if (showGlassSheet) {
        LiquidGlassSettingsSheet(onDismiss = { showGlassSheet = false })
    }
}

/** Light / Dark / Auto as three small pills (the same setting as Settings → Appearance). */
@Composable
private fun ModeToggle(themeMode: String, onSetThemeMode: (String) -> Unit) {
    val options = listOf(
        Triple("LIGHT", L.settings.themeQuick.light, Icons.Outlined.LightMode),
        Triple("DARK", L.settings.themeQuick.dark, Icons.Outlined.DarkMode),
        Triple("SYSTEM", L.common.auto, Icons.Outlined.BrightnessAuto)
    )
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (mode, label, icon) -> ModePill(label, icon, themeMode == mode) { onSetThemeMode(mode) } }
    }
}

@Composable
private fun ModePill(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(3.dp))
        Text(label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = fg)
    }
}
