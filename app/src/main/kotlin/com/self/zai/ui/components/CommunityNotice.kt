package com.self.zai.ui.components

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun CommunityNotice(firstRun: Boolean, onClose: () -> Unit, onNotifications: () -> Unit = {}) {
    AlertDialog(
        onDismissRequest = onClose,
        icon = { ZaiEmblemMark(52.dp) },
        title = { Text(if (firstRun) "欢迎使用随行 AI" else "数据与权限") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("语音交互 · 屏幕问答 · 跨应用任务", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Text("先点左上角图标，进入「模型 → 账号与渠道」，选择自己信任的服务商。普通问答可以不开手机操控权限。")
                Text("哪些内容会发给模型？", style = MaterialTheme.typography.titleSmall)
                Text("问题、附件和工具结果会发给所选渠道。勾选「带屏幕」会附上当前画面。即便没勾选，要求执行手机任务时，也可能读取页面文字或发送截图。操作前请遮挡敏感信息。")
                Text("如何控制权限？", style = MaterialTheme.typography.titleSmall)
                Text("无障碍可读屏和点击。所有文件访问用于查找、修改共享文件。按需开启，随时可在系统设置撤销。任务运行时可通过悬浮窗或通知停止。")
                Text("对话和工具记录可能保存在本机。中转、模型、语音输入以及联网工具的数据保留方式由相应服务商决定。不要向助手发送密码或验证码。")
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(if (firstRun) "开始使用" else "知道了") } },
        dismissButton = {
            if (firstRun && Build.VERSION.SDK_INT >= 33) {
                TextButton(onClick = onNotifications) { Text("开启任务通知") }
            }
        },
    )
}
