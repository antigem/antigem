package ai.antigem.ui.design

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * State holder for the interactive Design Canvas with undo/redo history,
 * snap-to-grid, smart alignment guides, direct corner resizing, pinned comments,
 * targeted element quick edits, live voice call state, and preview mode.
 */
class DesignCanvasViewModel {
    private val undoStack = ArrayDeque<List<DesignNode>>()
    private val redoStack = ArrayDeque<List<DesignNode>>()
    private val maxHistory = 50

    private val initialNodes = DesignTemplates.all.first().buildNodes()
    private val _state = MutableStateFlow(
        DesignCanvasState(
            nodes = initialNodes,
            selectedNodeId = initialNodes.firstOrNull()?.id,
            comments = listOf(
                DesignComment(
                    id = "c_welcome",
                    nodeId = "login_cta",
                    x = 340f,
                    y = 468f,
                    author = "Design Review",
                    text = "Try pill shape (26dp radius) or bump contrast slightly on this CTA."
                )
            )
        )
    )
    val state: StateFlow<DesignCanvasState> = _state.asStateFlow()

    private fun pushHistory(snapshot: List<DesignNode>) {
        if (undoStack.size >= maxHistory) undoStack.removeFirst()
        undoStack.addLast(snapshot)
        redoStack.clear()
    }

    fun selectTool(tool: DesignTool) {
        _state.update { it.copy(activeTool = tool) }
    }

    fun selectNode(id: String?) {
        _state.update { it.copy(selectedNodeId = id, guides = emptyList()) }
    }

    fun toggleGrid() {
        _state.update { it.copy(showGrid = !it.showGrid) }
    }

    fun toggleSnapToGrid() {
        _state.update { it.copy(snapToGrid = !it.snapToGrid) }
    }

    fun toggleCommentsVisible() {
        _state.update { it.copy(showComments = !it.showComments) }
    }

    fun togglePreviewMode() {
        _state.update { it.copy(previewMode = !it.previewMode, guides = emptyList()) }
    }

    fun setExportFormat(format: ExportFormat) {
        _state.update { it.copy(exportFormat = format) }
    }

    fun updateZoom(newZoom: Float) {
        _state.update { it.copy(zoom = newZoom.coerceIn(0.35f, 3.0f)) }
    }

    fun panBy(dx: Float, dy: Float) {
        _state.update { it.copy(panX = it.panX + dx, panY = it.panY + dy) }
    }

    fun resetViewport() {
        _state.update { it.copy(zoom = 0.8f, panX = 52f, panY = 84f, guides = emptyList()) }
    }

    // ---- Live Agent Call Controls ----

    fun syncExternalCallState(active: Boolean, phaseLabel: String = "", speaking: Boolean = false) {
        _state.update { s ->
            val phase = when {
                !active -> LiveCallPhase.IDLE
                speaking -> LiveCallPhase.SPEAKING
                else -> LiveCallPhase.LISTENING
            }
            s.copy(
                liveCall = s.liveCall.copy(
                    active = active,
                    phase = phase,
                    lastCaption = phaseLabel.ifBlank { s.liveCall.lastCaption }
                )
            )
        }
    }

    fun startOrStopLocalCall(onStartExternal: (() -> Unit)?, onEndExternal: (() -> Unit)?) {
        val current = _state.value.liveCall
        if (current.active) {
            onEndExternal?.invoke()
            _state.update { it.copy(liveCall = LiveCallUiState()) }
        } else {
            onStartExternal?.invoke()
            _state.update {
                it.copy(
                    liveCall = LiveCallUiState(
                        active = true,
                        phase = LiveCallPhase.LISTENING,
                        lastCaption = "Live with design agent — tap a layer and speak your edit."
                    )
                )
            }
        }
    }

    fun toggleLiveCallMute() {
        _state.update { s ->
            s.copy(liveCall = s.liveCall.copy(muted = !s.liveCall.muted))
        }
    }

    fun pushLiveCallCaption(text: String) {
        _state.update { s ->
            s.copy(liveCall = s.liveCall.copy(lastCaption = text))
        }
    }

    // ---- Comments ----

    fun addComment(canvasX: Float, canvasY: Float, text: String, nodeId: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val comment = DesignComment(
            id = "c_${UUID.randomUUID().toString().take(6)}",
            nodeId = nodeId,
            x = canvasX,
            y = canvasY,
            text = clean
        )
        _state.update {
            it.copy(
                comments = it.comments + comment,
                activeCommentId = comment.id,
                showComments = true,
                activeTool = DesignTool.SELECT
            )
        }
    }

