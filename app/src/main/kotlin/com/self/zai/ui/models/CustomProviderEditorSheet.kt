package com.self.zai.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.zai.data.ModelDiscoveryClient
import com.self.zai.model.CustomModelEntry
import com.self.zai.model.CustomProviderConfig
import com.self.zai.ui.components.ZaiPrimaryButton
import com.self.zai.ui.components.ZaiSecondaryButton
import com.self.zai.ui.components.ZaiSegmentedControl
import com.self.zai.ui.components.ZaiTextField
import com.self.zai.ui.components.zaiSwitchColors
import kotlinx.coroutines.launch

internal data class ProviderPreset(
    val name: String,
    val baseUrl: String,
    val api: String = "openai-completions",
    val defaultImages: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomProviderEditorSheet(
    editing: CustomProviderConfig?,
    preset: ProviderPreset?,
    initialApiKey: String,
    onLookupCatalogMetadata: (List<String>, (Map<String, Triple<Int, Boolean, Boolean>>) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        baseUrl: String,
        apiKey: String,
        models: List<CustomModelEntry>,
        defaultImages: Boolean,
    ) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var name by remember(editing, preset) { mutableStateOf(editing?.name ?: preset?.name.orEmpty()) }
    var baseUrl by remember(editing, preset) { mutableStateOf(editing?.baseUrl ?: preset?.baseUrl.orEmpty()) }
    var apiKey by remember(editing, initialApiKey) { mutableStateOf(initialApiKey) }
    var keyVisible by remember { mutableStateOf(false) }
    var defaultImages by remember(editing, preset) {
        mutableStateOf(editing?.defaultImages ?: preset?.defaultImages ?: false)
    }
    var apiProtocol by remember(editing, preset) {
        mutableStateOf(editing?.models?.firstOrNull()?.api ?: preset?.api ?: "openai-completions")
    }

    var fetching by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var filterQuery by remember { mutableStateOf("") }
    var showSelectedOnly by remember { mutableStateOf(false) }
    var manualModelInput by remember { mutableStateOf("") }

    var priority by remember(editing, preset) {
        mutableStateOf(editing?.models?.any { it.priorityRequested } == true)
    }
    var tuneId by remember(editing, preset) { mutableStateOf<String?>(null) }
    val normalized = ModelDiscoveryClient.normalizeBaseUrl(baseUrl)
    val allowedUrl = ModelDiscoveryClient.allowedProviderUrl(normalized)
    val oldUrl = editing?.baseUrl?.let { ModelDiscoveryClient.normalizeBaseUrl(it) }
    val mustReplaceKey = oldUrl != null && normalized != oldUrl &&
        initialApiKey.isNotBlank() && (apiKey.isBlank() || apiKey.trim() == initialApiKey.trim())
    val presetModels = emptyList<CustomModelEntry>()
    val discoveredPool = remember(editing,preset) {
        mutableStateListOf<CustomModelEntry>().apply {
            addAll(editing?.models ?: presetModels)
        }
    }
    val selectedIds = remember(editing,preset) {
        mutableStateListOf<String>().apply {
            addAll((editing?.models ?: presetModels).map { it.id })
        }
    }

    discoveredPool.firstOrNull { it.id == tuneId }?.let { item ->
        ModelCapabilitiesDialog(item, apiProtocol, onClose = { tuneId = null }) { edited ->
            val i = discoveredPool.indexOfFirst { it.id == edited.id }
            if (i >= 0) discoveredPool[i] = edited
            if (edited.id !in selectedIds) selectedIds.add(edited.id)
            tuneId = null
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = when {
                    editing != null -> "编辑渠道"
                    preset != null -> "连接 ${preset.name}"
                    else -> "添加自定义接口"
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            ZaiTextField(
                value = name,
                onValueChange = { name = it },
                label = "名称",
                placeholder = "例如个人 API / 团队渠道",
            )

            ZaiTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it; priority = false },
                label = "接口地址 (Base URL)",
                placeholder = "https://api.example.com/v1",
                monospace = true,
            )

            ZaiTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = "API 密钥",
                placeholder = "sk-...",
                monospace = true,
                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    IconButton(onClick = { keyVisible = !keyVisible }) {
                        Icon(
                            if (keyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "显示或隐藏密钥",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                },
            )

            ZaiSegmentedControl(
                options = listOf(
                    "openai-completions" to "OpenAI 兼容",
                    "openai-responses" to "Responses",
                    "anthropic-messages" to "Anthropic",
                ),
                selected = apiProtocol,
                onSelect = {
                    apiProtocol = it
                    if (it != "openai-responses") priority = false
                },
            )

            if (baseUrl.isNotBlank() && (!allowedUrl || mustReplaceKey)) {
                Text(
                    if (mustReplaceKey) "地址已变更，请为新地址填写独立的密钥，或新建渠道。"
                    else "请使用不含账号、密钥或查询参数的 HTTPS 地址。手机本机接口可使用 HTTP。",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (apiProtocol == "openai-responses") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("请求 Fast 加速", style = MaterialTheme.typography.bodyMedium)
                        Text("会为本渠道的 Responses 对话请求优先处理。服务商可能加收费用、忽略或拒绝请求。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = priority, onCheckedChange = { priority = it }, colors = zaiSwitchColors())
                }
            }
            ZaiPrimaryButton(
                text = if (fetching) "正在拉取模型列表…" else "自动拉取模型",
                enabled = !fetching && allowedUrl && !mustReplaceKey,
                onClick = {
                    fetching = true
                    fetchError = null
                    scope.launch {
                        val res = ModelDiscoveryClient.fetchModels(baseUrl, apiKey)
                        fetching = false
                        res.onSuccess { found ->
                            if (normalized != found.resolvedBaseUrl) priority = false
                            baseUrl = found.resolvedBaseUrl
                            val ids = found.models.map { it.id }
                            onLookupCatalogMetadata(ids) { catalogMeta ->
                                val prevSelected = selectedIds.toSet()
                                val previous = discoveredPool.associateBy { it.id }
                                discoveredPool.clear()
                                found.models.forEach { d ->
                                    val meta = catalogMeta[d.id]
                                    discoveredPool += previous[d.id]?.takeIf { d.id in prevSelected } ?: CustomModelEntry(
                                        id = d.id,
                                        contextWindow = d.contextWindow ?: meta?.first ?: 128_000,
                                        supportsImages = defaultImages && (d.supportsImages ?: meta?.second ?: true),
                                        reasoning = d.reasoning ?: (d.efforts.isNotEmpty() || meta?.third == true),
                                        efforts = d.efforts,
                                        api = apiProtocol,
                                    )
                                }
                                // Keep previously manually added & selected models visible if absent in remote list
                                previous.values.forEach { existing ->
                                    if (existing.id in prevSelected && discoveredPool.none { it.id == existing.id }) {
                                        discoveredPool.add(0, existing)
                                    }
                                }
                                if (selectedIds.isEmpty()) {
                                    discoveredPool.take(3).forEach { selectedIds.add(it.id) }
                                }
                                showSelectedOnly = false
                            }
                        }.onFailure { err ->
                            fetchError = err.message ?: "拉取模型失败"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (!fetchError.isNullOrBlank()) {
                Text(
                    text = fetchError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ZaiTextField(
                    value = manualModelInput,
                    onValueChange = { manualModelInput = it },
                    label = "手动补充模型 ID（可选）",
                    placeholder = "例如 deepseek-chat",
                    monospace = true,
                    modifier = Modifier.weight(1f),
                )
                ZaiSecondaryButton(
                    text = "添加",
                    enabled = manualModelInput.isNotBlank(),
                    onClick = {
                        val id = manualModelInput.trim()
                        if (id.isNotEmpty()) {
                            if (discoveredPool.none { it.id == id }) {
                                discoveredPool.add(
                                    0,
                                    CustomModelEntry(
                                        id = id,
                                        supportsImages = defaultImages,
                                        api = apiProtocol,
                                    ),
                                )
                            }
                            if (!selectedIds.contains(id)) selectedIds.add(id)
                            manualModelInput = ""
                        }
                    },
                )
            }

            if (discoveredPool.isNotEmpty()) {
                val query = filterQuery.trim()
                val filtered = remember(discoveredPool.toList(), query, showSelectedOnly, selectedIds.toList()) {
                    discoveredPool.filter { item ->
                        (!showSelectedOnly || selectedIds.contains(item.id)) &&
                            (query.isEmpty() || item.id.contains(query, ignoreCase = true))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (query.isEmpty() && !showSelectedOnly) {
                            "共 ${discoveredPool.size} 个模型，已选 ${selectedIds.size} 个"
                        } else {
                            "显示 ${filtered.size}/${discoveredPool.size}，已选 ${selectedIds.size}"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedIds.isNotEmpty() && discoveredPool.size > 8) {
                        TextButton(onClick = { showSelectedOnly = !showSelectedOnly }) {
                            Text(if (showSelectedOnly) "看全部" else "只看已选")
                        }
                    }
                    if (discoveredPool.size > 1) {
                        TextButton(
                            onClick = {
                                if (selectedIds.size == discoveredPool.size) {
                                    selectedIds.clear()
                                } else {
                                    selectedIds.clear()
                                    discoveredPool.forEach { selectedIds.add(it.id) }
                                }
                            },
                        ) {
                            Text(if (selectedIds.size == discoveredPool.size) "全不选" else "全选")
                        }
                    }
                }

                if (discoveredPool.size > 8) {
                    ZaiTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        placeholder = "搜索全部 ${discoveredPool.size} 个模型（如 claude / gemini / deepseek）",
                    )
                }

                // Virtualized LazyColumn smoothly renders all 400+ OpenRouter models with zero truncation
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(vertical = 4.dp),
                ) {
                    items(filtered, key = { it.id }) { m ->
                        val checked = selectedIds.contains(m.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) selectedIds.remove(m.id) else selectedIds.add(m.id)
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    if (it) {
                                        if (!selectedIds.contains(m.id)) selectedIds.add(m.id)
                                    } else {
                                        selectedIds.remove(m.id)
                                    }
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = m.id,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append("${m.contextWindow / 1000}K 上下文")
                                        if (m.supportsImages) append("  视觉")
                                        if (m.reasoning) append("  推理思考")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { tuneId = m.id }) { Text("配置") }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("新模型默认启用视觉", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "对之后添加的模型生效。点模型旁的「配置」可单独修改。使用视觉时，工具截图可能发给模型服务商。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = defaultImages,
                    onCheckedChange = { defaultImages = it },
                    colors = zaiSwitchColors(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ZaiSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                val chosenModels = discoveredPool
                    .filter { selectedIds.contains(it.id) }
                    .map { it.copy(api = apiProtocol, priorityRequested = priority && apiProtocol == "openai-responses") }
                ZaiPrimaryButton(
                    text = "保存渠道",
                    enabled = allowedUrl && !mustReplaceKey && !fetching && chosenModels.isNotEmpty(),
                    onClick = {
                        onSave(
                            name.ifBlank {
                                ModelDiscoveryClient.normalizeBaseUrl(baseUrl)
                                    .substringAfter("://")
                                    .substringBefore("/")
                            },
                            ModelDiscoveryClient.normalizeBaseUrl(baseUrl),
                            apiKey,
                            chosenModels,
                            defaultImages,
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ModelCapabilitiesDialog(
    model: CustomModelEntry,
    protocol: String,
    onClose: () -> Unit,
    onApply: (CustomModelEntry) -> Unit,
) {
    var length by remember(model.id) { mutableStateOf(model.contextWindow.toString()) }
    var vision by remember(model.id) { mutableStateOf(model.supportsImages) }
    var reasoning by remember(model.id) { mutableStateOf(model.reasoning) }
    val options = listOf("none" to "关闭", "minimal" to "极低", "low" to "低",
        "medium" to "中", "high" to "高", "xhigh" to "极高", "max" to "最高")
    val levels = remember(model.id) { mutableStateListOf<String>().apply { addAll(model.efforts) } }
    val window = length.toIntOrNull()?.takeIf { it in 1024..10000000 }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(model.id, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZaiTextField(value = length, onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) length = it },
                    label = "上下文长度（Token）", placeholder = "128000")
                if (window == null) Text("请输入 1024 到 10000000 之间的数值", color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("允许图片输入", Modifier.weight(1f))
                    Switch(checked = vision, onCheckedChange = { vision = it }, colors = zaiSwitchColors())
                }
                Text("开启后，勾选的附图和任务所需的截图可能发送到该渠道。", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("模型支持推理", Modifier.weight(1f))
                    Switch(checked = reasoning, onCheckedChange = { reasoning = it }, colors = zaiSwitchColors())
                }
                if (reasoning && protocol != "anthropic-messages") {
                    Text("仅选择服务商支持的档位。留空使用内核默认，实际档位在聊天或浮窗中选择。", style = MaterialTheme.typography.bodySmall)
                    for ((id, label) in options) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = id in levels, onCheckedChange = { if (it) levels.add(id) else levels.remove(id) })
                            Text(label + "  ·  " + id)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = window != null, onClick = {
                if (window != null) onApply(model.copy(contextWindow = window, supportsImages = vision,
                    reasoning = reasoning, efforts = if (reasoning && protocol != "anthropic-messages")
                        options.map { it.first }.filter { it in levels } else emptyList()))
            }) { Text("应用并选中") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}
