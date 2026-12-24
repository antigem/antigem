package ai.antigem.ui.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Comment
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.Input
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.SmartButton
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.ViewQuilt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
private val SuccessGreen = Color(0xFF10B981)
private val DangerRed = Color(0xFFEF4444)
private val TextPrimary = Color(0xFFF5F2EC)
private val TextMuted = Color(0xFFA8A29E)

/**
 * Interactive UI/UX Design Canvas for AntiGem:
 * - Infinite dot-grid pan/zoom + direct corner drag resizing + smart snap guides
 * - Live Agent Call bar (hooks into AgyVoiceCall via callbacks)
 * - Pinned comments & review threads right on the canvas
 * - Targeted "Change This" AI surgical edits + quick one-tap style presets
 * - Layers, full Style Inspector, Alignment toolbar, Device Presets, Templates, Preview mode
 * - Live export to Jetpack Compose, HTML + Tailwind CSS, and JSON Design Tokens
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesignCanvasScreen(
    modifier: Modifier = Modifier,
    viewModel: DesignCanvasViewModel = remember { DesignCanvasViewModel() },
    onAskAi: ((String) -> Unit)? = null,
    onOpenInIde: ((filename: String, content: String) -> Unit)? = null,
    onStartLiveCall: (() -> Unit)? = null,
    onEndLiveCall: (() -> Unit)? = null
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    var showLayers by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showCommentsSheet by remember { mutableStateOf(false) }
    var showTargetedEdit by remember { mutableStateOf(false) }
    var pendingCommentPin by remember { mutableStateOf<Offset?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CanvasBg)
    ) {
        // 1. Infinite interactive dot-grid canvas with nodes, resize handles, and pinned comments
        CanvasViewport(
            state = state,
            viewModel = viewModel,
            onDropCommentPin = { canvasPos ->
                pendingCommentPin = canvasPos
            },
            onTapCommentPin = { commentId ->
                viewModel.focusComment(commentId)
                showCommentsSheet = true
            },
            modifier = Modifier.fillMaxSize()
        )

        // 2. Preview Mode exit pill
        if (state.previewMode) {
            Surface(
                color = PanelBg.copy(alpha = 0.92f),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
                    .clickable { viewModel.togglePreviewMode() }
            ) {
                Row(
                    modifier = Modifier
                        .border(1.dp, AccentTerracotta, RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, tint = AccentTerracotta, modifier = Modifier.size(16.dp))
                    Text("Exit Preview", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            return@Box
        }

        // 3. Top toolbar + optional Live Agent Call bar
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TopToolbar(
                state = state,
                onUndo = viewModel::undo,
                onRedo = viewModel::redo,
                onResetZoom = viewModel::resetViewport,
                onToggleGrid = viewModel::toggleGrid,
                onTogglePreview = viewModel::togglePreviewMode,
                onOpenComments = { showCommentsSheet = true },
                onToggleLiveCall = { viewModel.startOrStopLocalCall(onStartLiveCall, onEndLiveCall) },
                onOpenExport = { showExport = true },
                onAskAi = {
                    val prompt = DesignCodeExporter.buildAiRefinementPrompt(state.nodes, state.comments)
                    if (onAskAi != null) onAskAi(prompt)
                    else copyToClipboard(context, "AntiGem Design Prompt", prompt)
                }
            )

            AnimatedVisibility(visible = state.liveCall.active) {
                LiveCallBar(
                    liveCall = state.liveCall,
                    selectedNodeName = state.selectedNode?.name,
                    onToggleMute = viewModel::toggleLiveCallMute,
                    onSendContext = {
                        val node = state.selectedNode
                        val msg = if (node != null) {
                            DesignCodeExporter.buildTargetedEditPrompt(node, "Discuss live improvements for this element")
                        } else {
                            DesignCodeExporter.buildAiRefinementPrompt(state.nodes, state.comments)
                        }
                        if (onAskAi != null) onAskAi(msg)
                        else copyToClipboard(context, "Live Call Design Context", msg)
                        viewModel.pushLiveCallCaption("Shared ${node?.name ?: "full canvas"} with live agent.")
                    },
                    onEnd = { viewModel.startOrStopLocalCall(onStartLiveCall, onEndLiveCall) }
                )
            }
        }

        // 4. Active tool hint when dropping comments
        if (state.activeTool == DesignTool.COMMENT) {
            Surface(
                color = AccentTerracotta,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (state.liveCall.active) 138.dp else 72.dp)
            ) {
                Text(
                    text = "Tap anywhere on the canvas to pin a comment",
                    color = Color(0xFF1A1A1A),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // 5. Selected node quick-action pill (includes Change This + Comment + Edit + Duplicate + Delete)
        state.selectedNode?.let { selected ->
            SelectionBar(
                node = selected,
                onChangeThis = { showTargetedEdit = true },
                onComment = {
                    pendingCommentPin = Offset(selected.x + selected.width - 10f, selected.y + 6f)
                },
                onInspect = { showInspector = true },
                onDuplicate = viewModel::duplicateSelected,
                onDelete = viewModel::deleteSelected,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 86.dp, start = 10.dp, end = 10.dp)
            )
        }

        // 6. Floating bottom tool dock
        BottomToolDock(
            activeTool = state.activeTool,
            unresolvedComments = state.unresolvedCommentsCount,
            onSelectTool = { tool ->
                when (tool) {
                    DesignTool.SELECT, DesignTool.PAN, DesignTool.COMMENT -> viewModel.selectTool(tool)
                    else -> viewModel.addNodeFromTool(tool, canvasX = 48f, canvasY = 140f)
                }
            },
            onOpenTemplates = { showTemplates = true },
            onOpenLayers = { showLayers = true },
            onOpenInspector = { showInspector = true },
            onOpenComments = { showCommentsSheet = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 10.dp, vertical = 14.dp)
        )

        // 7. New comment composer modal (after tapping canvas or node)
        pendingCommentPin?.let { pin ->
            ModalBottomSheet(
                onDismissRequest = { pendingCommentPin = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                AddCommentSheetContent(
                    nodeName = state.selectedNode?.name,
                    onSave = { text ->
                        viewModel.addComment(pin.x, pin.y, text, state.selectedNodeId)
                        pendingCommentPin = null
                    },
                    onCancel = { pendingCommentPin = null }
                )
            }
        }

        // 8. Comments & Review Thread sheet
        if (showCommentsSheet) {
            ModalBottomSheet(
                onDismissRequest = { showCommentsSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                CommentsSheetContent(
                    state = state,
                    onToggleVisible = viewModel::toggleCommentsVisible,
                    onFocus = viewModel::focusComment,
                    onResolve = viewModel::toggleCommentResolved,
                    onDelete = viewModel::deleteComment,
                    onReply = viewModel::addCommentReply,
                    onSendToAi = { comment ->
                        val node = state.nodes.firstOrNull { it.id == comment.nodeId }
                        val prompt = DesignCodeExporter.buildCommentPrompt(comment, node)
                        if (onAskAi != null) onAskAi(prompt)
                        else copyToClipboard(context, "Comment AI Prompt", prompt)
                        showCommentsSheet = false
                    }
                )
            }
        }

        // 9. Targeted "Change This Element" sheet (local presets + surgical AI prompt)
        if (showTargetedEdit) {
            ModalBottomSheet(
                onDismissRequest = { showTargetedEdit = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                TargetedEditSheetContent(
                    node = state.selectedNode,
                    onApplyPreset = { preset ->
                        viewModel.applyQuickStyle(preset)
                    },
                    onSendAiEdit = { instruction ->
                        val node = state.selectedNode ?: return@TargetedEditSheetContent
                        val prompt = DesignCodeExporter.buildTargetedEditPrompt(node, instruction)
                        if (onAskAi != null) onAskAi(prompt)
                        else copyToClipboard(context, "Targeted Edit Prompt", prompt)
                        showTargetedEdit = false
                    }
                )
            }
        }

        // 10. Layers sheet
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

        // 11. Full Property Inspector sheet (align, typography, colors, stroke, radii, device frame)
        if (showInspector) {
            ModalBottomSheet(
                onDismissRequest = { showInspector = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PanelBg,
                contentColor = TextPrimary
            ) {
                InspectorSheetContent(
                    state = state,
                    onToggleSnap = viewModel::toggleSnapToGrid,
                    onAlign = viewModel::alignSelected,
                    onDevicePreset = viewModel::applyDevicePreset,
                    onUpdate = viewModel::updateSelected
                )
            }
        }

        // 12. Starter Templates sheet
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

        // 13. Live Code Export sheet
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
    onDropCommentPin: (Offset) -> Unit,
    onTapCommentPin: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .pointerInput(state.activeTool, state.zoom, state.panX, state.panY, state.previewMode) {
                detectTapGestures { tapOffset ->
                    if (state.previewMode) return@detectTapGestures
                    if (state.activeTool == DesignTool.COMMENT) {
                        val cx = (tapOffset.x - state.panX) / state.zoom
                        val cy = (tapOffset.y - state.panY) / state.zoom
                        onDropCommentPin(Offset(cx, cy))
                    } else {
                        viewModel.selectNode(null)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    viewModel.panBy(pan.x, pan.y)
                    if (zoom != 1f) viewModel.updateZoom(state.zoom * zoom)
                }
            }
    ) {
        // Dot grid & smart snap alignment guides
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (state.showGrid && !state.previewMode) {
                val spacing = (24f * state.zoom).coerceAtLeast(10f)
                val startX = ((state.panX % spacing) + spacing) % spacing
                val startY = ((state.panY % spacing) + spacing) % spacing
                var x = startX
                while (x < size.width) {
                    var y = startY
                    while (y < size.height) {
                        drawCircle(color = Color(0xFF2B2B2B), radius = 1.6f, center = Offset(x, y))
                        y += spacing
                    }
                    x += spacing
                }
            }

            if (!state.previewMode) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                state.guides.forEach { guide ->
                    if (guide.isVertical) {
                        val sx = guide.position * state.zoom + state.panX
                        drawLine(AccentTerracotta, Offset(sx, 0f), Offset(sx, size.height), 2f, pathEffect = dash)
                    } else {
                        val sy = guide.position * state.zoom + state.panY
                        drawLine(AccentTerracotta, Offset(0f, sy), Offset(size.width, sy), 2f, pathEffect = dash)
                    }
                }
            }
        }

        // Design nodes + corner resize handle
        state.nodes.filter { it.visible }.forEach { node ->
            val isSelected = !state.previewMode && node.id == state.selectedNodeId
            val fill = parseHexColor(node.fillHex, Color.Transparent)
            val stroke = parseHexColor(node.strokeHex, Color.Transparent)
            val textColor = parseHexColor(node.textColorHex, TextPrimary)
            val shape = RoundedCornerShape((node.cornerRadius * state.zoom).dp)
            val leftPx = (node.x * state.zoom + state.panX).roundToInt()
            val topPx = (node.y * state.zoom + state.panY).roundToInt()

            Box(
                contentAlignment = if (node.type == DesignNodeType.TEXT) Alignment.CenterStart else Alignment.Center,
                modifier = Modifier
                    .offset { IntOffset(leftPx, topPx) }
                    .size(
                        width = (node.width * state.zoom).dp,
                        height = (node.height * state.zoom).coerceAtLeast(2f).dp
                    )
                    .alpha(node.opacity)
                    .clip(shape)
                    .background(fill)
                    .then(
                        if (node.strokeWidth > 0f && node.strokeHex != "#00000000") {
                            Modifier.border((node.strokeWidth * state.zoom).coerceAtLeast(1f).dp, stroke, shape)
                        } else Modifier
                    )
                    .then(if (isSelected) Modifier.border(2.dp, AccentTerracotta, shape) else Modifier)
                    .pointerInput(node.id, node.locked, state.previewMode, state.activeTool) {
                        if (state.previewMode) return@pointerInput
                        detectTapGestures { tapLocal ->
                            if (state.activeTool == DesignTool.COMMENT) {
                                onDropCommentPin(Offset(node.x + tapLocal.x / state.zoom, node.y + tapLocal.y / state.zoom))
                            } else {
                                viewModel.selectNode(node.id)
                            }
                        }
                    }
                    .pointerInput(node.id, node.locked, state.zoom, state.previewMode) {
                        if (!node.locked && !state.previewMode) {
                            detectDragGestures(
                                onDragStart = { viewModel.selectNode(node.id) },
                                onDragEnd = { viewModel.clearGuides() },
                                onDragCancel = { viewModel.clearGuides() },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    viewModel.moveSelectedBy(dragAmount.x / state.zoom, dragAmount.y / state.zoom)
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

            // Bottom-right corner drag resize handle on selected unlocked node
            if (isSelected && !node.locked) {
                val handleOffsetX = ((node.x + node.width) * state.zoom + state.panX).roundToInt() - 14
                val handleOffsetY = ((node.y + node.height) * state.zoom + state.panY).roundToInt() - 14
                Box(
                    modifier = Modifier
                        .offset { IntOffset(handleOffsetX, handleOffsetY) }
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(AccentTerracotta)
                        .border(2.dp, Color(0xFF1A1A1A), CircleShape)
                        .pointerInput(node.id, state.zoom) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                viewModel.resizeSelectedBy(drag.x / state.zoom, drag.y / state.zoom)
                            }
                        }
                )
            }
        }

        // Pinned comment bubbles directly on canvas
        if (state.showComments && !state.previewMode) {
            state.comments.forEachIndexed { idx, comment ->
                val pinX = (comment.x * state.zoom + state.panX).roundToInt() - 14
                val pinY = (comment.y * state.zoom + state.panY).roundToInt() - 14
                val bg = if (comment.resolved) Color(0xFF3F3F3F) else AccentTerracotta
                val fg = if (comment.resolved) TextMuted else Color(0xFF1A1A1A)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset { IntOffset(pinX, pinY) }
                        .size(28.dp)
                        .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 4.dp))
                        .background(bg)
                        .border(1.5.dp, Color(0xFF1A1A1A), RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomEnd = 14.dp, bottomStart = 4.dp))
                        .clickable { onTapCommentPin(comment.id) }
                ) {
                    Text("${idx + 1}", color = fg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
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
    onTogglePreview: () -> Unit,
    onOpenComments: () -> Unit,
    onToggleLiveCall: () -> Unit,
    onOpenExport: () -> Unit,
    onAskAi: () -> Unit
) {
    Surface(
        color = PanelBg.copy(alpha = 0.94f),
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, PanelBorder, RoundedCornerShape(18.dp))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Design",
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                modifier = Modifier.padding(start = 8.dp, end = 4.dp)
            )
            Text(
                text = "${(state.zoom * 100).roundToInt()}%",
                color = TextMuted,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onResetZoom)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
            IconButton(onClick = onUndo, enabled = state.canUndo, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.Undo, contentDescription = "Undo", tint = if (state.canUndo) TextPrimary else TextMuted.copy(0.4f), modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onRedo, enabled = state.canRedo, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.Redo, contentDescription = "Redo", tint = if (state.canRedo) TextPrimary else TextMuted.copy(0.4f), modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onToggleGrid, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.GridOn, contentDescription = "Grid", tint = if (state.showGrid) AccentTerracotta else TextMuted, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onTogglePreview, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = "Preview", tint = TextPrimary, modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onOpenComments, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Outlined.Comment,
                    contentDescription = "Comments",
                    tint = if (state.unresolvedCommentsCount > 0) AccentTerracotta else TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onToggleLiveCall, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (state.liveCall.active) Icons.Outlined.CallEnd else Icons.Outlined.Call,
                    contentDescription = "Live Agent Call",
                    tint = if (state.liveCall.active) SuccessGreen else AccentTerracotta,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onOpenExport, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.Code, contentDescription = "Export", tint = TextPrimary, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onAskAi, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = "Refine with AI", tint = AccentTerracotta, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun LiveCallBar(
    liveCall: LiveCallUiState,
    selectedNodeName: String?,
    onToggleMute: () -> Unit,
    onSendContext: () -> Unit,
    onEnd: () -> Unit
) {
    Surface(
        color = Color(0xFF1E2923),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SuccessGreen.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (liveCall.muted) TextMuted else SuccessGreen)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = liveCall.phase.statusLabel,
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (liveCall.lastCaption.isNotBlank()) {
                    Text(
                        text = liveCall.lastCaption,
                        color = TextMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(
                onClick = onSendContext,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(selectedNodeName?.take(8) ?: "Canvas", color = AccentTerracotta, fontSize = 11.sp)
            }
            IconButton(onClick = onToggleMute, modifier = Modifier.size(30.dp)) {
                Icon(
                    if (liveCall.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                    contentDescription = "Mute",
                    tint = if (liveCall.muted) DangerRed else TextPrimary,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(onClick = onEnd, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.CallEnd, contentDescription = "End call", tint = DangerRed, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun SelectionBar(
    node: DesignNode,
    onChangeThis: () -> Unit,
    onComment: () -> Unit,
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
                .border(1.dp, AccentTerracotta.copy(alpha = 0.65f), RoundedCornerShape(24.dp))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = node.name,
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 4.dp)
            )
            TextButton(onClick = onChangeThis, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp), tint = AccentTerracotta)
                Spacer(Modifier.width(4.dp))
                Text("Change This", color = AccentTerracotta, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            IconButton(onClick = onComment, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.AddComment, contentDescription = "Comment", tint = TextPrimary, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onInspect, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.Tune, contentDescription = "Style", tint = TextPrimary, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onDuplicate, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Duplicate", tint = TextPrimary, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = DangerRed, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun BottomToolDock(
    activeTool: DesignTool,
    unresolvedComments: Int,
    onSelectTool: (DesignTool) -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenLayers: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenComments: () -> Unit,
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
            DockItem("Comment", Icons.Outlined.AddComment, activeTool == DesignTool.COMMENT) { onSelectTool(DesignTool.COMMENT) }
            DockItem("Frame", Icons.Outlined.PhoneAndroid, false) { onSelectTool(DesignTool.FRAME) }
            DockItem("Text", Icons.Outlined.TextFields, false) { onSelectTool(DesignTool.TEXT) }
            DockItem("Button", Icons.Outlined.SmartButton, false) { onSelectTool(DesignTool.BUTTON) }
            DockItem("Card", Icons.Outlined.CropSquare, false) { onSelectTool(DesignTool.CARD) }
            DockItem("Input", Icons.Outlined.Input, false) { onSelectTool(DesignTool.INPUT) }
            DockItem("Navbar", Icons.Outlined.WebAsset, false) { onSelectTool(DesignTool.NAVBAR) }
            DockItem("Badge", Icons.Outlined.Label, false) { onSelectTool(DesignTool.BADGE) }
            DockItem("Line", Icons.Outlined.HorizontalRule, false) { onSelectTool(DesignTool.DIVIDER) }
            DockItem("Templates", Icons.Outlined.ViewQuilt, false, onClick = onOpenTemplates)
            DockItem("Layers", Icons.Outlined.Layers, false, onClick = onOpenLayers)
            DockItem(if (unresolvedComments > 0) "Notes($unresolvedComments)" else "Notes", Icons.Outlined.Comment, false, onClick = onOpenComments)
            DockItem("Style", Icons.Outlined.Tune, false, onClick = onOpenInspector)
        }
    }
}

@Composable
private fun DockItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) AccentTerracotta.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = if (selected) AccentTerracotta else TextMuted, modifier = Modifier.size(19.dp))
        Text(label, color = if (selected) AccentTerracotta else TextMuted, fontSize = 10.sp)
    }
}

@Composable
private fun AddCommentSheetContent(
    nodeName: String?,
    onSave: (String) -> Unit,
    onCancel: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = if (nodeName != null) "Comment on $nodeName" else "Pin Comment on Canvas",
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp
        )
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("What should change here?") },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 4
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
            Button(
                onClick = { onSave(draft) },
                enabled = draft.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentTerracotta, contentColor = Color(0xFF1A1A1A)),
                modifier = Modifier.weight(1f)
            ) {
                Text("Pin Comment")
            }
        }
    }
}

@Composable
private fun CommentsSheetContent(
    state: DesignCanvasState,
    onToggleVisible: () -> Unit,
    onFocus: (String) -> Unit,
    onResolve: (String) -> Unit,
    onDelete: (String) -> Unit,
    onReply: (String, String) -> Unit,
    onSendToAi: (DesignComment) -> Unit
) {
    var replyDraft by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Review Comments (${state.unresolvedCommentsCount} open)", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Spacer(Modifier.weight(1f))
            Text("Pins", color = TextMuted, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            Switch(checked = state.showComments, onCheckedChange = { onToggleVisible() })
        }
        if (state.comments.isEmpty()) {
            Text("Select the Comment tool and tap anywhere on the canvas to pin feedback.", color = TextMuted, fontSize = 13.sp)
            return@Column
        }
        LazyColumn(modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.comments, key = { it.id }) { comment ->
                val targetName = state.nodes.firstOrNull { it.id == comment.nodeId }?.name ?: "Canvas"
                Surface(
                    color = if (comment.id == state.activeCommentId) Color(0xFF2D2520) else Color(0xFF282828),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onFocus(comment.id) }
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = targetName,
                                color = if (comment.resolved) TextMuted else AccentTerracotta,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { onResolve(comment.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = "Resolve",
                                    tint = if (comment.resolved) SuccessGreen else TextMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(onClick = { onSendToAi(comment) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = "Apply with AI", tint = AccentTerracotta, modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { onDelete(comment.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = DangerRed, modifier = Modifier.size(16.dp))
                            }
                        }
                        Text(comment.text, color = if (comment.resolved) TextMuted else TextPrimary, fontSize = 13.sp)
                        comment.replies.forEach { reply ->
                            Text("↳ ${reply.author}: ${reply.text}", color = TextMuted, fontSize = 12.sp)
                        }
                        if (comment.id == state.activeCommentId) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = replyDraft,
                                    onValueChange = { replyDraft = it },
                                    placeholder = { Text("Reply…", fontSize = 12.sp) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true
                                )
                                IconButton(
                                    onClick = {
                                        onReply(comment.id, replyDraft)
                                        replyDraft = ""
                                    }
                                ) {
                                    Icon(Icons.Outlined.Send, contentDescription = "Send reply", tint = AccentTerracotta)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetedEditSheetContent(
    node: DesignNode?,
    onApplyPreset: (QuickEditPreset) -> Unit,
    onSendAiEdit: (String) -> Unit
) {
    var instruction by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Change Particular Element: ${node?.name ?: "None"}",
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp
        )
        if (node == null) {
            Text("Tap any element on the canvas first to apply targeted edits.", color = TextMuted)
            return@Column
        }
        Text("Instant local transforms:", color = TextMuted, fontSize = 12.sp)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuickEditPreset.entries.forEach { preset ->
                FilterChip(
                    selected = false,
                    onClick = { onApplyPreset(preset) },
                    label = { Text(preset.label, fontSize = 12.sp) }
                )
            }
        }
        HorizontalDivider(color = PanelBorder)
        Text("Or ask AI to modify only this element:", color = TextMuted, fontSize = 12.sp)
        OutlinedTextField(
            value = instruction,
            onValueChange = { instruction = it },
            placeholder = { Text("e.g. Make this a glassmorphic card with a subtitle and icon") },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 3
        )
        Button(
            onClick = { onSendAiEdit(instruction) },
            enabled = instruction.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = AccentTerracotta, contentColor = Color(0xFF1A1A1A)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Send Surgical Edit to AI")
        }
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
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Layers (${nodes.size})", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClearAll) { Text("Clear Canvas", color = DangerRed) }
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
                    IconButton(onClick = { onMoveUp(node.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up", tint = TextMuted, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { onMoveDown(node.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down", tint = TextMuted, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { onToggleLock(node.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(
                            if (node.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                            contentDescription = "Lock",
                            tint = if (node.locked) AccentTerracotta else TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(onClick = { onToggleVisible(node.id) }, modifier = Modifier.size(30.dp)) {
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
    state: DesignCanvasState,
    onToggleSnap: () -> Unit,
    onAlign: (AlignAction) -> Unit,
    onDevicePreset: (DevicePreset) -> Unit,
    onUpdate: ((DesignNode) -> DesignNode) -> Unit
) {
    val node = state.selectedNode
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(node?.name ?: "Canvas Settings", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text("8dp Snap", color = TextMuted, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            Switch(checked = state.snapToGrid, onCheckedChange = { onToggleSnap() })
        }

        Text("Device Frame", color = TextMuted, fontSize = 12.sp)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DevicePreset.entries.forEach { preset ->
                FilterChip(
                    selected = state.activePreset == preset,
                    onClick = { onDevicePreset(preset) },
                    label = { Text(preset.label, fontSize = 11.sp) }
                )
            }
        }

        if (node == null) {
            Text("Select any element to edit alignment, text, typography, colors, border, and dimensions.", color = TextMuted)
            return@Column
        }

        Text("Align inside Frame", color = TextMuted, fontSize = 12.sp)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AlignAction.entries.forEach { action ->
                FilterChip(
                    selected = false,
                    onClick = { onAlign(action) },
                    label = { Text(action.label, fontSize = 11.sp) }
                )
            }
        }

        OutlinedTextField(
            value = node.text,
            onValueChange = { txt -> onUpdate { it.copy(text = txt) } },
            label = { Text("Text content") },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 3
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Font ${node.fontSize.roundToInt()}sp", color = TextMuted, fontSize = 12.sp)
            Slider(
                value = node.fontSize,
                onValueChange = { f -> onUpdate { it.copy(fontSize = f) } },
                valueRange = 10f..40f,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = node.fontBold,
                onClick = { onUpdate { it.copy(fontBold = !it.fontBold) } },
                label = { Text("Bold", fontSize = 11.sp) }
            )
        }

        Text("Width ${node.width.roundToInt()}dp · Height ${node.height.roundToInt()}dp · X ${node.x.roundToInt()} · Y ${node.y.roundToInt()}", color = TextMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Slider(value = node.width, onValueChange = { w -> onUpdate { it.copy(width = w) } }, valueRange = 28f..1280f, modifier = Modifier.weight(1f))
            Slider(value = node.height, onValueChange = { h -> onUpdate { it.copy(height = h) } }, valueRange = 2f..1024f, modifier = Modifier.weight(1f))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Radius ${node.cornerRadius.roundToInt()}dp", color = TextMuted, fontSize = 12.sp)
                Slider(value = node.cornerRadius, onValueChange = { r -> onUpdate { it.copy(cornerRadius = r) } }, valueRange = 0f..48f)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Opacity ${(node.opacity * 100).roundToInt()}%", color = TextMuted, fontSize = 12.sp)
                Slider(value = node.opacity, onValueChange = { o -> onUpdate { it.copy(opacity = o) } }, valueRange = 0.1f..1f)
            }
        }

        ColorSwatchRow("Fill Color", node.fillHex) { hex -> onUpdate { it.copy(fillHex = hex) } }
        ColorSwatchRow("Border Color", node.strokeHex) { hex -> onUpdate { it.copy(strokeHex = hex, strokeWidth = if (hex == "#00000000") 0f else it.strokeWidth.coerceAtLeast(1f)) } }
        ColorSwatchRow("Text Color", node.textColorHex) { hex -> onUpdate { it.copy(textColorHex = hex) } }
    }
}

@Composable
private fun ColorSwatchRow(title: String, selectedHex: String, onPick: (String) -> Unit) {
    Text(title, color = TextMuted, fontSize = 12.sp)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DesignPalettePresets.swatches.forEach { hex ->
            val c = parseHexColor(hex, Color.Transparent)
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(c)
                    .border(
                        width = if (selectedHex.equals(hex, ignoreCase = true)) 2.5.dp else 1.dp,
                        color = if (selectedHex.equals(hex, ignoreCase = true)) AccentTerracotta else PanelBorder,
                        shape = CircleShape
                    )
                    .clickable { onPick(hex) }
            )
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
            OutlinedButton(onClick = { onCopy(code) }, modifier = Modifier.weight(1f)) {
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
