package ai.antigem.ui.onboarding

import ai.antigem.data.local.TermuxMirror
import ai.antigem.data.local.TermuxMirrorManager
import ai.antigem.data.local.TermuxMirrorRegion
import ai.antigem.data.local.TermuxMirrors
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Step 3: pick the Termux package mirror after the local Linux environment is installed. Confirming saves the choice
 * and switches the environment; skipping keeps the current sources. The current mirror is preselected and marked, and
 * the list shows every mirror from termux-tools, grouped by region.
 */
@Composable
internal fun MirrorStep(onApplied: () -> Unit, onSkip: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = remember(context) { TermuxMirrorManager.current(context) }
    var selectedId by rememberSaveable { mutableStateOf(current.id) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selected = remember(selectedId) { TermuxMirrors.byId(selectedId) }
    val grouped = remember { TermuxMirrors.byRegion }

    fun confirm() {
        val mirror = selected ?: return
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                if (mirror.id != current.id && !TermuxMirrorManager.isReachable(mirror)) {
                    null
                } else {
                    runCatching { TermuxMirrorManager.apply(context.applicationContext, mirror) }
                }
            }
            busy = false
            if (outcome == null) {
                error = L.onboarding.mirror.unreachable(mirror.name)
            } else {
                outcome.onSuccess { changedNow ->
                    AppToastHelper.showToast(
                        if (changedNow) L.onboarding.mirror.applied(mirror.name)
                        else L.onboarding.mirror.savedForInstall,
                        ChatToastType.SUCCESS
                    )
                    onApplied()
                }.onFailure { failure ->
                    error = L.onboarding.mirror.failed(failure.localizedMessage ?: L.common.failed)
                }
            }
        }
    }

    SetupPage(
        icon = Icons.Outlined.Public,
        title = L.onboarding.mirror.title,
        subtitle = L.onboarding.mirror.subtitle,
        bottom = {
            SetupPrimaryButton(
                text = if (busy) L.onboarding.mirror.applying else L.onboarding.mirror.apply,
                enabled = selected != null && !busy,
                icon = Icons.Default.Check,
                onClick = { confirm() }
            )
            SetupTextButton(
                text = L.common.skip,
                onClick = { if (!busy) onSkip() },
                enabled = !busy
            )
        }
    ) {
        val message = error
        if (message != null) {
            SetupCard(tint = AppColors.danger) {
                Text(
                    message,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = AppColors.onBackground
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        TermuxMirrorRegion.entries.forEach { region ->
            val mirrors = grouped[region].orEmpty()
            if (mirrors.isNotEmpty()) {
                SetupSectionTitle(regionLabel(region))
                SetupCard(Modifier.selectableGroup()) {
                    mirrors.forEachIndexed { index, mirror ->
                        if (index > 0) {
                            HorizontalDivider(color = AppColors.border.copy(alpha = 0.4f))
                        }
                        MirrorRow(
                            mirror = mirror,
                            selected = selectedId == mirror.id,
                            current = current.id == mirror.id,
                            enabled = !busy,
                            onClick = {
                                selectedId = mirror.id
                                error = null
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MirrorRow(mirror: TermuxMirror, selected: Boolean, current: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp)
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.10f) else Color.Transparent)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .then(
                    if (selected) Modifier.background(accent)
                    else Modifier.border(1.5.dp, AppColors.border, CircleShape)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                mirror.name,
                fontSize = 14.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                mirror.host,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace,
                color = AppColors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (current) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.clip(RoundedCornerShape(8.dp)).background(accent.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    L.onboarding.mirror.current,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1
                )
            }
        }
    }
}

private fun regionLabel(region: TermuxMirrorRegion): String = when (region) {
    TermuxMirrorRegion.DEFAULT -> L.onboarding.mirror.groupGlobal
    TermuxMirrorRegion.CHINESE_MAINLAND -> L.onboarding.mirror.groupChineseMainland
    TermuxMirrorRegion.ASIA -> L.onboarding.mirror.groupAsia
    TermuxMirrorRegion.EUROPE -> L.onboarding.mirror.groupEurope
    TermuxMirrorRegion.NORTH_AMERICA -> L.onboarding.mirror.groupNorthAmerica
    TermuxMirrorRegion.OCEANIA -> L.onboarding.mirror.groupOceania
    TermuxMirrorRegion.RUSSIA -> L.onboarding.mirror.groupRussia
    TermuxMirrorRegion.SOUTH_AMERICA -> L.onboarding.mirror.groupSouthAmerica
}
