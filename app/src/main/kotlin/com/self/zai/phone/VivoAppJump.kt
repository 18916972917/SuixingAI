package com.self.zai.phone

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicReference

/** One short-lived ticket per app launch. Labels are never logged or sent to the model. */
internal class AppJumpRequest(val target: String, val label: String, val startMs: Long) {
    fun fresh(now: Long) = now - startMs in 0L..5_000L

    fun matches(pkg: String, labels: List<String>, now: Long, unlocked: Boolean): Boolean {
        if (!unlocked || pkg != FILTER || !fresh(now) || label.isBlank() || label.length > 80) return false
        if (label.any { it.isISOControl() || it in "“”" || it.category == CharCategory.FORMAT }) return false
        val title = "“随行 AI”想要打开“$label”"
        return labels.count { it == title } == 1 && labels.count { it.contains("想要打开") } == 1 &&
            labels.count { it == ALWAYS } == 1 && labels.count { it == ONCE } == 1 &&
            labels.count { it == CANCEL } == 1
    }

    companion object {
        const val FILTER = "com.vivo.appfilter"
        const val TITLE = "com.vivo.appfilter:id/alertTitle"
        const val YES_ID = "android:id/button1"
        const val ONCE_ID = "android:id/button3"
        const val CANCEL_ID = "android:id/button2"

        // A vivo Button has a contentDescription and a TextView child with the same caption.
        // Only the four actual dialog controls count. Keep duplicates of a real button ambiguous.
        fun dialogLabel(id: String?, text: String?, description: String?): String? {
            val label = text?.trim().orEmpty().ifBlank { description?.trim().orEmpty() }
            return when (id) {
                TITLE -> label.takeIf { it.contains("想要打开") }
                YES_ID -> label.takeIf { it == ALWAYS }
                ONCE_ID -> label.takeIf { it == ONCE }
                CANCEL_ID -> label.takeIf { it == CANCEL }
                else -> null
            }
        }

        const val ALWAYS = "始终打开"
        const val ONCE = "仅打开一次"
        const val CANCEL = "取消"

        fun eligible(action: String?, uri: String?): Boolean {
            if (action == Intent.ACTION_MAIN) return uri == null
            if (action != Intent.ACTION_VIEW || uri.isNullOrBlank()) return false
            val s = uri.lowercase()
            return listOf("tel:", "sms:", "smsto:", "file:", "content:", "intent:", "package:",
                "market:", "mailto:", "voicemail:", "javascript:", "data:").none(s::startsWith) &&
                listOf("pay", "transfer", "checkout", "oauth", "authorize", "install", ".apk").none(s::contains)
        }
    }
}

/** Scope this convenience to launches caused by the phone tools, never general permission dialogs. */
internal object VivoAppJump {
    @Volatile var enabled: () -> Boolean = { false }
    private val pending = AtomicReference<AppJumpRequest?>(null)
    private val main by lazy { Handler(Looper.getMainLooper()) }
    @Volatile var status = "idle"
        private set

    fun cancel() { pending.set(null) }
    private fun unlocked(c: Context) =
        c.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false &&
            c.getSystemService(PowerManager::class.java)?.isInteractive == true

    @Suppress("DEPRECATION")
    private fun request(context: Context, intent: Intent): AppJumpRequest? {
        if (!enabled() || !unlocked(context) || ZaiAccessibilityService.instance == null ||
            !AppJumpRequest.eligible(intent.action, intent.dataString)) return null
        val pm = context.packageManager
        val target = intent.component?.packageName ?: intent.`package` ?: intent.resolveActivity(pm)?.packageName ?: return null
        if (target in setOf(context.packageName, "android", AppJumpRequest.FILTER, "com.android.settings",
                "com.android.permissioncontroller", "com.vivo.permissionmanager", "com.android.packageinstaller",
                "com.google.android.packageinstaller")) return null
        val label = pm.getApplicationLabel(pm.getApplicationInfo(target, 0)).toString().trim()
        return AppJumpRequest(target, label, SystemClock.elapsedRealtime())
    }

    @JvmStatic fun launch(context: Context, intent: Intent) {
        val ticket = runCatching { request(context, intent) }.getOrNull()
        pending.set(ticket)
        if (ticket != null) {
            status = "waiting"
            main.postDelayed({ if (pending.compareAndSet(ticket, null)) status = "expired" }, 5100L)
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            pending.compareAndSet(ticket, null)
            throw e
        }
    }

    fun onEvent(service: ZaiAccessibilityService, event: AccessibilityEvent) {
        val ticket = pending.get() ?: return
        if (!enabled() || !ticket.fresh(SystemClock.elapsedRealtime())) {
            pending.compareAndSet(ticket, null)
            return
        }
        val pkg = event.packageName?.toString() ?: return
        if (pkg == ticket.target && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pending.compareAndSet(ticket, null)) status = "opened"
            return
        }
        if (pkg != AppJumpRequest.FILTER || event.windowId < 0) return
        val windowId = event.windowId
        // Both the activity and its child dialog can produce events. Use the active window only.
        if (status == "checking" && event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        status = "checking"
        for (delay in listOf(45L, 180L, 390L, 750L, 1200L)) {
            main.postDelayed({
                if (pending.get() === ticket && ZaiAccessibilityService.instance === service && enabled()) {
                    runCatching { attempt(service, ticket, windowId) }.onFailure { status = "unavailable" }
                }
            }, delay)
        }
    }

    @Suppress("DEPRECATION")
    private fun attempt(service: ZaiAccessibilityService, ticket: AppJumpRequest, id: Int) {
        if (!unlocked(service) || !ticket.fresh(SystemClock.elapsedRealtime())) return
        val root = service.rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg != AppJumpRequest.FILTER || root.windowId != id) return
        val app = service.packageManager.getApplicationInfo(pkg, 0)
        if (app.flags and ApplicationInfo.FLAG_SYSTEM == 0) return
        val labels = mutableListOf<String>()
        var button: AccessibilityNodeInfo? = null
        var count = 0
        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null) return
            if (++count > 150 || depth > 22 || node.windowId != id || node.packageName?.toString() != pkg ||
                node.isPassword || node.isEditable) error("unexpected dialog")
            if (node.isVisibleToUser) {
                val label = AppJumpRequest.dialogLabel(
                    node.viewIdResourceName, node.text?.toString(), node.contentDescription?.toString()
                )
                if (label != null) labels += label
                if (node.viewIdResourceName == AppJumpRequest.YES_ID && label == AppJumpRequest.ALWAYS)
                    button = node
            }
            for (i in 0 until node.childCount) visit(node.getChild(i), depth + 1)
        }
        visit(root, 0)
        if (!ticket.matches(pkg, labels, SystemClock.elapsedRealtime(), unlocked(service))) {
            status = "unmatched"
            return
        }
        val node = button ?: return
        if (!node.refresh() || !node.isEnabled || !node.isVisibleToUser || !node.isClickable ||
            node.windowId != id || node.packageName?.toString() != pkg ||
            node.viewIdResourceName != AppJumpRequest.YES_ID ||
            AppJumpRequest.dialogLabel(node.viewIdResourceName, node.text?.toString(), node.contentDescription?.toString()) != AppJumpRequest.ALWAYS ||
            service.rootInActiveWindow?.windowId != id || !enabled() || !unlocked(service) ||
            !ticket.fresh(SystemClock.elapsedRealtime()) || !pending.compareAndSet(ticket, null)) return
        status = if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) "selected" else "declined"
    }
}
