package ai.antigem.ui.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.SmartButton
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.ViewQuilt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Input
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val CanvasBg = Color(0xFF141414)
private val PanelBg = Color(0xFF202020)
private val PanelBorder = Color(0xFF333333)
private val AccentTerracotta = Color(0xFFE88B4D)
private val TextPrimary = Color(0xFFF5F2EC)
private val TextMuted = Color(0xFFA8A29E)

/**
 * Full-screen interactive UI/UX Design Canvas page for AntiGem.
 * Supports infinite dot-grid pan/zoom, smart alignment guides, templates,
 * layers & property inspector, undo/redo, live Compose/HTML/Token export,
 * and one-tap handoff to Chat or IDE.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesignCanvasScreen(
    modifier: Modifier = Modifier,
    viewModel: DesignCanvasViewModel = remember { DesignCanvasViewModel() },
    onAskAi: ((String) -> Unit)? = null,
    onOpenInIde: ((filename: String, content: String) -> Unit)? = null
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    var showLayers by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CanvasBg)
    ) {
        // 1. Infinite interactive dot-grid canvas
        CanvasViewport(
            state = state,
            viewModel = viewModel,
            modifier = Modifier.fillMaxSize()
        )

        // 2. Top chrome bar
        TopToolbar(
            state = state,
            onUndo = viewModel::undo,
            onRedo = viewModel::redo,
            onResetZoom = viewModel::resetViewport,
            onToggleGrid = viewModel::toggleGrid,
            onOpenExport = { showExport = true },
            onAskAi = {
                val prompt = DesignCodeExporter.buildAiRefinementPrompt(state.nodes)
                if (onAskAi != null) {
                    onAskAi(prompt)
                } else {
                    copyToClipboard(context, "AntiGem Design Prompt", prompt)
                }
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )

        // 3. Selected node quick-action pill
        state.selectedNode?.let { selected ->
            SelectionBar(
                node = selected,
                onInspect = { showInspector = true },
                onDuplicate = viewModel::duplicateSelected,
                onDelete = viewModel::deleteSelected,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 86.dp)
            )
        }

        // 4. Floating bottom tool dock
        BottomToolDock(
            activeTool = state.activeTool,
            onSelectTool = { tool ->
                if (tool == DesignTool.SELECT || tool == DesignTool.PAN) {
                    viewModel.selectTool(tool)
                } else {
                    viewModel.addNodeFromTool(tool, canvasX = 48f, canvasY = 140f)
                }
            },
            onOpenTemplates = { showTemplates = true },
            onOpenLayers = { showLayers = true },
            onOpenInspector = { showInspector = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 16.dp)
        )

        // 5. Layers bottom sheet
        if (showLayers) {
            ModalBottomSheet(
                onDismissRequest = { showLayers = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                LayersSheetContent(
                    nodes = state.nodes,
                    selectedId = state.selectedNodeId,
                    onSelect = { viewModel.selectNode(it) },
                    onToggleVisible = viewModel::toggleVisibility,
                    onToggleLock = viewModel::toggleLock,
                    onMoveUp = viewModel::moveLayerUp,
                    onMoveDown = viewModel::moveLayerDown,
                    onClearAll = {
                        viewModel.clearCanvas()
                        showLayers = false
                    }
                )
            }
        }

        // 6. Property Inspector bottom sheet
        if (showInspector) {
            ModalBottomSheet(
                onDismissRequest = { showInspector = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                InspectorSheetContent(
                    node = state.selectedNode,
                    snapToGrid = state.snapToGrid,
                    onToggleSnap = viewModel::toggleSnapToGrid,
                    onUpdate = viewModel::updateSelected
                )
            }
        }

        // 7. Starter Templates picker
        if (showTemplates) {
            ModalBottomSheet(
                onDismissRequest = { showTemplates = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                TemplatesSheetContent(
                    onPick = { template ->
                        viewModel.applyTemplate(template)
                        showTemplates = false
                    }
                )
            }
        }

        // 8. Live Code Export sheet (Compose / HTML+Tailwind / JSON Tokens)
        if (showExport) {
            ModalBottomSheet(
                onDismissRequest = { showExport = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                ExportSheetContent(
                    state = state,
                    onSelectFormat = viewModel::setExportFormat,
                    onCopy = { code -> copyToClipboard(context, "Exported Design Code", code) },
                    onOpenInIde = onOpenInIde
                )
            }
        }
    }
}

@Composable
private fun CanvasViewport(
    state: DesignCanvasState,
    viewModel: DesignCanvasViewModel,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .pointerInput(state.activeTool) {
                detectTapGestures { viewModel.selectNode(null) }
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    viewModel.panBy(pan.x, pan.y)
                    if (zoom != 1f) viewModel.updateZoom(state.zoom * zoom)
                }
            }
    ) {
        // Dot grid & alignment guides
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (state.showGrid) {
                val spacing = (24f * state.zoom).coerceAtLeast(10f)
                val startX = ((state.panX % spacing) + spacing) % spacing
                val startY = ((state.panY % spacing) + spacing) % spacing
                var x = startX
                while (x < size.width) {
                    var y = startY
                    while (y < size.height) {
                        drawCircle(
                            color = Color(0xFF2B2B2B),
                            radius = 1.6f,
                            center = Offset(x, y)
                        )
                        y += spacing
                    }
                    x += spacing
                }
            }

            // Smart snap guides in terracotta
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            state.guides.forEach { guide ->
                if (guide.isVertical) {
                    val sx = guide.position * state.zoom + state.panX
                    drawLine(
                        color = AccentTerracotta,
                        start = Offset(sx, 0f),
                        end = Offset(sx, size.height),
                        strokeWidth = 2f,
                        pathEffect = dash
                    )
                } else {
                    val sy = guide.position * state.zoom + state.panY
                    drawLine(
                        color = AccentTerracotta,
                        start = Offset(0f, sy),
                        end = Offset(size.width, sy),
                        strokeWidth = 2f,
                        pathEffect = dash
                    )
                }
            }
        }

        // Render design nodes scaled & panned
        state.nodes.filter { it.visible }.forEach { node ->
            val isSelected = node.id == state.selectedNodeId
            val fill = parseHexColor(node.fillHex, Color.Transparent)
            val stroke = parseHexColor(node.strokeHex, Color.Transparent)
            val textColor = parseHexColor(node.textColorHex, TextPrimary)
            val shape = RoundedCornerShape((node.cornerRadius * state.zoom).dp)

            Box(
                contentAlignment = if (node.type == DesignNodeType.TEXT) Alignment.CenterStart else Alignment.Center,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (node.x * state.zoom + state.panX).roundToInt(),
                            y = (node.y * state.zoom + state.panY).roundToInt()
                        )
                    }
                    .size(
                        width = (node.width * state.zoom).dp,
                        height = (node.height * state.zoom).dp
                    )
                    .alpha(node.opacity)
                    .clip(shape)
                    .background(fill)
                    .then(
                        if (node.strokeWidth > 0f && node.strokeHex != "#00000000") {
                            Modifier.border((node.strokeWidth * state.zoom).coerceAtLeast(1f).dp, stroke, shape)
                        } else Modifier
                    )
                    .then(
                        if (isSelected) {
                            Modifier.border(2.dp, AccentTerracotta, shape)
                        } else Modifier
                    )
                    .pointerInput(node.id, node.locked, state.zoom) {
                        detectTapGestures { viewModel.selectNode(node.id) }
                    }
                    .pointerInput(node.id, node.locked, state.zoom) {
                        if (!node.locked) {
                            detectDragGestures(
                                onDragStart = { viewModel.selectNode(node.id) },
                                onDragEnd = { viewModel.clearGuides() },
                                onDragCancel = { viewModel.clearGuides() },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val dx = dragAmount.x / state.zoom
                                    val dy = dragAmount.y / state.zoom
                                    viewModel.moveSelectedBy(dx, dy)
                                }
                            )
                        }
                    }
                    .padding(horizontal = (8 * state.zoom).dp)
            ) {
                if (node.text.isNotBlank()) {
                    Text(
                        text = node.text,
                        color = textColor,
                        fontSize = (node.fontSize * state.zoom).coerceAtLeast(8f).sp,
                        fontWeight = if (node.fontBold) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = if (node.type == DesignNodeType.TEXT) TextAlign.Start else TextAlign.Center,
                        lineHeight = (node.fontSize * 1.3f * state.zoom).coerceAtLeast(10f).sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun TopToolbar(
    state: DesignCanvasState,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onResetZoom: () -> Unit,
    onToggleGrid: () -> Unit,
    onOpenExport: () -> Unit,
    onAskAi: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = PanelBg.copy(alpha = 0.94f),
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .border(1.dp, PanelBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Design",
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier.padding(start = 8.dp, end = 6.dp)
            )
            Text(
                text = "${(state.zoom * 100).roundToInt()}%",
                color = TextMuted,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onResetZoom)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onUndo, enabled = state.canUndo) {
                Icon(Icons.Outlined.Undo, contentDescription = "Undo", tint = if (state.canUndo) TextPrimary else TextMuted.copy(0.4f))
            }
            IconButton(onClick = onRedo, enabled = state.canRedo) {
                Icon(Icons.Outlined.Redo, contentDescription = "Redo", tint = if (state.canRedo) TextPrimary else TextMuted.copy(0.4f))
            }
            IconButton(onClick = onToggleGrid) {
                Icon(
                    Icons.Outlined.GridOn,
                    contentDescription = "Toggle grid",
                    tint = if (state.showGrid) AccentTerracotta else TextMuted
                )
            }
            IconButton(onClick = onOpenExport) {
                Icon(Icons.Outlined.Code, contentDescription = "Export code", tint = TextPrimary)
            }
            IconButton(onClick = onAskAi) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = "Refine with AI", tint = AccentTerracotta)
            }
        }
    }
}

@Composable
private fun SelectionBar(
    node: DesignNode,
    onInspect: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = PanelBg.copy(alpha = 0.96f),
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .border(1.dp, AccentTerracotta.copy(alpha = 0.6f), RoundedCornerShape(24.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = node.name,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 6.dp)
            )
            TextButton(onClick = onInspect, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp), tint = AccentTerracotta)
                Spacer(Modifier.width(4.dp))
                Text("Edit", color = AccentTerracotta, fontSize = 12.sp)
            }
            IconButton(onClick = onDuplicate, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Duplicate", tint = TextPrimary, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun BottomToolDock(
    activeTool: DesignTool,
    onSelectTool: (DesignTool) -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenLayers: () -> Unit,
    onOpenInspector: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = PanelBg.copy(alpha = 0.96f),
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 8.dp
    ) {
        Row(
            modifier = Modifier
                .border(1.dp, PanelBorder, RoundedCornerShape(24.dp))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DockItem("Select", Icons.Outlined.NearMe, activeTool == DesignTool.SELECT) { onSelectTool(DesignTool.SELECT) }
            DockItem("Pan", Icons.Outlined.PanTool, activeTool == DesignTool.PAN) { onSelectTool(DesignTool.PAN) }
            DockItem("Frame", Icons.Outlined.PhoneAndroid, false) { onSelectTool(DesignTool.FRAME) }
            DockItem("Text", Icons.Outlined.TextFields, false) { onSelectTool(DesignTool.TEXT) }
            DockItem("Button", Icons.Outlined.SmartButton, false) { onSelectTool(DesignTool.BUTTON) }
            DockItem("Card", Icons.Outlined.CropSquare, false) { onSelectTool(DesignTool.CARD) }
            DockItem("Input", Icons.Outlined.Input, false) { onSelectTool(DesignTool.INPUT) }
            DockItem("Templates", Icons.Outlined.ViewQuilt, false, onClick = onOpenTemplates)
            DockItem("Layers", Icons.Outlined.Layers, false, onClick = onOpenLayers)
            DockItem("Style", Icons.Outlined.Tune, false, onClick = onOpenInspector)
        }
    }
}

@Composable
private fun DockItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) AccentTerracotta.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) AccentTerracotta else TextMuted,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = if (selected) AccentTerracotta else TextMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun LayersSheetContent(
    nodes: List<DesignNode>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onToggleVisible: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onClearAll: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Layers (${nodes.size})", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClearAll) {
                Text("Clear Canvas", color = Color(0xFFEF4444))
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
            items(nodes.reversed(), key = { it.id }) { node ->
                val isSelected = node.id == selectedId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) AccentTerracotta.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { onSelect(node.id) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(node.name, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${node.type.label} · ${node.width.roundToInt()}×${node.height.roundToInt()}", color = TextMuted, fontSize = 11.sp)
                    }
                    IconButton(onClick = { onMoveUp(node.id) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up", tint = TextMuted, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { onMoveDown(node.id) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down", tint = TextMuted, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { onToggleLock(node.id) }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            if (node.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                            contentDescription = "Lock",
                            tint = if (node.locked) AccentTerracotta else TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(onClick = { onToggleVisible(node.id) }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            if (node.visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                            contentDescription = "Visibility",
                            tint = if (node.visible) TextPrimary else TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorSheetContent(
    node: DesignNode?,
    snapToGrid: Boolean,
    onToggleSnap: () -> Unit,
    onUpdate: ((DesignNode) -> DesignNode) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(node?.name ?: "Canvas Settings", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text("Snap to 8dp grid", color = TextMuted, fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
            Switch(checked = snapToGrid, onCheckedChange = { onToggleSnap() })
        }

        if (node == null) {
            Text("Select any element on the canvas to edit its text, colors, size, and corner radius.", color = TextMuted)
            return@Column
        }

        OutlinedTextField(
            value = node.text,
            onValueChange = { txt -> onUpdate { it.copy(text = txt) } },
            label = { Text("Text content") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = false,
            maxLines = 3
        )

        Text("Width: ${node.width.roundToInt()}dp · Height: ${node.height.roundToInt()}dp", color = TextMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Slider(
                value = node.width,
                onValueChange = { w -> onUpdate { it.copy(width = w) } },
                valueRange = 40f..480f,
                modifier = Modifier.weight(1f)
            )
            Slider(
                value = node.height,
                onValueChange = { h -> onUpdate { it.copy(height = h) } },
                valueRange = 24f..860f,
                modifier = Modifier.weight(1f)
            )
        }

        Text("Corner Radius: ${node.cornerRadius.roundToInt()}dp", color = TextMuted, fontSize = 12.sp)
        Slider(
            value = node.cornerRadius,
            onValueChange = { r -> onUpdate { it.copy(cornerRadius = r) } },
            valueRange = 0f..48f
        )

        Text("Opacity: ${(node.opacity * 100).roundToInt()}%", color = TextMuted, fontSize = 12.sp)
        Slider(
            value = node.opacity,
            onValueChange = { o -> onUpdate { it.copy(opacity = o) } },
            valueRange = 0.1f..1f
        )

        Text("Fill Color", color = TextMuted, fontSize = 12.sp)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DesignPalettePresets.swatches.forEach { hex ->
                val c = parseHexColor(hex, Color.Transparent)
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(c)
                        .border(
                            width = if (node.fillHex.equals(hex, ignoreCase = true)) 2.5.dp else 1.dp,
                            color = if (node.fillHex.equals(hex, ignoreCase = true)) AccentTerracotta else PanelBorder,
                            shape = CircleShape
                        )
                        .clickable { onUpdate { it.copy(fillHex = hex) } }
                )
            }
        }
    }
}

@Composable
private fun TemplatesSheetContent(onPick: (DesignTemplate) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Starter UI/UX Templates", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        DesignTemplates.all.forEach { template ->
            Surface(
                color = Color(0xFF282828),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(template) }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(template.name, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(template.description, color = TextMuted, fontSize = 13.sp)
                    Text(template.preset.label, color = AccentTerracotta, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun ExportSheetContent(
    state: DesignCanvasState,
    onSelectFormat: (ExportFormat) -> Unit,
    onCopy: (String) -> Unit,
    onOpenInIde: ((String, String) -> Unit)?
) {
    val code = remember(state.nodes, state.exportFormat) {
        DesignCodeExporter.export(state.nodes, state.exportFormat)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Export Design to Code", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExportFormat.entries.forEach { fmt ->
                FilterChip(
                    selected = state.exportFormat == fmt,
                    onClick = { onSelectFormat(fmt) },
                    label = { Text(fmt.label, fontSize = 12.sp) }
                )
            }
        }
        HorizontalDivider(color = PanelBorder)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp, max = 300.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF141414))
                .border(1.dp, PanelBorder, RoundedCornerShape(12.dp))
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            Text(
                text = code,
                color = Color(0xFFE5E7EB),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { onCopy(code) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy Code")
            }
            if (onOpenInIde != null) {
                OutlinedButton(
                    onClick = { onOpenInIde("DesignScreen.${state.exportFormat.extension}", code) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open in IDE")
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
}
