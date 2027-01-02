package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*

@Composable internal fun ProfileBasics(e: AcpEditor, item: AcpDraft, managedSetup: Boolean, allowLaunch: Boolean) {
    val d = e.document
    val source = d.obj("source")
    val ubuntu = d.field("program") == "\${env.PREFIX}/bin/proot-distro" &&
        d.list("args").firstOrNull() == JsonPrimitive("login")
    val prepared = !managedSetup && source.isNotEmpty() && d.field("runtime") == "existing" &&
        d.field("program").isNotEmpty() && (d.field("program").contains("/.antigem-acp-termux/") ||
            d.list("args").any { it.toString().contains("/.antigem-acp-termux/") } ||
            source.field("id") in setOf("opencode", "opencode-v2"))
    if (managedSetup) {
        Text(source.acpPackageLabel(),
            style = MaterialTheme.typography.titleMedium)
        Text(L.acp.installIntro, style = MaterialTheme.typography.bodyMedium)
    } else Text(when {
        ubuntu -> L.acp.ubuntuProject
        prepared -> L.acp.preparedProject
        else -> L.acp.programHint
    }, style = MaterialTheme.typography.bodyMedium)
    AcpGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ProfileField(L.acp.label, item.label, "acp-label", limit = 128) { e.edit(d.putText("label", it)) }
            if (!managedSetup && ((!ubuntu && !prepared) || e.advanced)) {
                ProfileField(L.acp.program, d.field("program"), "acp-program") { e.edit(d.putText("program",it)) }
            }
            ProfileField(L.acp.projectPath, item.project, "acp-project") { e.edit(d,it) }
            if (e.projects.isNotEmpty()) {
                var open by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }) { Text(L.acp.chooseFolder) }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        e.projects.forEach { path ->
                            DropdownMenuItem(text = { Text(path) }, onClick = { open = false; e.edit(d, path) })
                        }
                    }
                }
            }
            val create = e.createFolder
            if (allowLaunch && create != null && item.project.isBlank()) {
                val scope = rememberCoroutineScope()
                OutlinedButton(enabled = !e.busy, onClick = {
                    e.run(scope) {
                        val path = create()
                        e.draft = item.copy(project = path)
                        e.resetCheck()
                    }
                }) { Text(L.acp.newProjectFolder) }
            }
            Text(L.acp.folderHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (!e.advanced) return
    if (item.revision > 0) Text(L.acp.revision + " " + item.revision + " · " + item.id.takeLast(6))
    if ("source" in d) ProfileLabel(L.acp.sourceProfile, source.pretty())
    Text(L.acp.runtimeType, style = MaterialTheme.typography.labelLarge)
    ProfileRow {
        AcpDocuments.runtimeTypes.forEach { kind ->
            FilterChip((d.field("runtime").ifBlank { "existing" }) == kind, { e.edit(d.putText("runtime",kind)) },
                label = { Text(kind) })
        }
    }
    if (managedSetup) ProfileField(L.acp.program, d.field("program"), "acp-program") { e.edit(d.putText("program",it)) }
    ProfileField(L.acp.cwd, d.field("cwd"), "acp-cwd") { e.edit(d.putText("cwd",it)) }
    ProfileField(L.acp.accountLabel, d.field("account"), limit = 128) {
        e.edit(if (it.isEmpty()) d.putValue("account", null) else d.putText("account",it))
    }
    ProfileField(L.acp.configPath, d.field("configFile")) {
        e.edit(if (it.isEmpty()) d.putValue("configFile",null) else d.putText("configFile",it))
    }
    Text(L.acp.protocol, style = MaterialTheme.typography.labelLarge)
    val protocol = d.obj("protocol")
    val selected = if (protocol.field("preferred") != "2") 1 else if (protocol.list("allowed").size == 1) 2 else 3
    ProfileRow {
        listOf("ACP v1","ACP v2 Preview","v2 → v1").forEachIndexed { i, label ->
            FilterChip(selected == i + 1, {
                e.edit(d.putValue("protocol", buildJsonObject {
                    protocol.forEach { (k,v) -> put(k,v) }
                    put("preferred", if (i == 0) 1 else 2)
                    putJsonArray("allowed") { if (i > 0) add(2); if (i != 1) add(1) }
                }))
            }, label = { Text(label) })
        }
    }
    if(d.list("requiredExtensions").isNotEmpty() || protocol.list("requiredExtensions").isNotEmpty()){
        Text(L.acp.compatRequired,color=MaterialTheme.colorScheme.error)
        ProfileLabel(L.acp.compatRequiredList,(d.list("requiredExtensions")+protocol.list("requiredExtensions")).joinToString())
    }
    Text(L.acp.extraRoots, style = MaterialTheme.typography.titleSmall)
    StringList(d.list("roots"), L.acp.hostPath, L.acp.addKey) { e.edit(d.putValue("roots", it)) }
}

