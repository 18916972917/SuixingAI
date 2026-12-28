package com.self.zai.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.self.zai.di.AppContainer
import com.self.zai.di.ZaiContainerProvider
import com.self.zai.agent.AssistantMode
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import com.self.zai.model.MessageRole
import com.self.zai.model.VoiceListenState
import com.self.zai.model.ZaiComponentNames
import com.self.zai.permission.DevicePermissionHelper
import com.self.zai.phone.ZaiAccessibilityService
import com.self.zai.ui.theme.ZaiTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Translucent bottom-sheet assistant Activity invoked by long-pressing Power 0.5s,
 * Android's `ACTION_ASSIST` / `ACTION_VOICE_ASSIST`, or the Quick Settings tile.
 */
open class ZaiAssistActivity : ComponentActivity() {

    private var voiceShortcut = false
    private var editorFocused = false
    private var openedDuringRun = false
    private var keyboardVoice: com.self.zai.phone.LocalDictation? = null
    private var speechController: VoiceSpeechController? = null
    private var inputTextState = mutableStateOf("")
    private val attachScreen = mutableStateOf(false)
    private val capturing = mutableStateOf(false)
    private var pendingCapture: Job? = null
    private var visibleState = mutableStateOf(true)
    private var overlaySessionId = mutableStateOf<String?>(null)
    private var overlayStartIndex = mutableStateOf<Int?>(null)
    private var invokedAtMs = mutableStateOf(System.currentTimeMillis())
    private var isResumedState = mutableStateOf(false)
    private var lastAutoListenedInvocationMs: Long = -1L
    private var lastSpokenMessageId: String? = null
    private var suppressAutoDismissUntilMs: Long = 0L
    private var systemReceiverRegistered: Boolean = false
    private var unlockRequesterRef: (suspend (String) -> Boolean)? = null

