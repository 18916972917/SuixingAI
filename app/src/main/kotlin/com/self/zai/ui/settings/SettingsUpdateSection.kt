package com.self.zai.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.self.zai.BuildConfig
import com.self.zai.ui.components.ZaiPaperGroup

@Composable
internal fun UpdatesAndKernelSection(
    state: SettingsUiState,
    actions: SettingsActions,
) {
    val context = LocalContext.current
    val showNotices = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (showNotices.value) {
        val parts by androidx.compose.runtime.produceState<List<String>>(emptyList(), context) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                context.assets.open("THIRD_PARTY_NOTICES.txt").bufferedReader().use { input ->
                    input.readLines().chunked(14).map { it.joinToString("\n") }
                }
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showNotices.value = false },
            title = { Text("第三方组件与许可") },
            text = {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(parts.size) { i -> Text(parts[i], style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = { showNotices.value = false }) { Text("关闭") } }
        )
    }
    val privacy = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (privacy.value) com.self.zai.ui.components.CommunityNotice(false, { privacy.value = false })
    ZaiPaperGroup(title = "版本信息") {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("随行 AI  " + BuildConfig.VERSION_NAME, style=MaterialTheme.typography.titleMedium)
            Text("社区预览版 · Android 10 及以上", style=MaterialTheme.typography.bodySmall)
            Text("更新请使用同一签名的安装包，直接覆盖即可保留对话和设置。", style=MaterialTheme.typography.bodySmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { privacy.value = true }) { Text("数据与权限说明") }
            TextButton(onClick = { showNotices.value = true }) { Text("第三方组件与许可") }
            if (state.hotUpdateTag != null) {
                TextButton(onClick = {
                    actions.onResetPiHotUpdate()
                    Toast.makeText(context, "已恢复内置内核", Toast.LENGTH_SHORT).show()
                }) { Text("恢复内置内核") }
            }
        }
    }
}