@Composable private fun StringList(
    array: JsonArray, name: String, add: String, args: Boolean = false, update: (JsonArray) -> Unit,
) {
    fun change(edit: MutableList<JsonElement>.() -> Unit) = update(JsonArray(array.toMutableList().apply(edit)))
    array.forEachIndexed { i, v ->
        ProfileField("$name [$i]", v.jsonPrimitive.content, lines = if (args) 3 else 1, limit = 65536) {
            change { set(i,JsonPrimitive(it)) }
        }
        ProfileRow {
            TextButton(enabled = i > 0, onClick = { change { add(i-1,removeAt(i)) } }) { Text(L.acp.moveUp) }
            TextButton(enabled = i < array.lastIndex, onClick = { change { add(i+1,removeAt(i)) } }) { Text(L.acp.moveDown) }
            TextButton(onClick = { change { add(i+1,v) } }) { Text(L.acp.duplicate) }
            TextButton(onClick = { change { removeAt(i) } }) { Text(L.acp.delete) }
        }
    }
    OutlinedButton(enabled = array.size < if (args) 256 else 32,
        onClick = { change { add(JsonPrimitive("")) } }) { Text(add) }
}

@Composable internal fun ArgumentEditor(e: AcpEditor) {
    val d = e.document
    Text(L.acp.argumentList, style = MaterialTheme.typography.titleMedium)
    Text(L.acp.templateHint)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(d["literal"] == JsonPrimitive(true), onCheckedChange = { e.edit(d.putValue("literal",JsonPrimitive(it))) })
        Spacer(Modifier.width(8.dp))
        Text(L.acp.literal)
    }
    Text(L.acp.varTokens, style = MaterialTheme.typography.labelLarge)
    ProfileRow {
        (AcpDocuments.tokens + d.obj("variables").keys.map { "var.$it" }).distinct().forEach { token ->
            AssistChip(onClick = { e.edit(d.putValue("args",JsonArray(d.list("args") + JsonPrimitive("\${$token}")))) },
                label = { Text(token) })
        }
    }
    StringList(d.list("args"), L.acp.arguments, L.acp.addArgument, true) { e.edit(d.putValue("args",it)) }
    JsonBlock(L.acp.argumentList, d.list("args")) { value ->
        val args = AcpDocuments.raw("{\"args\":$value}").getValue("args").jsonArray
        AcpDocuments.validateLayer(buildJsonObject { put("args",args) })
        e.edit(d.putValue("args",args))
    }
}

@Composable private fun JsonBlock(label: String, initial: JsonElement, apply: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var text by remember(initial) { mutableStateOf(initial.pretty()) }
    var error by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(label + " · JSON") }
    if (open) {
        ProfileField(label, text, lines = 10, limit = 65536) { text = it; error = false }
        if (error) Text(L.acp.badConfig, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = {
            try { apply(text); open = false } catch (_: Exception) { error = true }
        }) { Text(L.acp.apply) }
    }
}

private data class EnvRow(val key: String, val mode: String, val text: String = "")

private fun JsonObject.rows(): List<EnvRow> = buildList {
    for (mode in listOf("set","secretRefs","paths")) for ((k, v) in obj(mode)) {
        add(EnvRow(k,mode,if (mode == "paths") v.jsonArray.joinToString("\n") { it.jsonPrimitive.content } else v.jsonPrimitive.content))
    }
    for (mode in listOf("inherit","unset")) list(mode).forEach { add(EnvRow(it.jsonPrimitive.content,mode)) }
}

