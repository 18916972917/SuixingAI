package com.self.zai.assistant

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.View
import com.self.zai.R
import com.self.zai.di.ZaiContainerProvider

/**
 * System Digital Assistant entrypoint registered under `android.app.role.ASSISTANT`.
 * Invoked by Android / HyperOS when the user long-presses Power (0.5s) or triggers the system assistant.
 */
class ZaiVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        // Disable SystemUI AssistStructure / screenshot capture so Android does not flash
        // the white `AssistDisclosure` border window on every Power-button summon
        // (Zai already reads foreground screen context via ZaiAccessibilityService).
        setDisabledShowContext(
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
        )
    }
}

class ZaiVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        ZaiVoiceInteractionSession(this)
}

class ZaiVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    private fun container() = (context.applicationContext as? ZaiContainerProvider)?.container

    override fun onCreate() {
        super.onCreate()
        setDisabledShowContext(SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT)
        // Fallback transparent theme in case any ROM creates the session Dialog despite setUiEnabled(false).
        setTheme(R.style.Theme_Zai_AssistOverlay)
        setUiEnabled(false)
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        // Android's VoiceInteractionSession.doShow() resets mUiEnabled=true before calling onPrepareShow()
        // and calls mWindow.show() immediately after if mUiEnabled is still true.
        setUiEnabled(false)
    }

    override fun onCreateContentView(): View = View(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val bridge = container()?.assistantSessionBridge
        // Single-handed toggle: holding Power 0.5s while the overlay is already open dismisses it.
        if (bridge?.shouldToggleDismissOnReinvoke() == true) {
            bridge.requestDismissOverlay()
            hide()
            return
        }
        // Always discard any previous app's snapshot before capturing the current foreground screen.
        bridge?.clearScreenContext()


        val intent = Intent(context, ZaiAssistActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            )
            putExtra(ZaiAssistActivity.EXTRA_FROM_ASSISTANT, true)
            putExtra(ZaiAssistActivity.EXTRA_SHOW_FLAGS, showFlags)
        }
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching { startAssistantActivity(intent) }
        }
        hide()
    }

}

/**
 * Minimal same-package [RecognitionService] declared in `zai_voice_interaction.xml` so Android's
 * [android.service.voice.VoiceInteractionServiceInfo] validator accepts Zai as a full system assistant.
 */
class ZaiRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onCancel(listener: Callback?) = Unit

    override fun onStopListening(listener: Callback?) = Unit
}
