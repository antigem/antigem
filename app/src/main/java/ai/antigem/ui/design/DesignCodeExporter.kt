package ai.antigem.ui.design

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Converts canvas nodes, pinned comments, and targeted edit requests into
 * clean Jetpack Compose code, HTML + Tailwind CSS, JSON Design Tokens,
 * or structured AI refinement prompts.
 */
object DesignCodeExporter {

    fun export(nodes: List<DesignNode>, format: ExportFormat): String = when (format) {
        ExportFormat.COMPOSE -> exportCompose(nodes)
        ExportFormat.HTML_TAILWIND -> exportHtmlTailwind(nodes)
        ExportFormat.JSON_TOKENS -> exportJsonTokens(nodes)
    }

    fun exportCompose(nodes: List<DesignNode>): String {
        val visible = nodes.filter { it.visible }
        val sb = StringBuilder()
        sb.appendLine("@Composable")
        sb.appendLine("fun GeneratedDesignScreen() {")
        sb.appendLine("    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF141414))) {")
        visible.forEach { n ->
            val bg = hexToComposeColor(n.fillHex)
            val stroke = hexToComposeColor(n.strokeHex)
            val textColor = hexToComposeColor(n.textColorHex)
            val shape = "RoundedCornerShape(${n.cornerRadius.roundToInt()}.dp)"
            val baseMod = StringBuilder()
                .append("Modifier")
                .append(".offset(x = ${n.x.roundToInt()}.dp, y = ${n.y.roundToInt()}.dp)")
                .append(".size(width = ${n.width.roundToInt()}.dp, height = ${n.height.roundToInt()}.dp)")
            if (n.opacity < 0.99f) {
                baseMod.append(".alpha(${String.format("%.2f", n.opacity)}f)")
            }
            if (n.fillHex != "#00000000") {
                baseMod.append(".background(Color($bg), $shape)")
            }
            if (n.strokeWidth > 0f && n.strokeHex != "#00000000") {
                baseMod.append(".border(${n.strokeWidth.roundToInt()}.dp, Color($stroke), $shape)")
            }

            sb.appendLine("        // ${n.name} (${n.type.label})")
            when (n.type) {
                DesignNodeType.TEXT -> {
                    val weight = if (n.fontBold) ", fontWeight = FontWeight.Bold" else ""
                    sb.appendLine(
                        "        Text(text = \"${escapeKt(n.text)}\", color = Color($textColor), " +
                            "fontSize = ${n.fontSize.roundToInt()}.sp$weight, modifier = $baseMod)"
                    )
                }
                DesignNodeType.DIVIDER -> {
                    sb.appendLine("        Box(modifier = $baseMod)")
                }
                else -> {
                    sb.appendLine("        Box(modifier = $baseMod, contentAlignment = Alignment.Center) {")
                    if (n.text.isNotBlank()) {
                        val weight = if (n.fontBold) ", fontWeight = FontWeight.SemiBold" else ""
                        sb.appendLine(
                            "            Text(text = \"${escapeKt(n.text)}\", color = Color($textColor), " +
                                "fontSize = ${n.fontSize.roundToInt()}.sp$weight)"
                        )
                    }
                    sb.appendLine("        }")
                }
            }
        }
        sb.appendLine("    }")
        sb.appendLine("}")
        return sb.toString()
    }

    fun exportHtmlTailwind(nodes: List<DesignNode>): String {
        val visible = nodes.filter { it.visible }
        val maxW = (visible.maxOfOrNull { it.x + it.width } ?: 390f).roundToInt().coerceAtLeast(320)
        val maxH = (visible.maxOfOrNull { it.y + it.height } ?: 844f).roundToInt().coerceAtLeast(480)
        val sb = StringBuilder()
        sb.appendLine("<!DOCTYPE html>")
        sb.appendLine("<html lang=\"en\">")
        sb.appendLine("<head>")
        sb.appendLine("  <meta charset=\"UTF-8\" />")
        sb.appendLine("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\" />")
        sb.appendLine("  <title>AntiGem Design Export</title>")
        sb.appendLine("  <script src=\"https://cdn.tailwindcss.com\"></script>")
        sb.appendLine("</head>")
        sb.appendLine("<body class=\"bg-[#141414] min-h-screen flex items-center justify-center p-6\">")
        sb.appendLine("  <div class=\"relative overflow-hidden\" style=\"width:${maxW}px;height:${maxH}px;\">")
        visible.forEach { n ->
            val style = buildString {
                append("left:${n.x.roundToInt()}px;top:${n.y.roundToInt()}px;")
                append("width:${n.width.roundToInt()}px;height:${n.height.roundToInt()}px;")
                append("border-radius:${n.cornerRadius.roundToInt()}px;")
                append("opacity:${String.format("%.2f", n.opacity)};")
                if (n.fillHex != "#00000000") append("background:${n.fillHex};")
                if (n.strokeWidth > 0f && n.strokeHex != "#00000000") {
                    append("border:${n.strokeWidth.roundToInt()}px solid ${n.strokeHex};")
                }
                append("color:${n.textColorHex};font-size:${n.fontSize.roundToInt()}px;")
                if (n.fontBold) append("font-weight:600;")
            }
            val align = if (n.type == DesignNodeType.TEXT) "items-center" else "items-center justify-center text-center"
            sb.appendLine(
                "    <div class=\"absolute flex $align px-3 whitespace-pre-line\" style=\"$style\">" +
                    "${escapeHtml(n.text)}</div>"
            )
        }
        sb.appendLine("  </div>")
        sb.appendLine("</body>")
        sb.appendLine("</html>")
        return sb.toString()
    }

