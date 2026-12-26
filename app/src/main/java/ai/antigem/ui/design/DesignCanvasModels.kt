package ai.antigem.ui.design

import androidx.compose.ui.graphics.Color

enum class DesignTool(val label: String) {
    SELECT("Select"),
    PAN("Pan"),
    COMMENT("Comment"),
    FRAME("Frame"),
    TEXT("Text"),
    BUTTON("Button"),
    CARD("Card"),
    INPUT("Input"),
    NAVBAR("Navbar"),
    BADGE("Badge"),
    DIVIDER("Divider")
}

enum class DesignNodeType(val label: String) {
    FRAME("Frame"),
    TEXT("Text"),
    RECTANGLE("Rectangle"),
    BUTTON("Button"),
    CARD("Card"),
    INPUT("Input"),
    NAVBAR("Navbar"),
    BADGE("Badge"),
    DIVIDER("Divider"),
    AVATAR("Avatar")
}

enum class DevicePreset(val label: String, val width: Float, val height: Float) {
    PHONE("Phone (390×844)", 390f, 844f),
    TABLET("Tablet (768×1024)", 768f, 1024f),
    DESKTOP("Desktop (1280×720)", 1280f, 720f),
    WATCH("Watch (220×270)", 220f, 270f),
    SQUARE("Card (420×420)", 420f, 420f)
}

enum class ExportFormat(val label: String, val extension: String) {
    COMPOSE("Compose", "kt"),
    HTML_TAILWIND("HTML / Tailwind", "html"),
    JSON_TOKENS("Design Tokens", "json")
}

enum class AlignAction(val label: String) {
    LEFT("Left"),
    CENTER_H("Center H"),
    RIGHT("Right"),
    TOP("Top"),
    CENTER_V("Middle"),
    BOTTOM("Bottom"),
    CENTER_FRAME("Center")
}

enum class QuickEditPreset(val label: String) {
    PILL("Pill Shape"),
    ACCENT("Accent Fill"),
    OUTLINE("Ghost Outline"),
    ELEVATED("Soft Card"),
    BOLD_TITLE("Bold Title"),
    COMPACT("Compact")
}

enum class LiveCallPhase(val statusLabel: String) {
    IDLE("Ready"),
    CONNECTING("Connecting live agent…"),
    LISTENING("Listening — describe your UI change"),
    SPEAKING("Agent responding…")
}

data class LiveCallUiState(
    val active: Boolean = false,
    val muted: Boolean = false,
    val phase: LiveCallPhase = LiveCallPhase.IDLE,
    val lastCaption: String = ""
)

data class DesignNode(
    val id: String,
    val type: DesignNodeType,
    val name: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val fillHex: String = "#2A2A2A",
    val strokeHex: String = "#3F3F3F",
    val strokeWidth: Float = 1f,
    val cornerRadius: Float = 12f,
    val opacity: Float = 1f,
    val text: String = "",
    val textColorHex: String = "#F5F2EC",
    val fontSize: Float = 14f,
    val fontBold: Boolean = false,
    val shadowElevation: Float = 0f,
    val visible: Boolean = true,
    val locked: Boolean = false,
    val parentId: String? = null
)

data class DesignCommentReply(
    val id: String,
    val author: String = "You",
    val text: String
)

data class DesignComment(
    val id: String,
    val nodeId: String?,
    val x: Float,
    val y: Float,
    val author: String = "You",
    val text: String,
    val resolved: Boolean = false,
    val replies: List<DesignCommentReply> = emptyList()
)

data class DesignTemplate(
    val id: String,
    val name: String,
    val description: String,
    val preset: DevicePreset,
    val buildNodes: () -> List<DesignNode>
)

data class AlignmentGuide(
    val isVertical: Boolean,
    val position: Float
)