private fun JsonObject.updateEnvironment(old: String, value: EnvRow?): JsonObject {
    var env = this
    for (mode in listOf("set","secretRefs","paths")) {
        var items = obj(mode).putValue(old,null)
        if (value != null && mode == value.mode) {
            items = items.putValue(value.key, if (mode == "paths") JsonArray(value.text.lines().map(::JsonPrimitive)) else JsonPrimitive(value.text))
        }
        env = env.putValue(mode, items.takeIf { it.isNotEmpty() })
    }
    for (mode in listOf("inherit","unset")) {
        val names = list(mode).filter { it.jsonPrimitive.content != old }.toMutableList()
        if (value != null && value.mode == mode) names.add(JsonPrimitive(value.key))
        env = env.putValue(mode, JsonArray(names).takeIf { names.isNotEmpty() })
    }
    return env
}

@Composable internal fun EnvironmentEditor(e: AcpEditor) {
    val d = e.document
    val env = d.obj("environment")
    val vars = d.obj("variables")
    Text(L.acp.templateHint, style = MaterialTheme.typography.bodySmall)
    Text(L.acp.variables, style = MaterialTheme.typography.titleSmall)
    vars.forEach { (key, v) ->
        ProfileField(key,v.jsonPrimitive.content,lines = 4) { e.edit(d.putValue("variables",vars.putText(key,it))) }
        TextButton(onClick = { e.edit(d.putValue("variables",vars.putValue(key,null))) }) { Text(L.acp.delete) }
    }
    var variable by remember { mutableStateOf("") }
    ProfileField(L.acp.variableName, variable, limit = 128) { variable = it }
    TextButton(enabled = variable.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) && variable !in vars &&
        !AcpDocuments.sensitive(variable, ""), onClick = {
        e.edit(d.putValue("variables",vars.putText(variable,"")))
        variable = ""
    }) { Text(L.acp.addVariable) }
    HorizontalDivider()
    Text(L.acp.environment, style = MaterialTheme.typography.titleSmall)
    Text(L.acp.isolate, style = MaterialTheme.typography.bodySmall)
    Text(L.acp.secretsNotice, style = MaterialTheme.typography.bodySmall)
    val modes = linkedMapOf("set" to L.acp.setValue, "inherit" to L.acp.inherit, "secretRefs" to L.acp.secretRefs,
        "unset" to L.acp.unset, "paths" to L.acp.pathList)
    val rows = env.rows()
    var name by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("set") }
    var text by remember { mutableStateOf("") }
    var previous by remember { mutableStateOf("") }
    fun blank() { name = ""; mode = "set"; text = ""; previous = "" }
    rows.forEach { row ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.key,style = MaterialTheme.typography.labelLarge)
                Text(modes[row.mode].orEmpty() + if (row.mode == "set" && row.text.isEmpty()) " · " + L.acp.emptyField else "",
                    style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { name = row.key; mode = row.mode; text = row.text; previous = row.key }) { Text(L.acp.editMore) }
            TextButton(onClick = { e.edit(d.putValue("environment",env.updateEnvironment(row.key,null))); blank() }) { Text(L.acp.delete) }
        }
    }
    ProfileField(L.acp.variableName,name,limit = 128) {
        name = it
        if (AcpDocuments.sensitive(it,"") && mode !in listOf("secretRefs","unset")) { mode = "secretRefs"; text = "" }
    }
    ProfileRow {
        modes.forEach { (k,label) ->
            FilterChip(mode==k, { mode=k; text="" }, label = { Text(label) },
                enabled = k in listOf("secretRefs","unset") || !AcpDocuments.sensitive(name,""))
        }
    }
    if (mode !in listOf("inherit","unset")) ProfileField(
        when (mode) { "secretRefs" -> L.acp.secretAlias; "paths" -> L.acp.pathList; else -> L.acp.variableValue },
        text, lines = if (mode == "secretRefs") 1 else 5, limit = if (mode == "secretRefs") 128 else 65536,
    ) { text = it }
    val valid = name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) && rows.none { it.key == name && name != previous } &&
        (mode != "secretRefs" || text.matches(Regex("[A-Za-z0-9][A-Za-z0-9_./-]{0,127}"))) &&
        (mode != "set" || !AcpDocuments.sensitive(name, text))
    ProfileRow {
        OutlinedButton(enabled = valid, onClick = {
            e.edit(d.putValue("environment",env.updateEnvironment(previous,EnvRow(name,mode,text))))
            blank()
        }) { Text(if (previous.isBlank()) L.acp.addKey else L.acp.apply) }
        TextButton(onClick = ::blank) { Text(L.acp.clear) }
    }
    DotenvImport(env) { e.edit(d.putValue("environment",it)) }
}