    fun exportJsonTokens(nodes: List<DesignNode>): String {
        val root = JSONObject()
        val palette = JSONObject()
        nodes.flatMap { listOf(it.fillHex, it.strokeHex, it.textColorHex) }
            .filter { it.isNotBlank() && it != "#00000000" }
            .distinct()
            .forEachIndexed { idx, hex -> palette.put("color_${idx + 1}", hex) }

        val radii = JSONArray()
        nodes.map { it.cornerRadius.roundToInt() }.distinct().sorted().forEach { radii.put(it) }

        val elements = JSONArray()
        nodes.forEach { n -> elements.put(nodeToJson(n)) }

        root.put("palette", palette)
        root.put("radii", radii)
        root.put("nodes", elements)
        return root.toString(2)
    }

    fun buildAiRefinementPrompt(
        nodes: List<DesignNode>,
        comments: List<DesignComment> = emptyList(),
        userGoal: String = "Polish layout, hierarchy, spacing, and accessibility"
    ): String {
        val openComments = comments.filter { !it.resolved }
        return buildString {
            appendLine("Refine this UI/UX design from AntiGem Design Canvas.")
            appendLine("Goal: $userGoal")
            if (openComments.isNotEmpty()) {
                appendLine()
                appendLine("Open review comments to address:")
                openComments.forEachIndexed { idx, c ->
                    val target = nodes.firstOrNull { it.id == c.nodeId }?.name ?: "Canvas (${c.x.roundToInt()}, ${c.y.roundToInt()})"
                    appendLine("${idx + 1}. [$target]: ${c.text}")
                }
            }
            appendLine()
            appendLine("Provide improved layout suggestions and production Jetpack Compose code.")
            appendLine()
            appendLine("```json")
            appendLine(exportJsonTokens(nodes))
            appendLine("```")
        }
    }

    fun buildTargetedEditPrompt(node: DesignNode, instruction: String): String {
        return buildString {
            appendLine("Apply a surgical UI/UX change to ONLY this specific element on the AntiGem Design Canvas:")
            appendLine("Target element: ${node.name} (${node.type.label}, id=${node.id})")
            appendLine("Requested change: $instruction")
            appendLine()
            appendLine("Return the updated JSON properties for this element and matching Jetpack Compose modifier snippet.")
            appendLine()
            appendLine("```json")
            appendLine(nodeToJson(node).toString(2))
            appendLine("```")
        }
    }

    fun buildCommentPrompt(comment: DesignComment, targetNode: DesignNode?): String {
        val scope = targetNode?.let { "${it.name} (${it.type.label}, id=${it.id})" }
            ?: "Canvas position (${comment.x.roundToInt()}, ${comment.y.roundToInt()})"
        return buildString {
            appendLine("Address this pinned design review comment from AntiGem Design Canvas:")
            appendLine("Location: $scope")
            appendLine("Comment: ${comment.text}")
            if (targetNode != null) {
                appendLine()
                appendLine("Target element JSON:")
                appendLine("```json")
                appendLine(nodeToJson(targetNode).toString(2))
                appendLine("```")
            }
        }
    }

    private fun nodeToJson(n: DesignNode): JSONObject = JSONObject()
        .put("id", n.id)
        .put("name", n.name)
        .put("type", n.type.name)
        .put("x", n.x.roundToInt())
        .put("y", n.y.roundToInt())
        .put("width", n.width.roundToInt())
        .put("height", n.height.roundToInt())
        .put("fill", n.fillHex)
        .put("stroke", n.strokeHex)
        .put("strokeWidth", n.strokeWidth)
        .put("cornerRadius", n.cornerRadius.roundToInt())
        .put("opacity", n.opacity)
        .put("text", n.text)
        .put("textColor", n.textColorHex)
        .put("fontSize", n.fontSize.roundToInt())
        .put("fontBold", n.fontBold)
        .put("visible", n.visible)
        .put("locked", n.locked)

    private fun hexToComposeColor(hex: String): String {
        val clean = hex.trim().removePrefix("#").uppercase()
        return when (clean.length) {
            6 -> "0xFF$clean"
            8 -> "0x$clean"
            else -> "0xFF2A2A2A"
        }
    }

    private fun escapeKt(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

    private fun escapeHtml(raw: String): String =
        raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
