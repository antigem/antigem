package ai.antigem.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.theme.isAppInDarkTheme

val ClaudeAccent = Color(0xFFD97757)

/** Antigravity's color across the app (same blue as its settings group). */
val AgyAccent = Color(0xFF3B82F6)

/** OpenCode's color across the app. */
val OpenCodeAccent = Color(0xFF10B981)

/** Codex's color across the app. */
val CodexAccent = Color(0xFF8B5CF6)

/** The Local agent's (on-device models) color across the app. */
val LocalAccent = Color(0xFF0EA5E9)

/** DeepSeek Harness's color across the app (DeepSeek's blue). */
val DshAccent = Color(0xFF4D6BFE)

fun AgentKind.label(): String = when (this) {
    AgentKind.AGY -> L.common.antigravity
    AgentKind.CLAUDE -> L.common.claudeCode
    AgentKind.OPENCODE -> "OpenCode"
    AgentKind.CODEX -> L.common.codex
    AgentKind.LOCAL -> L.common.onDevice
    AgentKind.DSH -> L.common.deepseekHarness
}

fun AgentKind.accent(): Color = when (this) {
    AgentKind.AGY -> AgyAccent
    AgentKind.CLAUDE -> ClaudeAccent
    AgentKind.OPENCODE -> OpenCodeAccent
    AgentKind.CODEX -> CodexAccent
    AgentKind.LOCAL -> LocalAccent
    AgentKind.DSH -> DshAccent
}

private val AGENT_ITEM_WIDTH = 64.dp
private val AGENT_ITEM_SPACING = 4.dp

/**
 * Sliding-Lens Liquid Glass Agent Dock for a new chat:
 * A real refracting Liquid Glass capsule housing each enabled agent's medallion with a smooth
 * spring-animated sliding translucent lens pill gliding behind the active selection.
 * Shows only [agents] (the enabled ones) and nothing when there is a single one.
 */
@Composable
fun AgentPicker(
    selected: AgentKind,
    onSelect: (AgentKind) -> Unit,
    modifier: Modifier = Modifier,
    agents: Collection<AgentKind> = AgentKind.entries,
    statusColors: Map<AgentKind, Color> = emptyMap(),
    statusLabels: Map<AgentKind, String> = emptyMap()
) {
    if (agents.size < 2) return
    val isDark = isAppInDarkTheme()
    val visibleAgents = remember(agents) { AgentKind.entries.filter { it in agents } }
    val selectedIndex = visibleAgents.indexOf(selected).coerceAtLeast(0)
    val selectedAccent by animateColorAsState(
        targetValue = selected.accent(),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "dockAccent"
    )
    val lensOffsetX by animateDpAsState(
        targetValue = (AGENT_ITEM_WIDTH + AGENT_ITEM_SPACING) * selectedIndex,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
        label = "slidingGlassLens"
    )

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .liquidGlass(shape = RoundedCornerShape(26.dp), elevated = true)
                .bouncyHorizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            // Sliding translucent Liquid Glass selection lens behind the active agent
            val lensShape = RoundedCornerShape(18.dp)
            Box(
                modifier = Modifier
                    .offset(x = lensOffsetX)
                    .width(AGENT_ITEM_WIDTH)
                    .height(82.dp)
                    .clip(lensShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                selectedAccent.copy(alpha = if (isDark) 0.24f else 0.16f),
                                selectedAccent.copy(alpha = if (isDark) 0.10f else 0.08f)
                            )
                        ),
                        lensShape
                    )
                    .border(
                        BorderStroke(
                            width = 1.dp,
                            brush = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = if (isDark) 0.36f else 0.85f),
                                    selectedAccent.copy(alpha = if (isDark) 0.42f else 0.30f)
                                )
                            )
                        ),
                        lensShape
                    )
            )

            Row(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(AGENT_ITEM_SPACING),
                verticalAlignment = Alignment.Top
            ) {
                visibleAgents.forEach { agent ->
                    AgentBadge(
                        agent = agent,
                        isSelected = agent == selected,
                        statusColor = statusColors[agent],
                        statusLabel = statusLabels[agent],
                        onClick = { onSelect(agent) }
                    )
                }
            }
        }
    }
}