@Composable private fun DotenvImport(env: JsonObject, update: (JsonObject) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember(env) { mutableStateOf<AcpEnvImport?>(null) }
    TextButton(onClick = { open = !open; preview = null; input = "" }) { Text(L.acp.pasteDotenv) }
    if (!open) return
    Text(L.acp.dotenvHelp, style = MaterialTheme.typography.bodySmall)
    ProfileField(L.acp.pasteDotenv,input,lines = 6,limit = 65536) { input=it; error=null; preview=null }
    error?.let { Text(it,color = MaterialTheme.colorScheme.error) }
    TextButton(onClick = {
        try {
            preview=AcpDocuments.dotenv(input,env.rows().map { it.key }.toSet())
            input=""
        } catch (e: AcpFieldError) { error=L.acp.lineNumber + " " + e.field }
        catch (_: Exception) { error=L.acp.badConfig }
    }) { Text(L.acp.importReview) }
    preview?.let { data ->
        ProfileLabel(L.acp.environment,data.data.keys.joinToString())
        if (data.conflicts.isNotEmpty()) ProfileLabel(L.acp.conflicts,data.conflicts.joinToString())
        if (data.secrets.isNotEmpty()) ProfileLabel(L.acp.secretsNotice,data.secrets.joinToString())
        Button(enabled = data.data.isNotEmpty(), onClick = {
            var result = env
            data.data.forEach { (k,v) -> result=result.updateEnvironment(k,EnvRow(k,"set",v)) }
            update(result)
            open=false; preview=null
        }) { Text(L.acp.apply) }
    }
}

@Composable internal fun SessionEditor(e: AcpEditor) {
    val d = e.document
    Text(L.acp.modelSettings, style = MaterialTheme.typography.titleMedium)
    Text(L.acp.activeFor,style = MaterialTheme.typography.bodySmall)
    ContextEditor(e)
    ProfileField(L.acp.modelLabel+" ID",d.field("model")) { e.edit(d.putValue("model",JsonPrimitive(it).takeIf { _ -> it.isNotEmpty() })) }
    val opts = d.list("options")
    opts.forEachIndexed { index, obj ->
        val item = obj.jsonObject
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.field("configId") + " · " + (item["choice"] ?: item["value"]) +
                if (item["required"] == JsonPrimitive(true)) " · " + L.acp.required else "", Modifier.weight(1f))
            TextButton(onClick = { e.edit(d.putValue("options",JsonArray(opts.filterIndexed { i, _ -> i != index }))) }) {
                Text(L.acp.delete)
            }
        }
    }
    var key by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var bool by remember { mutableStateOf<Boolean?>(null) }
    var required by remember { mutableStateOf(false) }
    ProfileField(L.acp.configId,key,limit = 256) { key=it }
    ProfileRow {
        FilterChip(bool==null, { bool=null }, label = { Text("ID") })
        FilterChip(bool==true, { bool=true }, label = { Text("true") })
        FilterChip(bool==false, { bool=false }, label = { Text("false") })
        FilterChip(required, { required=!required }, label = { Text(L.acp.required) })
    }
    if (bool == null) ProfileField(L.acp.choice,value,limit = 1024) { value=it }
    TextButton(enabled = key.isNotBlank() && (bool != null || value.isNotEmpty()) &&
        opts.none { it.jsonObject.field("configId") == key }, onClick = {
        val opt = buildJsonObject {
            put("configId",key); put("required",required)
            bool?.let { put("value",it) } ?: put("choice",value)
        }
        e.edit(d.putValue("options",JsonArray(opts+opt)))
        key=""; value=""; bool=null; required=false
    }) { Text(L.acp.addOption) }
    HorizontalDivider()
    Text(L.acp.policies,style = MaterialTheme.typography.titleMedium)
    Text(L.acp.grantNote,style = MaterialTheme.typography.bodySmall)
    AcpDocuments.policies.forEach { k ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(k,Modifier.weight(1f))
            Switch(d.obj("policies")[k] == JsonPrimitive(true), {
                e.edit(d.putValue("policies", d.obj("policies").putValue(k,JsonPrimitive(it))))
            })
        }
    }
    HorizontalDivider()
    Text(L.acp.timeouts,style = MaterialTheme.typography.titleMedium)
    AcpDocuments.timeouts.forEach { (k,max) ->
        val values = d.obj("timeouts")
        ProfileField("$k · 1–$max",values.field(k),limit=6) { text ->
            val number = text.toIntOrNull()
            if (text.isEmpty() || number != null && number in 1..max) {
                e.edit(d.putValue("timeouts",values.putValue(k,number?.let(::JsonPrimitive))))
            }
        }
    }
}