    private val systemDismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> dismissCleanly()
                @Suppress("DEPRECATION")
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> {
                    val reason = intent.getStringExtra("reason").orEmpty()
                    if (reason in SYSTEM_DISMISS_REASONS) {
                        dismissCleanly()
                    }
                }
            }
        }
    }

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        suppressAutoDismissUntilMs = 0L
        if (granted) {
            speechController?.startListening()
        } else {
            Toast.makeText(this, "需要麦克风权限才能语音提问", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voiceShortcut = this is DraftVoiceShortcut
        disableTransitionAnimation()
        enableEdgeToEdge()
        registerSystemDismissReceiver()

        val container = (application as ZaiContainerProvider).container
        val bridge = container.assistantSessionBridge
        container.deviceHealthCoordinator.ensureHealthyOnForeground()

        val unlockHandler: suspend (String) -> Boolean = { reason -> requestUnlockForSensitiveTool(reason) }
        unlockRequesterRef = unlockHandler
        bridge.lockscreenUnlockRequester = unlockHandler

        pendingCapture?.cancel()
        bridge.clearScreenContext()
        attachScreen.value = !isDeviceLocked() && container.sessionRepository.settings.value.assistantAttachScreenDefault
        prepareOverlaySession(container)
        bridge.overlayOpenedAtMs = System.currentTimeMillis()

        val controller = VoiceSpeechController(
            context = this,
            onPartialTranscript = { partial -> inputTextState.value = partial },
            onFinalTranscript = { finalText ->
                inputTextState.value = finalText
                dispatchCurrentPrompt(container)
            },
            onErrorMessage = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            },
        )
        speechController = controller

        setContent {
            val liveSettings by container.sessionRepository.settings.collectAsState()
            val sessions by container.sessionRepository.sessions.collectAsState()
            val activeSessionId by container.agentCoordinator.activeSessionId.collectAsState()
            val providers by container.agentRuntime.providers.collectAsState()
            val piReady by container.agentRuntime.isReady.collectAsState()
            val isRunning by container.agentCoordinator.isRunning.collectAsState()
            val liveStepLabel by container.agentCoordinator.liveStepLabel.collectAsState()
            val pendingConfirmation by container.agentCoordinator.phoneController.pendingConfirmation.collectAsState()
            val listenState by controller.listenState.collectAsState()
            val rmsDb by controller.rmsDb.collectAsState()
            val isSpeaking by controller.isSpeaking.collectAsState()

            val activeSession = remember(sessions, activeSessionId) {
                sessions.firstOrNull { it.id == activeSessionId } ?: container.agentCoordinator.currentSession()
            }
            val sessionModel = remember(providers, activeSession.providerId, activeSession.modelId, liveSettings.activeModelId) {
                container.modelSelectionManager.sessionModelOption(activeSession)
            }

            // Show all turns belonging to this overlay invocation (including active in-flight turn on reopen)
            val startIdx = if (overlaySessionId.value == activeSession.id) overlayStartIndex.value else null
            val overlayMessages = remember(activeSession.messages, startIdx) {
                if (startIdx == null || startIdx >= activeSession.messages.size) {
                    emptyList()
                } else {
                    activeSession.messages.subList(startIdx.coerceAtLeast(0), activeSession.messages.size)
                }
            }

            // Auto-dismiss when Zai starts touching the screen or user re-presses Power 0.5s to toggle off
            LaunchedEffect(Unit) {
                bridge.dismissOverlayRequests.collect {
                    dismissCleanly()
                }
            }

            // Trigger optional TTS readout once an overlay-initiated reply finishes cleanly
            var wasRunning by remember { mutableStateOf(false) }
            LaunchedEffect(isRunning, activeSession.messages.lastOrNull()?.id) {
                if (wasRunning && !isRunning && overlayMessages.isNotEmpty()) {
                    val lastReply = overlayMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
                    if (lastReply != null && !lastReply.isError && lastReply.text.isNotBlank() && lastReply.id != lastSpokenMessageId) {
                        lastSpokenMessageId = lastReply.id
                        speechController?.speakIfEligible(lastReply.text, liveSettings.assistantTtsMode)
                    }
                }
                wasRunning = isRunning
            }

            // Auto-start voice listening once the overlay is actually resumed (resilient to cold start)
            LaunchedEffect(invokedAtMs.value, isResumedState.value) {
                val invocationToken = invokedAtMs.value
                if (voiceShortcut && isResumedState.value && lastAutoListenedInvocationMs != invocationToken &&
                    liveSettings.assistantAutoListen && !container.agentCoordinator.isRunning.value && !isDeviceLocked()) {
                    lastAutoListenedInvocationMs = invocationToken
                    voiceShortcut = false
                    delay(230L)
                    if (isResumedState.value && !startVivoVoice(container)) {
                        if (DevicePermissionHelper.hasAudioPermission(this@ZaiAssistActivity)) controller.startListening()
                    }
                } else if ((intent.action != null || intent.getBooleanExtra(EXTRA_FROM_ASSISTANT,false)) && isResumedState.value &&
                    lastAutoListenedInvocationMs != invocationToken &&
                    liveSettings.assistantAutoListen &&
                    DevicePermissionHelper.hasAudioPermission(this@ZaiAssistActivity) &&
                    !container.agentCoordinator.isRunning.value
                ) {
                    delay(180L)
                    if (!isFinishing && !isDestroyed && isResumedState.value && lastAutoListenedInvocationMs != invocationToken) {
                        lastAutoListenedInvocationMs = invocationToken
                        if (!startVivoVoice(container)) speechController?.startListening()
                    }
                }
            }

            ZaiTheme(themeMode = liveSettings.themeMode) {
                AssistantOverlayScreen(
                    visible = visibleState.value,
                    model = sessionModel,
                    availableModels = container.modelSelectionManager.allAvailableModels(),
                    selectedThinking = container.modelSelectionManager.sessionThinkingLevel(activeSession,sessionModel),
                    onPickModel = { opt -> container.modelSelectionManager.selectSessionModel(activeSession,opt.providerId,opt.id) },
                    onPickThinking = { level -> container.modelSelectionManager.selectSessionThinkingLevel(activeSession,level) },
                    piReady = piReady,
                    isRunning = isRunning,
                    liveStepLabel = liveStepLabel,
                    listenState = listenState,
                    rmsDb = rmsDb,
                    isSpeaking = isSpeaking,
                    inputText = inputTextState.value,
                    onEditorFocus = { focus -> editorFocused = focus },
                    onInputChange = { next ->
                        if (controller.listenState.value == VoiceListenState.LISTENING) {
                            controller.cancelListening()
                        }
                        inputTextState.value = next
                    },
                    onCancelMic = { controller.cancelListening() },
                    attachScreen = attachScreen.value,
                    capturing = capturing.value,
                    onAttachScreen = { checked -> changeAttachment(container, checked) },
                    overlayMessages = overlayMessages,
                    pendingConfirmation = pendingConfirmation,
                    onSend = { dispatchCurrentPrompt(container) },
                    onStopRun = {
                        speechController?.stopSpeaking()
                        container.agentCoordinator.stopActiveRun()
                    },
                    onToggleMic = {
                        val sc = speechController ?: return@AssistantOverlayScreen
                        if (sc.listenState.value == VoiceListenState.LISTENING) {
                            sc.stopListening()
                        } else if (startVivoVoice(container)) {
                            // Keyboard listening is owned by this resumed activity.
                        } else if (DevicePermissionHelper.hasAudioPermission(this@ZaiAssistActivity)) {
                            sc.startListening()
                        } else {
                            suppressAutoDismissUntilMs = System.currentTimeMillis() + 10_000L
                            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onToggleSpeakLatest = {
                        val sc = speechController ?: return@AssistantOverlayScreen
                        if (sc.isSpeaking.value) {
                            sc.stopSpeaking()
                        } else {
                            val latest = overlayMessages.lastOrNull { it.role == MessageRole.ASSISTANT }?.text.orEmpty()
                            if (latest.isNotBlank()) sc.speakNow(latest)
                        }
                    },
                    onNewOverlayChat = {
                        pendingCapture?.cancel()
                        speechController?.stopSpeaking()
                        val created = container.agentCoordinator.startNewSession()
                        overlaySessionId.value = created.id
                        overlayStartIndex.value = 0
                        inputTextState.value = ""
                    },
                    onExpandFullApp = { expandToFullApp() },
                    onResolveConfirmation = { callId, allow ->
                        container.agentCoordinator.phoneController.resolveConfirmation(callId, allow)
                    },
                    onDismiss = { dismissCleanly() },
                )
            }
        }
    }

    private fun containerOrNull(): AppContainer? =
        (application as? ZaiContainerProvider)?.container

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        voiceShortcut = this is DraftVoiceShortcut
        keyboardVoice?.stop()
        inputTextState.value = ""
        setIntent(intent)
        val container = containerOrNull() ?: return
        val bridge = container.assistantSessionBridge
        // Re-invoking assistant while overlay is already open acts as a clean single-handed toggle off.
        if (intent.getBooleanExtra(EXTRA_FROM_ASSISTANT, false) &&
            bridge.shouldToggleDismissOnReinvoke()
        ) {
            dismissCleanly()
            return
        }
        container.deviceHealthCoordinator.ensureHealthyOnForeground()
        visibleState.value = true
        bridge.overlayOpenedAtMs = System.currentTimeMillis()
        pendingCapture?.cancel()
        bridge.clearScreenContext()
        attachScreen.value = !isDeviceLocked() && container.sessionRepository.settings.value.assistantAttachScreenDefault
        prepareOverlaySession(container)
        invokedAtMs.value = System.currentTimeMillis()
    }

    override fun onResume() {
        super.onResume()
        isResumedState.value = true
        containerOrNull()?.assistantSessionBridge?.isOverlayVisible = true
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val now = System.currentTimeMillis()
        val openedAt = containerOrNull()?.assistantSessionBridge?.overlayOpenedAtMs ?: 0L
        if (now > suppressAutoDismissUntilMs && now - openedAt > 500L) {
            dismissCleanly()
        }
    }

    override fun onPause() {
        pendingCapture?.cancel()
        keyboardVoice?.stop()
        keyboardVoice = null
        isResumedState.value = false
        containerOrNull()?.assistantSessionBridge?.isOverlayVisible = false
        speechController?.cancelListening()
        containerOrNull()?.agentCoordinator?.onUiBackgroundedIfRunning()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Redundant safety net alongside ACTION_SCREEN_OFF so locking the phone never leaves overlay alive
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) {
            dismissCleanly()
        }
    }

    override fun onDestroy() {
        val bridge = containerOrNull()?.assistantSessionBridge
        bridge?.isOverlayVisible = false
        bridge?.clearScreenContext()
        if (bridge?.lockscreenUnlockRequester === unlockRequesterRef) {
            bridge?.lockscreenUnlockRequester = null
        }
        unlockRequesterRef = null
        unregisterSystemDismissReceiver()
        speechController?.release()
        speechController = null
        super.onDestroy()
    }

    private fun registerSystemDismissReceiver() {
        if (systemReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            @Suppress("DEPRECATION")
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                systemDismissReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            systemReceiverRegistered = true
        }
    }

    private fun unregisterSystemDismissReceiver() {
        if (!systemReceiverRegistered) return
        systemReceiverRegistered = false
        runCatching { unregisterReceiver(systemDismissReceiver) }
    }

    private fun expandToFullApp() {
        speechController?.stopSpeaking()
        speechController?.cancelListening()
        val launchMain = {
            startActivity(
                Intent().apply {
                    setClassName(packageName, ZaiComponentNames.MAIN_ACTIVITY)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                },
            )
            dismissCleanly()
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isKeyguardLocked) {
            suppressAutoDismissUntilMs = System.currentTimeMillis() + 15_000L
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        suppressAutoDismissUntilMs = 0L
                        launchMain()
                    }

                    override fun onDismissCancelled() {
                        suppressAutoDismissUntilMs = 0L
                    }

                    override fun onDismissError() {
                        suppressAutoDismissUntilMs = 0L
                        if (!km.isKeyguardLocked) {
                            launchMain()
                        }
                    }
                },
            )
        } else {
            launchMain()
        }
    }

    private fun isDeviceLocked(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true

    private suspend fun requestUnlockForSensitiveTool(reason: String): Boolean = withContext(Dispatchers.Main) {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return@withContext false
        if (!km.isKeyguardLocked) return@withContext true
        if (isFinishing || isDestroyed) return@withContext false

        Toast.makeText(this@ZaiAssistActivity, "「$reason」需要先解锁设备", Toast.LENGTH_SHORT).show()
        val deferred = CompletableDeferred<Boolean>()
        suppressAutoDismissUntilMs = System.currentTimeMillis() + 30_000L
        try {
            km.requestDismissKeyguard(
                this@ZaiAssistActivity,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        if (!deferred.isCompleted) deferred.complete(!km.isKeyguardLocked)
                    }

                    override fun onDismissCancelled() {
                        if (!deferred.isCompleted) deferred.complete(false)
                    }

                    override fun onDismissError() {
                        if (!deferred.isCompleted) deferred.complete(!km.isKeyguardLocked)
                    }
                },
            )
            withTimeoutOrNull(30_000L) { deferred.await() } ?: false
        } catch (_: Throwable) {
            false
        } finally {
            suppressAutoDismissUntilMs = 0L
        }
    }

    private fun prepareOverlaySession(container: AppContainer) {
        val coordinator = container.agentCoordinator
        openedDuringRun = coordinator.isRunning.value
        if (openedDuringRun) {
            val current = coordinator.currentSession()
            overlaySessionId.value = current.id
            val lastUserIdx = current.messages.indexOfLast { it.role == MessageRole.USER }
            overlayStartIndex.value = if (lastUserIdx >= 0) lastUserIdx else 0
            return
        }
        // Never resume a previous screenshot, tool result or another invocation in a fresh sheet.
        val current = coordinator.startNewSession()
        overlaySessionId.value = current.id
        overlayStartIndex.value = 0
    }

    private fun changeAttachment(container: AppContainer, checked: Boolean) {
        if (capturing.value || container.agentCoordinator.isRunning.value) return
        if (checked && isDeviceLocked()) {
            Toast.makeText(this, "解锁后才可附加画面", Toast.LENGTH_SHORT).show()
            return
        }
        // Changing an attachment must preserve the conversation, model, dictation and typed draft.
        attachScreen.value = checked
    }

    private fun startVivoVoice(container: AppContainer): Boolean {
        if (!com.self.zai.phone.LocalDictation.supports(this)) return false
        if (!isResumedState.value || isDeviceLocked() || inputTextState.value.isNotBlank() ||
            container.agentCoordinator.isRunning.value) return true
        val service = com.self.zai.phone.ZaiAccessibilityService.instance
        if (service == null) {
            Toast.makeText(this,"请开启 随行 AI 无障碍后再使用键盘听写",Toast.LENGTH_SHORT).show()
            return true
        }
        speechController?.cancelListening()
        keyboardVoice?.stop()
        keyboardVoice = com.self.zai.phone.LocalDictation(service,this,false, {
            if (editorFocused && isResumedState.value && hasWindowFocus()) inputTextState.value else null
        }) { text ->
            if (!isFinishing && !isDestroyed && isResumedState.value && !isDeviceLocked() &&
                editorFocused && hasWindowFocus() && !container.agentCoordinator.isRunning.value && text.isNotEmpty() && inputTextState.value.trim() == text) {
                androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime())
                dispatchCurrentPrompt(container)
            }
        }.also { it.afterLaunch() }
        return true
    }

    private fun dispatchCurrentPrompt(container: AppContainer) {
        keyboardVoice?.stop()
        keyboardVoice = null
        val text = inputTextState.value.trim()
        if (text.isEmpty()) return
        speechController?.stopSpeaking()
        speechController?.cancelListening()

        val coordinator = container.agentCoordinator
        if (capturing.value || coordinator.isRunning.value) return
        val current = if (openedDuringRun || overlaySessionId.value != coordinator.currentSession().id) {
            openedDuringRun = false
            coordinator.startNewSession()
        } else coordinator.currentSession()
        if (overlaySessionId.value != current.id || overlayStartIndex.value == null) {
            overlaySessionId.value = current.id
            overlayStartIndex.value = current.messages.size
        }

        val withScreen = attachScreen.value
        val locked = isDeviceLocked()
        if (withScreen && locked) {
            Toast.makeText(this, "请先解锁", Toast.LENGTH_SHORT).show()
            return
        }
        val mode = when {
            locked -> AssistantMode.LOCKED_TEXT
            withScreen -> AssistantMode.ASSIST_WITH_SCREEN
            else -> AssistantMode.ASSIST
        }
        val invocation = invokedAtMs.value
        pendingCapture = lifecycleScope.launch {
            capturing.value = withScreen
            try {
                if (withScreen && container.modelSelectionManager.sessionModelOption(current)?.supportsImages != true)
                    error("当前模型不支持图片，请切换到视觉模型")
                val image = if (withScreen) OneShotScreen.capture(this@ZaiAssistActivity) else null
                if (!isResumedState.value || isFinishing || isDestroyed || invokedAtMs.value != invocation ||
                    coordinator.currentSession().id != current.id || attachScreen.value != withScreen ||
                    inputTextState.value.trim() != text || isDeviceLocked() != locked) return@launch
                coordinator.sendUserMessage(rawText = text, mode = mode, screenImage = image).onSuccess {
                    inputTextState.value = ""
                    androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
                        .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
                }.onFailure { err ->
                    Toast.makeText(this@ZaiAssistActivity, err.message ?: "未能发送", Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@ZaiAssistActivity,
                    if (e is IllegalStateException) e.message else "无法附加画面，请稍后重试", Toast.LENGTH_LONG).show()
            } finally {
                capturing.value = false
            }
        }
    }

    private fun dismissCleanly() {
        if (isFinishing || isDestroyed) return
        val bridge = containerOrNull()?.assistantSessionBridge
        bridge?.isOverlayVisible = false
        bridge?.clearScreenContext()
        speechController?.cancelListening()
        speechController?.stopSpeaking()
        visibleState.value = false
        pendingCapture?.cancel()
        finish()
        disableTransitionAnimation()
    }

    private fun disableTransitionAnimation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_FROM_ASSISTANT = "extra_from_assistant"
        const val EXTRA_SHOW_FLAGS = "extra_show_flags"
        private val SYSTEM_DISMISS_REASONS = setOf(
            "homekey",
            "recentapps",
            "dream",
            "lock",
            "globalactions",
        )
    }
}