/**
 * The empty chat's column: its last child (the slot of the new chat's [AgentPicker]) at the bottom, the others centered
 * as a group in the space above it, so the picker doesn't move when the card above it changes. Stacked from the top
 * when they don't fit (the column then scrolls).
 */
val CenteredAbovePinnedLast: Arrangement.Vertical = object : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        if (sizes.isEmpty()) return
        val last = sizes.size - 1
        var group = 0
        for (i in 0 until last) group += sizes[i]
        var y = ((totalSize - sizes[last] - group) / 2).coerceAtLeast(0)
        for (i in 0 until last) {
            outPositions[i] = y
            y += sizes[i]
        }
        outPositions[last] = (totalSize - sizes[last]).coerceAtLeast(y)
    }
}

/** The letters on an agent's badge; On-device has a phone instead (no brand name to shorten). */
private fun AgentKind.badgeLetters(): String? = when (this) {
    AgentKind.AGY -> "AGY"
    AgentKind.CLAUDE -> "CC"
    AgentKind.OPENCODE -> "OC"
    AgentKind.CODEX -> "CX"
    AgentKind.LOCAL -> null
    AgentKind.DSH -> "DS"
}

@Composable
private fun AgentBadge(
    agent: AgentKind,
    isSelected: Boolean,
    statusColor: Color?,
    statusLabel: String?,
    onClick: () -> Unit
) {
    val isDark = isAppInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    val accent = agent.accent()
    val name = agent.label()
    val description = if (statusLabel.isNullOrBlank()) name else "$name, $statusLabel"

    val iconScale by animateFloatAsState(
        targetValue = if (isSelected) 1.06f else 0.96f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium),
        label = "agentMedallionScale"
    )

    val itemShape = RoundedCornerShape(18.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(AGENT_ITEM_WIDTH)
            .clip(itemShape)
            // selectable: TalkBack says which agent is chosen (same tap and ripple as clickable)
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(vertical = 6.dp, horizontal = 3.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(46.dp)
                .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                .clearAndSetSemantics {}
        ) {
            val medallionBrush = if (isSelected) {
                Brush.linearGradient(
                    listOf(lerp(accent, Color.White, 0.20f), accent)
                )
            } else {
                Brush.verticalGradient(
                    listOf(
                        if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.85f),
                        accent.copy(alpha = if (isDark) 0.14f else 0.10f)
                    )
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .then(
                        if (isSelected) {
                            Modifier.shadow(
                                elevation = 8.dp,
                                shape = CircleShape,
                                ambientColor = accent.copy(alpha = 0.45f),
                                spotColor = accent.copy(alpha = 0.55f)
                            )
                        } else Modifier
                    )
                    .clip(CircleShape)
                    .background(medallionBrush, CircleShape)
                    .border(
                        width = if (isSelected) 1.dp else 0.75.dp,
                        color = if (isSelected) Color.White.copy(alpha = 0.46f)
                        else if (isDark) Color.White.copy(alpha = 0.14f) else scheme.onSurface.copy(alpha = 0.10f),
                        shape = CircleShape
                    )
            ) {
                val letters = agent.badgeLetters()
                val tint = if (isSelected) Color.White else accent
                if (letters != null) {
                    Text(
                        text = letters,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.2.sp,
                        color = tint,
                        maxLines = 1
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.PhoneAndroid,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
            statusColor?.let { dot ->
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(if (isDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(dot)
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = name,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) scheme.onSurface else scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {}
        )
    }
}

/** Small badge marking a Claude Code conversation in lists. */
@Composable
fun ClaudeBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(ClaudeAccent.copy(alpha = 0.16f))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(text = L.common.claude, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = ClaudeAccent)
    }
}