@Composable internal fun ProjectEditor(e: AcpEditor) {
    val d = e.document
    val project = requireNotNull(e.draft).project
    Text(L.acp.projectHelp)
    ProfileField(L.acp.projectPath,project) { e.edit(d,it) }
    if (project.isNotBlank()) {
        val presets = d.obj("presets")
        key(project) {
            JsonBlock(L.acp.projectPreset,presets.obj(project)) { text ->
                val layer = AcpDocuments.oneUse(text)
                e.edit(d.putValue("presets",presets.putValue(project,layer.takeIf { it.isNotEmpty() })))
            }
        }
    }
    for (name in listOf("template","session")) {
        JsonBlock(name,d.obj(name)) { text ->
            val layer = AcpDocuments.oneUse(text)
            e.edit(d.putValue(name,layer.takeIf { it.isNotEmpty() }))
        }
    }
    ProfileField(L.acp.useOnce,e.once,lines=8,limit=65536) { e.once=it; e.resetCheck() }
    ProfileField(L.acp.inputValues,e.inputs,lines=6,limit=65536) { e.inputs=it; e.resetCheck() }
    Text(L.acp.templateHint)
    ProfileLabel(L.acp.varTokens, AcpDocuments.tokens.joinToString("\n") { "\${$it}" })
}

@Composable internal fun ContextDisclosure(report:JsonObject) {
    if ("systemPrompt" in report) ProfileLabel(L.acp.setSystem,report.obj("systemPrompt").pretty())
    if (report.list("context").isNotEmpty()) ProfileLabel(L.acp.sourcesIncluded,report.list("context").pretty())
}

@Composable private fun ContextEditor(e:AcpEditor) {
    val d=e.document
    val settings=d.obj("systemPrompt")
    val current=settings.field("mode")
    Text(L.acp.setSystem,style=MaterialTheme.typography.titleSmall)
    Text(L.acp.systemHelp,style=MaterialTheme.typography.bodySmall)
    ProfileRow {
        for ((id,label) in listOf("" to L.acp.systemDefault,"append" to L.acp.appendSystem,"override" to L.acp.overrideSystem)) {
            FilterChip(current==id,{
                val blocks=settings.list("blocks").ifEmpty { listOf(JsonPrimitive("")) }
                val next=if(id.isEmpty()) null else settings.putText("mode",id).putValue("blocks",JsonArray(blocks))
                e.edit(d.putValue("systemPrompt",next))
            },label={Text(label)})
        }
    }
    if (current.isNotEmpty()) {
        StringList(settings.list("blocks"),L.acp.blockText,L.acp.extraText,true) {
            e.edit(d.putValue("systemPrompt",settings.putValue("blocks",it)))
        }
    }
    val blocks=d.list("context")
    Text(L.acp.sourcesIncluded,style=MaterialTheme.typography.titleSmall)
    Text(L.acp.contextHelp,style=MaterialTheme.typography.bodySmall)
    fun replace(i:Int,entry:JsonObject?) {
        val changed=blocks.toMutableList().apply { if (entry==null) removeAt(i) else set(i,entry) }
        e.edit(d.putValue("context",JsonArray(changed)))
    }
    blocks.forEachIndexed { i,value ->
        val b=value.jsonObject
        ProfileField(L.acp.label,b.field("name"),limit=128){replace(i,b.putText("name",it))}
        ProfileField(L.acp.appendContext,b.field("text"),lines=6,limit=65536){replace(i,b.putText("text",it))}
        TextButton(onClick={replace(i,null)}){Text(L.acp.delete)}
    }
    OutlinedButton(enabled=blocks.size<16,onClick={
        e.edit(d.putValue("context",JsonArray(blocks+buildJsonObject {put("name","");put("text","")})))
    }){Text(L.acp.appendContext)}
    HorizontalDivider()
}