data class DesignCanvasState(
    val nodes: List<DesignNode> = emptyList(),
    val selectedNodeId: String? = null,
    val activeTool: DesignTool = DesignTool.SELECT,
    val activePreset: DevicePreset = DevicePreset.PHONE,
    val zoom: Float = 0.8f,
    val panX: Float = 52f,
    val panY: Float = 84f,
    val snapToGrid: Boolean = true,
    val gridSize: Float = 8f,
    val showGrid: Boolean = true,
    val showComments: Boolean = true,
    val previewMode: Boolean = false,
    val guides: List<AlignmentGuide> = emptyList(),
    val comments: List<DesignComment> = emptyList(),
    val activeCommentId: String? = null,
    val liveCall: LiveCallUiState = LiveCallUiState(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val exportFormat: ExportFormat = ExportFormat.COMPOSE
) {
    val selectedNode: DesignNode?
        get() = nodes.firstOrNull { it.id == selectedNodeId }

    val unresolvedCommentsCount: Int
        get() = comments.count { !it.resolved }
}

fun parseHexColor(hex: String, fallback: Color = Color(0xFF2A2A2A)): Color {
    return runCatching {
        val clean = hex.trim().removePrefix("#")
        val parsed = when (clean.length) {
            6 -> 0xFF000000L or clean.toLong(16)
            8 -> clean.toLong(16)
            else -> return fallback
        }
        Color(parsed)
    }.getOrDefault(fallback)
}

object DesignPalettePresets {
    val swatches = listOf(
        "#1A1A1A", "#242424", "#2E2E2E", "#3F3F3F",
        "#F5F2EC", "#A8A29E", "#E88B4D", "#D97736",
        "#3B82F6", "#10B981", "#8B5CF6", "#EF4444",
        "#F59E0B", "#06B6D4", "#EC4899", "#00000000"
    )
}

object DesignTemplates {
    val all: List<DesignTemplate> = listOf(
        DesignTemplate(
            id = "login",
            name = "Mobile Login",
            description = "Clean dark sign-in screen with inputs and CTA",
            preset = DevicePreset.PHONE
        ) {
            listOf(
                DesignNode(
                    id = "frame_login",
                    type = DesignNodeType.FRAME,
                    name = "Login Screen",
                    x = 0f, y = 0f, width = 390f, height = 844f,
                    fillHex = "#1A1A1A", strokeHex = "#3F3F3F", strokeWidth = 1f, cornerRadius = 28f
                ),
                DesignNode(
                    id = "login_badge",
                    type = DesignNodeType.AVATAR,
                    name = "Brand Mark",
                    x = 163f, y = 112f, width = 64f, height = 64f,
                    fillHex = "#E88B4D", strokeWidth = 0f, cornerRadius = 20f,
                    text = "A", textColorHex = "#1A1A1A", fontSize = 26f, fontBold = true,
                    parentId = "frame_login"
                ),
                DesignNode(
                    id = "login_title",
                    type = DesignNodeType.TEXT,
                    name = "Heading",
                    x = 32f, y = 204f, width = 326f, height = 40f,
                    fillHex = "#00000000", strokeWidth = 0f,
                    text = "Welcome back", textColorHex = "#F5F2EC", fontSize = 26f, fontBold = true,
                    parentId = "frame_login"
                ),
                DesignNode(
                    id = "login_sub",
                    type = DesignNodeType.TEXT,
                    name = "Subtitle",
                    x = 32f, y = 248f, width = 326f, height = 28f,
                    fillHex = "#00000000", strokeWidth = 0f,
                    text = "Sign in to continue to your workspace",
                    textColorHex = "#A8A29E", fontSize = 14f,
                    parentId = "frame_login"
                ),
                DesignNode(
                    id = "login_email",
                    type = DesignNodeType.INPUT,
                    name = "Email Field",
                    x = 32f, y = 312f, width = 326f, height = 52f,
                    fillHex = "#242424", strokeHex = "#3F3F3F", cornerRadius = 14f,
                    text = "you@example.com", textColorHex = "#A8A29E", fontSize = 14f,
                    parentId = "frame_login"
                ),
                DesignNode(
                    id = "login_pw",
                    type = DesignNodeType.INPUT,
                    name = "Password Field",
                    x = 32f, y = 380f, width = 326f, height = 52f,
                    fillHex = "#242424", strokeHex = "#3F3F3F", cornerRadius = 14f,
                    text = "••••••••••", textColorHex = "#A8A29E", fontSize = 14f,
                    parentId = "frame_login"
                ),
                DesignNode(
                    id = "login_cta",
                    type = DesignNodeType.BUTTON,
                    name = "Sign In CTA",
                    x = 32f, y = 464f, width = 326f, height = 52f,
                    fillHex = "#E88B4D", strokeWidth = 0f, cornerRadius = 14f,
                    text = "Sign In", textColorHex = "#1A1A1A", fontSize = 16f, fontBold = true,
                    parentId = "frame_login"
                )
            )
        },
        DesignTemplate(
            id = "dashboard",
            name = "Dashboard KPI",
            description = "Overview screen with metric cards and quick action",
            preset = DevicePreset.PHONE
        ) {
            listOf(
                DesignNode(
                    id = "frame_dash",
                    type = DesignNodeType.FRAME,
                    name = "Dashboard",
                    x = 0f, y = 0f, width = 390f, height = 844f,
                    fillHex = "#1A1A1A", strokeHex = "#3F3F3F", strokeWidth = 1f, cornerRadius = 28f
                ),
                DesignNode(
                    id = "dash_nav",
                    type = DesignNodeType.NAVBAR,
                    name = "Top Bar",
                    x = 16f, y = 24f, width = 358f, height = 48f,
                    fillHex = "#242424", strokeHex = "#333333", cornerRadius = 14f,
                    text = "Overview", textColorHex = "#F5F2EC", fontSize = 16f, fontBold = true,
                    parentId = "frame_dash"
                ),
                DesignNode(
                    id = "dash_kpi_1",
                    type = DesignNodeType.CARD,
                    name = "Active Users Card",
                    x = 24f, y = 104f, width = 163f, height = 112f,
                    fillHex = "#242424", strokeHex = "#3F3F3F", cornerRadius = 18f,
                    text = "12.4K\nActive users", textColorHex = "#F5F2EC", fontSize = 18f, fontBold = true,
                    parentId = "frame_dash"
                ),
                DesignNode(
                    id = "dash_kpi_2",
                    type = DesignNodeType.CARD,
                    name = "Conversion Card",
                    x = 203f, y = 104f, width = 163f, height = 112f,
                    fillHex = "#242424", strokeHex = "#E88B4D", cornerRadius = 18f,
                    text = "4.8%\nConversion", textColorHex = "#E88B4D", fontSize = 18f, fontBold = true,
                    parentId = "frame_dash"
                ),
                DesignNode(
                    id = "dash_hero",
                    type = DesignNodeType.CARD,
                    name = "Activity Summary",
                    x = 24f, y = 236f, width = 342f, height = 180f,
                    fillHex = "#242424", strokeHex = "#3F3F3F", cornerRadius = 20f,
                    text = "Weekly Revenue\n+18.2% vs last week", textColorHex = "#F5F2EC", fontSize = 16f, fontBold = true,
                    parentId = "frame_dash"
                ),
                DesignNode(
                    id = "dash_btn",
                    type = DesignNodeType.BUTTON,
                    name = "Export Report",
                    x = 24f, y = 440f, width = 342f, height = 50f,
                    fillHex = "#E88B4D", strokeWidth = 0f, cornerRadius = 14f,
                    text = "Export Report", textColorHex = "#1A1A1A", fontSize = 15f, fontBold = true,
                    parentId = "frame_dash"
                )
            )
        },
        DesignTemplate(
            id = "product_card",
            name = "Feature Card",
            description = "Compact UI card component for quick iteration",
            preset = DevicePreset.SQUARE
        ) {
            listOf(
                DesignNode(
                    id = "frame_card",
                    type = DesignNodeType.FRAME,
                    name = "Card Frame",
                    x = 0f, y = 0f, width = 340f, height = 380f,
                    fillHex = "#242424", strokeHex = "#3F3F3F", cornerRadius = 24f
                ),
                DesignNode(
                    id = "card_media",
                    type = DesignNodeType.RECTANGLE,
                    name = "Hero Media",
                    x = 16f, y = 16f, width = 308f, height = 176f,
                    fillHex = "#2E2E2E", strokeHex = "#3F3F3F", cornerRadius = 16f,
                    text = "Image Preview", textColorHex = "#A8A29E", fontSize = 13f,
                    parentId = "frame_card"
                ),
                DesignNode(
                    id = "card_title",
                    type = DesignNodeType.TEXT,
                    name = "Title",
                    x = 20f, y = 212f, width = 300f, height = 32f,
                    fillHex = "#00000000", strokeWidth = 0f,
                    text = "Design System Pro", textColorHex = "#F5F2EC", fontSize = 20f, fontBold = true,
                    parentId = "frame_card"
                ),
                DesignNode(
                    id = "card_desc",
                    type = DesignNodeType.TEXT,
                    name = "Description",
                    x = 20f, y = 246f, width = 300f, height = 44f,
                    fillHex = "#00000000", strokeWidth = 0f,
                    text = "Reusable tokens, spacing, and components ready for Compose.",
                    textColorHex = "#A8A29E", fontSize = 13f,
                    parentId = "frame_card"
                ),
                DesignNode(
                    id = "card_btn",
                    type = DesignNodeType.BUTTON,
                    name = "Primary Action",
                    x = 20f, y = 308f, width = 300f, height = 48f,
                    fillHex = "#E88B4D", strokeWidth = 0f, cornerRadius = 14f,
                    text = "Use Component", textColorHex = "#1A1A1A", fontSize = 15f, fontBold = true,
                    parentId = "frame_card"
                )
            )
        }
    )
}
