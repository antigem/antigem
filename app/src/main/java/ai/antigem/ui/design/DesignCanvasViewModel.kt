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
 * snap-to-grid, smart alignment guides, layer ordering, and template loading.
 */
class DesignCanvasViewModel {
    private val undoStack = ArrayDeque<List<DesignNode>>()
    private val redoStack = ArrayDeque<List<DesignNode>>()
    private val maxHistory = 50

    private val initialNodes = DesignTemplates.all.first().buildNodes()
    private val _state = MutableStateFlow(
        DesignCanvasState(
            nodes = initialNodes,
            selectedNodeId = initialNodes.firstOrNull()?.id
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
        _state.update { it.copy(zoom = 0.8f, panX = 60f, panY = 40f, guides = emptyList()) }
    }

    fun addNodeFromTool(tool: DesignTool, canvasX: Float = 40f, canvasY: Float = 120f) {
        val current = _state.value
        val snappedX = snap(canvasX, current)
        val snappedY = snap(canvasY, current)
        val id = "node_${UUID.randomUUID().toString().take(6)}"
        val node = when (tool) {
            DesignTool.FRAME -> DesignNode(
                id = id, type = DesignNodeType.FRAME, name = "Frame",
                x = snappedX, y = snappedY, width = 390f, height = 844f,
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

    fun moveSelectedBy(dx: Float, dy: Float, recordHistory: Boolean = false) {
        val current = _state.value
        val id = current.selectedNodeId ?: return
        val target = current.nodes.firstOrNull { it.id == id } ?: return
        if (target.locked) return
        if (recordHistory) pushHistory(current.nodes)

        var nextX = target.x + dx
        var nextY = target.y + dy
        val guides = mutableListOf<AlignmentGuide>()

        // Smart alignment guides against sibling nodes (6px snap threshold)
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
                guides = guides,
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
                selectedNodeId = built.firstOrNull()?.id,
                zoom = 0.8f,
                panX = 60f,
                panY = 40f,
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
