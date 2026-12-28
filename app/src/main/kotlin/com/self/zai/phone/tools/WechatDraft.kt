package com.self.zai.phone.tools

import android.app.KeyguardManager
import android.os.Build
import android.os.PowerManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import com.self.zai.phone.ZaiAccessibilityService
import com.self.zai.pi.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object DraftRules {
    fun valid(s: String) = s.length in 1..500 && s.isNotBlank() &&
        s.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }
    fun safeEditor(type: Int): Boolean =
        (type and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
        (type and InputType.TYPE_MASK_VARIATION) !in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
}

object WechatDraft : PhoneTool {
    const val PKG = "com.tencent.mm"
    override val name = "wechat_draft"
    override val label = "填写微信草稿"
    override val description = "仅在微信聊天底部空白输入框已聚焦、键盘已弹出时调用。写入单行草稿并核对，不发送。调用后立刻结束手机操作。"
    override val requiredParams = listOf("text")
    override fun parametersSchema() = JSONObject().put("text",JSONObject().put("type","string").put("description","单行草稿正文，最多500字"))
    private val lock = Mutex()
    private fun fail(s: String) = ToolExecutionResult(s, isError=true)

    override suspend fun execute(ctx: PhoneToolContext, args: JSONObject): ToolExecutionResult {
        ctx.channel.ensureReady()
        return write(args.optString("text"),args.optBoolean("press_enter",false)) {ctx.sealDraft()}
    }

    suspend fun intercept(ctx: PhoneToolContext,text: String,enter: Boolean): ToolExecutionResult? {
        val svc = ZaiAccessibilityService.instance
        val imePackage = if (Build.VERSION.SDK_INT >= 33) withContext(Dispatchers.Main.immediate) {
            svc?.inputMethod?.currentInputEditorInfo?.packageName
        } else null
        if (imePackage != PKG && ctx.channel.currentForegroundPackage() != PKG && ctx.lastSnapshot?.packageName != PKG) return null
        return write(text,enter) {ctx.sealDraft()}
    }

    suspend fun write(text: String, enter: Boolean=false, seal: () -> Unit = {}): ToolExecutionResult = lock.withLock {
        if (enter || !DraftRules.valid(text)) return@withLock fail("只接受单行微信草稿，不允许回车或提交。")
        if (Build.VERSION.SDK_INT < 33) return@withLock fail("需要 Android 13 或更高版本。")
        val svc = ZaiAccessibilityService.instance ?: return@withLock fail("随行 AI 无障碍未连接。")
        withContext(Dispatchers.Main.immediate) {
            try { insert(svc,text,seal) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { fail("输入连接不可用，停止操作，请人工检查。") }
        }
    }

    @RequiresApi(33)
    private suspend fun insert(svc: ZaiAccessibilityService,text: String,seal: () -> Unit): ToolExecutionResult {
        val ime = svc.inputMethod ?: return fail("无障碍编辑接口未连接。请重新启用 随行 AI 服务。")
        fun active(): EditorInfo? {
            if (ZaiAccessibilityService.instance !== svc || !ime.currentInputStarted ||
                svc.getSystemService(KeyguardManager::class.java).isDeviceLocked ||
                !svc.getSystemService(PowerManager::class.java).isInteractive) return null
            val info = ime.currentInputEditorInfo ?: return null
            if (info.packageName != PKG || !DraftRules.safeEditor(info.inputType)) return null
            val foreground = svc.rootInActiveWindow?.packageName?.toString()
            if (!foreground.isNullOrBlank() && foreground != PKG) return null
            return info
        }
        val info = active() ?: return fail("请先聚焦已解锁的微信聊天底部空白文字框。")
        val connection = ime.currentInputConnection ?: return fail("未取得编辑连接。")
        val before = connection.getSurroundingText(1,1,0) ?: return fail("无法核实原草稿是否为空，已停止。")
        if (before.text.isNotEmpty() || before.selectionStart != 0 || before.selectionEnd != 0 || before.offset > 0) {
            seal()
            return fail("已有文字或选区，保留原内容，禁止清空或重试。")
        }
        if (active() !== info) return fail("输入焦点已改变，未写入。")
        seal()
        connection.commitText(text,1,null)
        repeat(5) {
            delay(90)
            if (active() !== info) return fail("写入后焦点改变，未能核实，请手动确认，不要重试。")
            val after = connection.getSurroundingText(text.length+1,1,0)
            if (after != null && after.text.toString() == text && after.offset <= 0)
                return ToolExecutionResult("已核实微信草稿写入，未发送。本轮停止操作，直接回复用户。")
        }
        return fail("未确认写入，已停止，禁止重复输入，请手动检查。")
    }
}