    fun addCommentReply(commentId: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val reply = DesignCommentReply(
            id = "r_${UUID.randomUUID().toString().take(5)}",
            text = clean
        )
        _state.update { s ->
            s.copy(
                comments = s.comments.map { c ->
                    if (c.id == commentId) c.copy(replies = c.replies + reply) else c
                }
            )
        }
    }

    fun toggleCommentResolved(commentId: String) {
        _state.update { s ->
            s.copy(
                comments = s.comments.map { c ->
                    if (c.id == commentId) c.copy(resolved = !c.resolved) else c
                }
            )
        }
    }

    fun deleteComment(commentId: String) {
        _state.update { s ->
            s.copy(
                comments = s.comments.filterNot { it.id == commentId },
                activeCommentId = if (s.activeCommentId == commentId) null else s.activeCommentId
            )
        }
    }

    fun focusComment(commentId: String) {
        val c = _state.value.comments.firstOrNull { it.id == commentId } ?: return
        _state.update {
            it.copy(
                activeCommentId = commentId,
                selectedNodeId = c.nodeId ?: it.selectedNodeId
            )
        }
    }

    // ---- Node CRUD & Transforms ----

    fun addNodeFromTool(tool: DesignTool, canvasX: Float = 40f, canvasY: Float = 120f) {
        val current = _state.value
        val snappedX = snap(canvasX, current)
        val snappedY = snap(canvasY, current)
        val id = "node_${UUID.randomUUID().toString().take(6)}"
        val node = when (tool) {
            DesignTool.FRAME -> DesignNode(
                id = id, type = DesignNodeType.FRAME, name = "Frame",
                x = snappedX, y = snappedY, width = current.activePreset.width, height = current.activePreset.height,
                fillHex = "#1A1A1A", strokeHex = "#3F3F3F", cornerRadius = 28f
            )
            DesignTool.TEXT -> DesignNode(
                id = id, type = DesignNodeType.TEXT, name = "Text Label",
                x = snappedX, y = snappedY, width = 200f, height = 36f,
                fillHex = "#00000000", strokeWidth = 0f,
                text = "New heading", textColorHex = "#F5F2EC", fontSize = 20f, fontBold = true
            )
            DesignTool.BUTTON -> DesignNode(
                id = id, type = DesignNodeType.BUTTON, name = "Button",
                x = snappedX, y = snappedY, width = 180f, height = 48f,
                fillHex = "#E88B4D", strokeWidth = 0f, cornerRadius = 14f,
                text = "Continue", textColorHex = "#1A1A1A", fontSize = 15f, fontBold = true
            )
            DesignTool.CARD -> DesignNode(
                id = id, type = DesignNodeType.CARD, name = "Card",
                x = snappedX, y = snappedY, width = 220f, height = 140f,
                fillHex = "#242424", strokeHex = "#3F3F3F", cornerRadius = 18f,
                text = "Card content", textColorHex = "#F5F2EC", fontSize = 14f
            )
            DesignTool.INPUT -> DesignNode(
                id = id, type = DesignNodeType.INPUT, name = "Input Field",
                x = snappedX, y = snappedY, width = 240f, height = 48f,
                fillHex = "#242424", strokeHex = "#3F3F3F", cornerRadius = 12f,
                text = "Placeholder text...", textColorHex = "#A8A29E", fontSize = 14f
            )
            DesignTool.NAVBAR -> DesignNode(
                id = id, type = DesignNodeType.NAVBAR, name = "Top Bar",
                x = snappedX, y = snappedY, width = 342f, height = 48f,
                fillHex = "#242424", strokeHex = "#333333", cornerRadius = 14f,
                text = "Screen Title", textColorHex = "#F5F2EC", fontSize = 16f, fontBold = true
            )
            DesignTool.BADGE -> DesignNode(
                id = id, type = DesignNodeType.BADGE, name = "Status Badge",
                x = snappedX, y = snappedY, width = 96f, height = 28f,
                fillHex = "#3A271B", strokeHex = "#E88B4D", cornerRadius = 14f,
                text = "NEW", textColorHex = "#E88B4D", fontSize = 11f, fontBold = true
            )
            DesignTool.DIVIDER -> DesignNode(
                id = id, type = DesignNodeType.DIVIDER, name = "Divider",
                x = snappedX, y = snappedY, width = 260f, height = 2f,
                fillHex = "#3F3F3F", strokeWidth = 0f, cornerRadius = 1f
            )
            else -> DesignNode(
                id = id, type = DesignNodeType.RECTANGLE, name = "Rectangle",
                x = snappedX, y = snappedY, width = 140f, height = 100f,
                fillHex = "#2E2E2E", strokeHex = "#4B5563", cornerRadius = 12f
            )
        }
        pushHistory(current.nodes)
        _state.update {
            it.copy(
                nodes = it.nodes + node,
                selectedNodeId = node.id,
                activeTool = DesignTool.SELECT,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun moveSelectedBy(dx: Float, dy: Float) {
        val current = _state.value
        val id = current.selectedNodeId ?: return
        val target = current.nodes.firstOrNull { it.id == id } ?: return
        if (target.locked) return

        var nextX = target.x + dx
        var nextY = target.y + dy
        val guides = mutableListOf<AlignmentGuide>()

        val threshold = 6f
        val cx = nextX + target.width / 2f
        val cy = nextY + target.height / 2f
        current.nodes.filter { it.id != id && it.visible }.forEach { other ->
            val ocx = other.x + other.width / 2f
            val ocy = other.y + other.height / 2f
            if (abs(cx - ocx) < threshold) {
                nextX = ocx - target.width / 2f
                guides.add(AlignmentGuide(isVertical = true, position = ocx))
            } else if (abs(nextX - other.x) < threshold) {
                nextX = other.x
                guides.add(AlignmentGuide(isVertical = true, position = other.x))
            }
            if (abs(cy - ocy) < threshold) {
                nextY = ocy - target.height / 2f
                guides.add(AlignmentGuide(isVertical = false, position = ocy))
            } else if (abs(nextY - other.y) < threshold) {
                nextY = other.y
                guides.add(AlignmentGuide(isVertical = false, position = other.y))
            }
        }

        if (guides.isEmpty() && current.snapToGrid) {
            nextX = snap(nextX, current)
            nextY = snap(nextY, current)
        }

        _state.update {
            it.copy(
                nodes = it.nodes.map { n -> if (n.id == id) n.copy(x = nextX, y = nextY) else n },
                guides = guides
            )
        }
    }

    fun resizeSelectedBy(dw: Float, dh: Float) {
        val current = _state.value
        val id = current.selectedNodeId ?: return
        val target = current.nodes.firstOrNull { it.id == id } ?: return
        if (target.locked) return
        val nextW = (target.width + dw).coerceIn(28f, 1400f)
        val nextH = (target.height + dh).coerceIn(2f, 1400f)
        _state.update {
            it.copy(
                nodes = it.nodes.map { n -> if (n.id == id) n.copy(width = nextW, height = nextH) else n }
            )
        }
    }

    fun alignSelected(action: AlignAction) {
        val current = _state.value
        val target = current.selectedNode ?: return
        if (target.locked) return
        val ref = current.nodes.firstOrNull { it.id == target.parentId }
            ?: current.nodes.firstOrNull { it.type == DesignNodeType.FRAME && it.id != target.id }
            ?: DesignNode(
                id = "_viewport",
                type = DesignNodeType.FRAME,
                name = "Frame",
                x = 0f,
                y = 0f,
                width = current.activePreset.width,
                height = current.activePreset.height
            )
        pushHistory(current.nodes)
        val (nx, ny) = when (action) {
            AlignAction.LEFT -> (ref.x + 24f) to target.y
            AlignAction.CENTER_H -> (ref.x + (ref.width - target.width) / 2f) to target.y
            AlignAction.RIGHT -> (ref.x + ref.width - target.width - 24f) to target.y
            AlignAction.TOP -> target.x to (ref.y + 24f)
            AlignAction.CENTER_V -> target.x to (ref.y + (ref.height - target.height) / 2f)
            AlignAction.BOTTOM -> target.x to (ref.y + ref.height - target.height - 24f)
            AlignAction.CENTER_FRAME -> (ref.x + (ref.width - target.width) / 2f) to (ref.y + (ref.height - target.height) / 2f)
        }
        _state.update {
            it.copy(
                nodes = it.nodes.map { n -> if (n.id == target.id) n.copy(x = nx, y = ny) else n },
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun applyQuickStyle(preset: QuickEditPreset) {
        updateSelected { n ->
            when (preset) {
                QuickEditPreset.PILL -> n.copy(cornerRadius = (n.height / 2f).coerceAtMost(48f))
                QuickEditPreset.ACCENT -> n.copy(fillHex = "#E88B4D", strokeWidth = 0f, textColorHex = "#1A1A1A", fontBold = true)
                QuickEditPreset.OUTLINE -> n.copy(fillHex = "#00000000", strokeHex = "#E88B4D", strokeWidth = 1.5f, textColorHex = "#E88B4D")
                QuickEditPreset.ELEVATED -> n.copy(fillHex = "#282828", strokeHex = "#3F3F3F", strokeWidth = 1f, cornerRadius = 20f)
                QuickEditPreset.BOLD_TITLE -> n.copy(fontSize = 24f, fontBold = true, textColorHex = "#F5F2EC")
                QuickEditPreset.COMPACT -> n.copy(height = (n.height * 0.8f).coerceAtLeast(32f), fontSize = (n.fontSize - 1f).coerceAtLeast(11f))
            }
        }
    }

    fun applyDevicePreset(preset: DevicePreset) {
        val current = _state.value
        val frame = current.nodes.firstOrNull { it.type == DesignNodeType.FRAME }
        pushHistory(current.nodes)
        _state.update { s ->
            val updatedNodes = if (frame != null) {
                s.nodes.map { if (it.id == frame.id) it.copy(width = preset.width, height = preset.height) else it }
            } else s.nodes
            s.copy(
                activePreset = preset,
                nodes = updatedNodes,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun clearGuides() {
        _state.update { it.copy(guides = emptyList()) }
    }

    fun updateSelected(transform: (DesignNode) -> DesignNode) {
        val current = _state.value
        val id = current.selectedNodeId ?: return
        pushHistory(current.nodes)
        _state.update {
            it.copy(
                nodes = it.nodes.map { n -> if (n.id == id) transform(n) else n },
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun duplicateSelected() {
        val current = _state.value
        val target = current.selectedNode ?: return
        pushHistory(current.nodes)
        val copy = target.copy(
            id = "node_${UUID.randomUUID().toString().take(6)}",
            name = "${target.name} Copy",
            x = target.x + 24f,
            y = target.y + 24f
        )
        _state.update {
            it.copy(
                nodes = it.nodes + copy,
                selectedNodeId = copy.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun deleteSelected() {
        val current = _state.value
        val id = current.selectedNodeId ?: return
        pushHistory(current.nodes)
        _state.update {
            val remaining = it.nodes.filterNot { n -> n.id == id }
            it.copy(
                nodes = remaining,
                selectedNodeId = remaining.lastOrNull()?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun toggleVisibility(id: String) {
        _state.update {
            it.copy(nodes = it.nodes.map { n -> if (n.id == id) n.copy(visible = !n.visible) else n })
        }
    }

    fun toggleLock(id: String) {
        _state.update {
            it.copy(nodes = it.nodes.map { n -> if (n.id == id) n.copy(locked = !n.locked) else n })
        }
    }

    fun moveLayerUp(id: String) {
        val list = _state.value.nodes.toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx in 0 until list.lastIndex) {
            pushHistory(_state.value.nodes)
            val tmp = list[idx]
            list[idx] = list[idx + 1]
            list[idx + 1] = tmp
            _state.update { it.copy(nodes = list, canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
        }
    }

    fun moveLayerDown(id: String) {
        val list = _state.value.nodes.toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx > 0) {
            pushHistory(_state.value.nodes)
            val tmp = list[idx]
            list[idx] = list[idx - 1]
            list[idx - 1] = tmp
            _state.update { it.copy(nodes = list, canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
        }
    }

    fun applyTemplate(template: DesignTemplate) {
        val current = _state.value
        pushHistory(current.nodes)
        val built = template.buildNodes()
        _state.update {
            it.copy(
                nodes = built,
                activePreset = template.preset,
                selectedNodeId = built.firstOrNull()?.id,
                zoom = 0.8f,
                panX = 52f,
                panY = 84f,
                guides = emptyList(),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun clearCanvas() {
        val current = _state.value
        if (current.nodes.isEmpty()) return
        pushHistory(current.nodes)
        _state.update {
            it.copy(
                nodes = emptyList(),
                selectedNodeId = null,
                guides = emptyList(),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _state.value.nodes
        val previous = undoStack.removeLast()
        redoStack.addLast(current)
        _state.update {
            it.copy(
                nodes = previous,
                selectedNodeId = previous.firstOrNull { n -> n.id == it.selectedNodeId }?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _state.value.nodes
        val next = redoStack.removeLast()
        undoStack.addLast(current)
        _state.update {
            it.copy(
                nodes = next,
                selectedNodeId = next.firstOrNull { n -> n.id == it.selectedNodeId }?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    private fun snap(value: Float, state: DesignCanvasState): Float {
        if (!state.snapToGrid) return value
        val g = state.gridSize.coerceAtLeast(1f)
        return (value / g).roundToInt() * g
    }
}
