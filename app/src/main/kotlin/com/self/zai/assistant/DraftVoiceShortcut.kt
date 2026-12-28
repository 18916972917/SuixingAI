package com.self.zai.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.UserManager
import android.util.Log
import com.self.zai.R
import com.self.zai.model.ZaiComponentNames

class DraftVoiceShortcut : ZaiAssistActivity()

/**
 * A manifest shortcut acquired CLEAR_TASK | TASK_ON_HOME on this device.
 * Bind the side key to the same shortcut ID with our own dynamic launch intent.
 */
internal object VoiceShortcutPublisher {
    const val ID = "suixing_voice"
    const val FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
        Intent.FLAG_ACTIVITY_NO_ANIMATION

    fun ensure(context: Context) {
        runCatching {
            if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return
            // Pinned immutable manifest shortcuts can survive an upgrade on some launchers.
            val pinned = manager.pinnedShortcuts.any { it.id == ID && it.isImmutable }
            val id = if (pinned) "zai_voice_here" else ID
            val target = Intent(context, DraftVoiceShortcut::class.java)
                .setAction("android.intent.action.VOICE_ASSIST")
                .setFlags(FLAGS)
            val existing = manager.dynamicShortcuts.firstOrNull { it.id == id && it.isEnabled }
            val label = context.getString(R.string.draft_voice_label)
            if (existing != null && existing.intent?.component == target.component && existing.intent?.flags == FLAGS &&
                existing.intent?.action == target.action && existing.shortLabel?.toString() == label) return
            val entry = ShortcutInfo.Builder(context, id)
                .setActivity(ComponentName(context.packageName, ZaiComponentNames.MAIN_ACTIVITY))
                .setShortLabel(label)
                .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(target)
                .build()
            if (!manager.addDynamicShortcuts(listOf(entry))) Log.w("ZaiVoice", "Shortcut publication throttled")
        }.onFailure { Log.w("ZaiVoice", "Could not register voice shortcut: " + it.javaClass.simpleName) }
    }
}
