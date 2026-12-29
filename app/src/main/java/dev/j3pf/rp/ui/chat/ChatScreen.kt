package dev.j3pf.rp.ui.chat

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.j3pf.rp.R
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.ports.CloseOutcome
import dev.j3pf.rp.data.ports.VoiceErrorCode
import dev.j3pf.rp.data.ports.VoiceInputHost
import dev.j3pf.rp.data.ports.VoiceListener
import dev.j3pf.rp.data.repo.UploadState
import dev.j3pf.rp.platform.AndroidVoiceInputHost
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.HostFileEntry
import dev.j3pf.rp.protocol.HostFileReadResult
import dev.j3pf.rp.protocol.HostMemoryResult
import dev.j3pf.rp.protocol.HostTermInputResult
import dev.j3pf.rp.protocol.HostTermSnapshotResult
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.ui.agents.AgentCloseConfirmationDialog
import dev.j3pf.rp.ui.components.ConnectionBanner
import dev.j3pf.rp.ui.components.ConnectionComposerHint
import dev.j3pf.rp.ui.components.LocalFileLinkHandler
import dev.j3pf.rp.ui.components.ParsedFileLink
import dev.j3pf.rp.ui.components.SyncingBanner
import dev.j3pf.rp.ui.components.rememberActivity
import dev.j3pf.rp.ui.promptsheet.AnswerUi
import dev.j3pf.rp.ui.promptsheet.PromptSheetViewModel
import kotlinx.coroutines.launch
import dev.j3pf.rp.data.ports.BiometricAuthResult as AuthResult

private const val MAX_MEDIA_THUMBNAILS_IN_MEMORY = 48
private const val MAX_MEDIA_THUMBNAIL_CACHE_BYTES = 24L * 1024L * 1024L
private const val INLINE_IMAGE_DECODE_DIM = 720
private const val FULLSCREEN_IMAGE_DECODE_DIM = 2048

internal fun mediaThumbnailCacheKey(
    agentId: String?,
    blobId: String,
): String = "${agentId.orEmpty()}:$blobId"

internal fun estimateThumbnailByteCount(
    width: Int,
    height: Int,
): Long = width.coerceAtLeast(1).toLong() * height.coerceAtLeast(1).toLong() * 4L

internal class MediaThumbnailBudgetTracker(
    private val maxBytes: Long = MAX_MEDIA_THUMBNAIL_CACHE_BYTES,
    private val maxEntries: Int = MAX_MEDIA_THUMBNAILS_IN_MEMORY,
) {
    private val order = ArrayDeque<String>()
    private val byteSizes = HashMap<String, Long>()
    var totalBytes: Long = 0L
        private set

    fun record(
        key: String,
        bytes: Long,
    ): List<String> {
        val safeBytes = bytes.coerceAtLeast(0L)
        val evicted = mutableListOf<String>()
        byteSizes.remove(key)?.let { old ->
            totalBytes = (totalBytes - old).coerceAtLeast(0L)
            order.remove(key)
        }
        if (safeBytes > maxBytes) {
            return evicted
        }
        order.addLast(key)
        byteSizes[key] = safeBytes
        totalBytes += safeBytes
        while (order.size > maxEntries || totalBytes > maxBytes) {
            val oldest = order.removeFirstOrNull() ?: break
            val removedBytes = byteSizes.remove(oldest) ?: 0L
            totalBytes = (totalBytes - removedBytes).coerceAtLeast(0L)
            evicted.add(oldest)
        }
        return evicted
    }

    fun clear() {
        order.clear()
        byteSizes.clear()
        totalBytes = 0L
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatContent(
    ui: ChatUiState,
    modifier: Modifier = Modifier,
    text: String = "",
    onText: (String) -> Unit = {},
    onBack: () -> Unit = {},
    onSend: () -> Unit = {},
    onChoice: (DeliveryChoice) -> Unit = {},
    onWorkingDelivery: (String) -> Unit = {},
    onPicked: (List<Uri>) -> Unit = {},
    onAddAttachmentWithEdit: (Uri, ImageEditSpec) -> Unit = { uri, _ -> onPicked(listOf(uri)) },
    onEditAttachment: (String, ImageEditSpec) -> Unit = { _, _ -> },
    onDiscardCameraUri: (Uri) -> Unit = {},
    decodePreviewBitmap: suspend (Uri, Int, Int) -> Bitmap? = { _, _, _ -> null },
    loadSentBlobBitmap: suspend (String, Int) -> Bitmap? = { _, _ -> null },
    loadChatImageBitmap: suspend (String, Int, String?) -> Bitmap? = { id, maxDim, _ -> loadSentBlobBitmap(id, maxDim) },
    onShareChatImage: ((AttachmentRef) -> Unit)? = null,
    onRemoveAttachment: (String) -> Unit = {},
    onRetryAttachment: (String) -> Unit = {},
    newCameraTarget: () -> Uri = { Uri.EMPTY },
    onAbort: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onLoadOlder: () -> Unit = {},
    onAnswerPrompt: (Prompt, Answer) -> Unit = { _, _ -> },
    onToggleMute: () -> Unit = {},
    onFontScaleChange: (Float) -> Unit = {},
    onFileViewerFontScaleChange: (Float) -> Unit = {},
    onMessageSpacingChange: (String) -> Unit = {},
    onQuit: () -> Unit = {},
    onForget: () -> Unit = {},
    onConfirmForget: (Boolean) -> Unit = {},
    onCancelForget: () -> Unit = {},
    onSwitchToNormal: () -> Unit = {},
    onRetryUserMessage: (UserMsg) -> Unit = {},
    onOpenDiff: () -> Unit = {},
    onDownloadFile: ((String) -> Unit)? = null,
    onExportImageFile: (suspend (String) -> Result<AttachmentRef>)? = null,
    onListFiles: (suspend (String?) -> Result<List<HostFileEntry>>)? = null,
    onReadFile: (suspend (String) -> Result<HostFileReadResult>)? = null,
    onQueryMemory: (suspend (String?, Boolean, Int) -> Result<HostMemoryResult>)? = null,
    onGentleControlLoad: (suspend () -> Result<AgentControlResult>)? = null,
    onGentlePermissionMode: (suspend (String) -> Result<AgentControlResult>)? = null,
    onGentleReviewMode: (suspend (Boolean, String) -> Result<AgentControlResult>)? = null,
    onGentleCancelSubagent: (suspend (String) -> Result<AgentControlResult>)? = null,
    onGentleApplyProfile: (suspend (String, String, String?) -> Result<AgentControlResult>)? = null,
    onGentleClearProfile: (suspend () -> Result<AgentControlResult>)? = null,
    onGentleSwitchSession: (suspend (String) -> Result<AgentControlResult>)? = null,
    onGentleControlAction: (suspend (dev.j3pf.rp.protocol.AgentControlRequest) -> Result<AgentControlResult>)? = null,
    parkedProfileDrafts: Map<String, ParkedProfileDraft> = emptyMap(),
    onParkProfileDraft: ((String, ParsedProfileConfig, kotlinx.serialization.json.JsonObject, ParsedProfileConfig) -> Unit)? = null,
    onMarkProfileDraftStale: ((String, String?) -> Unit)? = null,
    onRebaseProfileDraft: ((String, ParsedProfileConfig, kotlinx.serialization.json.JsonObject) -> Unit)? = null,
    onDiscardProfileDraft: ((String) -> Unit)? = null,
    onLoadAgyArtifacts: (suspend (String) -> Result<dev.j3pf.rp.protocol.HostAgyArtifactsResult>)? = null,
    onGentleUiAction: ((String) -> Unit)? = null,
    onTermSnapshot: (suspend (String, String?, String?) -> Result<HostTermSnapshotResult>)? = null,
    onTermInput: (suspend (String, String?, String?, List<String>?) -> Result<HostTermInputResult>)? = null,
    onClearTermUnlock: () -> Unit = {},
    onOpenDevPort: ((Int) -> Unit)? = null,
    onCleanWorktree: (() -> Unit)? = null,
    onSendTerminalCommand: ((String) -> Unit)? = null,
    onSwitchAgent: (String) -> Unit = {},
    onOpenPrompt: ((String) -> Unit)? = null,
    onMultitaskGroupingChange: (String) -> Unit = {},
    onUpdatePromptSnippets: ((List<String>) -> Unit)? = null,
    onEditQueuedMessage: ((Int, String, (String) -> Unit) -> Unit)? = null,
    onSendQueuedNow: ((Int) -> Unit)? = null,
    onRemoveQueuedMessage: ((Int) -> Unit)? = null,
    onFlushQueued: (() -> Unit)? = null,
    showBackButton: Boolean = true,
    busyPromptId: String? = null,
    listState: androidx.compose.foundation.lazy.LazyListState =
        androidx.compose.foundation.lazy
            .rememberLazyListState(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    voiceInputHost: VoiceInputHost? = null,
    isVoiceInputAvailable: Boolean = false,
    requiresAuthForSend: Boolean = false,
    expiredQuickTunnel: Boolean = false,
    onRepair: (() -> Unit)? = null,
) {
    val agent = ui.agent
    val working = ui.isEffectivelyWorking()
    var showInfo by remember { mutableStateOf(false) }
    var showMultitaskSwitcher by remember(agent?.agentId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchMatchCount by remember { mutableStateOf(0) }
    var activeSearchMatchIndex by remember { mutableStateOf(0) }
    var hideToolCalls by rememberSaveable { mutableStateOf(false) }
    var showQuickShortcuts by rememberSaveable { mutableStateOf(false) }
    var showFileBrowser by remember { mutableStateOf(false) }
    var openedFileLink by remember(agent?.agentId) { mutableStateOf<ParsedFileLink?>(null) }
    var showMemoryBrowser by remember(agent?.agentId) { mutableStateOf(false) }
    var showGentleControl by remember(agent?.agentId) { mutableStateOf(false) }
    var focusGentleProfiles by remember(agent?.agentId) { mutableStateOf(false) }
    var showProfileQuickSwitch by remember(agent?.agentId) { mutableStateOf(false) }
    var activeProfileName by remember(agent?.agentId) { mutableStateOf<String?>(null) }
    var showAgyControl by remember(agent?.agentId) { mutableStateOf(false) }
    var showModelPicker by remember(agent?.agentId) { mutableStateOf(false) }
    var showPromptSnippets by remember(agent?.agentId) { mutableStateOf(false) }
    var showLiveTerminal by remember(agent?.agentId) { mutableStateOf(false) }
    val liveTerminalTarget = remember(agent) { resolveLiveTerminalTarget(agent) }
    var fileSuggestions by remember { mutableStateOf<List<HostFileEntry>>(emptyList()) }
    var handsFreeVoice by rememberSaveable(agent?.agentId) { mutableStateOf(false) }
    var handsFreeSpeechRate by rememberSaveable(agent?.agentId) { mutableFloatStateOf(1.0f) }
    var handsFreeAutoSend by rememberSaveable(agent?.agentId) { mutableStateOf(false) }
    var voiceBufferEnabled by rememberSaveable(agent?.agentId) { mutableStateOf(false) }
    var voiceBufferDraft by rememberSaveable(agent?.agentId) { mutableStateOf("") }
    var pendingAutoSendText by remember(agent?.agentId) { mutableStateOf<String?>(null) }
    var autoSendCountdownSec by remember(agent?.agentId) { mutableStateOf<Int?>(null) }
    var autoListenSignal by remember { mutableIntStateOf(0) }
    var requestVoiceDictateSignal by remember { mutableIntStateOf(0) }
    val ttsSpeaker = rememberPlatformTtsSpeaker()
    val isSpeaking by ttsSpeaker.isSpeaking.collectAsState()
    val latestText by rememberUpdatedState(text)
    val latestCanSend by rememberUpdatedState(ui.canSend)
    val latestOnSend by rememberUpdatedState(onSend)

    LaunchedEffect(pendingAutoSendText, handsFreeVoice, handsFreeAutoSend, ui.readOnly, requiresAuthForSend) {
        val target = pendingAutoSendText
        if (
            target == null ||
            !shouldAutoSendVoiceTranscript(
                transcript = target,
                handsFreeEnabled = handsFreeVoice,
                autoSendEnabled = handsFreeAutoSend,
                readOnly = ui.readOnly,
                requiresAuth = requiresAuthForSend,
            )
        ) {
            autoSendCountdownSec = null
            pendingAutoSendText = null
            return@LaunchedEffect
        }
        autoSendCountdownSec = 2
        kotlinx.coroutines.delay(1_000)
        autoSendCountdownSec = 1
        kotlinx.coroutines.delay(1_000)
        autoSendCountdownSec = null
        pendingAutoSendText = null
        if (
            latestText == target &&
            latestCanSend &&
            shouldAutoSendVoiceTranscript(
                transcript = target,
                handsFreeEnabled = handsFreeVoice,
                autoSendEnabled = handsFreeAutoSend,
                readOnly = ui.readOnly,
                requiresAuth = requiresAuthForSend,
            )
        ) {
            ttsSpeaker.stop()
            latestOnSend()
        }
    }

    HandsFreeVoiceEffect(
        agentId = agent?.agentId,
        enabled = handsFreeVoice,
        working = working,
        items = ui.chat.items,
        speaker = ttsSpeaker,
        speechRate = handsFreeSpeechRate,
        onSpeechFinished = {
            if (handsFreeVoice && !ui.readOnly && isVoiceInputAvailable) {
                autoListenSignal++
            }
        },
    )
    val atMentionQuery = remember(text) { extractAtMentionQuery(text) }
    LaunchedEffect(atMentionQuery, ui.agent?.online, ui.agent?.redacted, onListFiles) {
        if (atMentionQuery == null || onListFiles == null || ui.agent?.online != true || ui.agent.redacted) {
            fileSuggestions = emptyList()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(150)
        fileSuggestions = onListFiles(atMentionQuery.ifEmpty { null }).getOrDefault(emptyList())
    }
    var viewingSentBlob by remember { mutableStateOf<AttachmentRef?>(null) }
    var viewingImageFilePath by remember(agent?.agentId) { mutableStateOf<String?>(null) }
    val appContext = LocalContext.current.applicationContext
    val mediaScope = rememberCoroutineScope()
    val mediaThumbnailCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val mediaThumbnailTracker = remember { MediaThumbnailBudgetTracker() }
    val mediaInFlight = remember { mutableSetOf<String>() }
    DisposableEffect(appContext) {
        val trimCallbacks =
            object : ComponentCallbacks2 {
                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Deprecated("Deprecated in Java")
                override fun onLowMemory() {
                    mediaThumbnailCache.clear()
                    mediaThumbnailTracker.clear()
                }

                override fun onTrimMemory(level: Int) {
                    @Suppress("DEPRECATION")
                    val shouldTrim =
                        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                    if (shouldTrim) {
                        mediaThumbnailCache.clear()
                        mediaThumbnailTracker.clear()
                    }
                }
            }
        appContext.registerComponentCallbacks(trimCallbacks)
        onDispose {
            appContext.unregisterComponentCallbacks(trimCallbacks)
            mediaThumbnailCache.clear()
            mediaThumbnailTracker.clear()
            mediaInFlight.clear()
        }
    }
    val currentAgentId = agent?.agentId
    val requestBlobThumbnail: (String, String?) -> Unit =
        remember(loadChatImageBitmap, currentAgentId) {
            { blobId, sha256 ->
                val cacheKey = mediaThumbnailCacheKey(currentAgentId, blobId)
                if (cacheKey !in mediaThumbnailCache && mediaInFlight.add(cacheKey)) {
                    mediaScope.launch {
                        try {
                            val bmp = loadChatImageBitmap(blobId, INLINE_IMAGE_DECODE_DIM, sha256)
                            if (bmp != null) {
                                val bytes =
                                    bmp.allocationByteCount
                                        .toLong()
                                        .coerceAtLeast(estimateThumbnailByteCount(bmp.width, bmp.height))
                                val evicted = mediaThumbnailTracker.record(cacheKey, bytes)
                                evicted.forEach { mediaThumbnailCache.remove(it) }
                                if (bytes <= MAX_MEDIA_THUMBNAIL_CACHE_BYTES) {
                                    mediaThumbnailCache[cacheKey] = bmp.asImageBitmap()
                                }
                            }
                        } finally {
                            mediaInFlight.remove(cacheKey)
                        }
                    }
                }
            }
        }

    Scaffold(
        contentWindowInsets =
            androidx.compose.foundation.layout
                .WindowInsets(0, 0, 0, 0),
        topBar = {
            ChatTopBar(
                state =
                    ChatTopBarState(
                        agent = agent,
                        sessionName = ui.chat.sessionName,
                        model = ui.chat.model,
                        thinkingLevel = ui.chat.thinkingLevel,
                        working = working,
                        diffFileCount = ui.diffResult?.files?.size ?: 0,
                        chatFontScale = ui.chatFontScale,
                        chatMessageSpacing = ui.chatMessageSpacing,
                        muted = ui.muted,
                        readOnly = ui.readOnly,
                        searchQuery = searchQuery,
                        searchMatchCount = searchMatchCount,
                        activeSearchMatchIndex = activeSearchMatchIndex,
                        hideToolCalls = hideToolCalls,
                        otherActiveAgents = ui.otherActiveAgents,
                        showQuickShortcuts = showQuickShortcuts,
                        showBackButton = showBackButton,
                        handsFreeVoice = handsFreeVoice,
                        isSpeaking = isSpeaking,
                        activeProfileName = activeProfileName,
                    ),
                actions =
                    ChatTopBarActions(
                        onBack = onBack,
                        onOpenDiff = onOpenDiff,
                        onFontScaleChange = onFontScaleChange,
                        onMessageSpacingChange = onMessageSpacingChange,
                        onInfo = { showInfo = true },
                        onToggleMute = onToggleMute,
                        onQuit = onQuit,
                        onForget = onForget,
                        onSearchQueryChange = {
                            searchQuery = it
                            activeSearchMatchIndex = 0
                        },
                        onPrevSearchMatch = {
                            if (searchMatchCount > 0) {
                                activeSearchMatchIndex = (activeSearchMatchIndex + 1) % searchMatchCount
                            }
                        },
                        onNextSearchMatch = {
                            if (searchMatchCount > 0) {
                                activeSearchMatchIndex = (activeSearchMatchIndex - 1 + searchMatchCount) % searchMatchCount
                            }
                        },
                        onToggleHideToolCalls = { hideToolCalls = !hideToolCalls },
                        onSendTerminalCommand = onSendTerminalCommand,
                        onSwitchAgent = onSwitchAgent,
                        onToggleQuickShortcuts = { showQuickShortcuts = !showQuickShortcuts },
                        onOpenMultitaskSwitcher =
                            if (ui.allAgents.isNotEmpty()) {
                                { showMultitaskSwitcher = true }
                            } else {
                                null
                            },
                        onDownloadFile = onDownloadFile,
                        onBrowseFiles = if (onListFiles != null && onReadFile != null) ({ showFileBrowser = true }) else null,
                        onBrowseMemory = if (onQueryMemory != null) ({ showMemoryBrowser = true }) else null,
                        onOpenGentleControl =
                            if (
                                onGentleControlLoad != null &&
                                onGentlePermissionMode != null &&
                                onGentleReviewMode != null &&
                                onGentleCancelSubagent != null &&
                                onGentleApplyProfile != null &&
                                onGentleClearProfile != null &&
                                onGentleSwitchSession != null
                            ) {
                                {
                                    focusGentleProfiles = false
                                    showGentleControl = true
                                }
                            } else {
                                null
                            },
                        onOpenProfileQuickSwitch =
                            if (
                                !ui.readOnly &&
                                onGentleControlAction != null &&
                                onGentleApplyProfile != null &&
                                supportsGentleControl(agent)
                            ) {
                                { showProfileQuickSwitch = true }
                            } else {
                                null
                            },
                        onOpenModelPicker =
                            if (!ui.readOnly && onGentleControlAction != null && supportsModelPicker(agent)) {
                                { showModelPicker = true }
                            } else {
                                null
                            },
                        onOpenAgyControl =
                            if (!ui.readOnly && onGentleControlAction != null && supportsAgyControl(agent)) {
                                { showAgyControl = true }
                            } else {
                                null
                            },
                        onToggleHandsFreeVoice =
                            if (ttsSpeaker.isAvailable) {
                                {
                                    handsFreeVoice = !handsFreeVoice
                                    if (!handsFreeVoice) {
                                        pendingAutoSendText = null
                                        autoSendCountdownSec = null
                                        ttsSpeaker.stop()
                                    }
                                }
                            } else {
                                null
                            },
                        onStopSpeaking = { ttsSpeaker.stop() },
                        onOpenLiveTerminal =
                            if (!ui.readOnly && liveTerminalTarget != null && onTermSnapshot != null && onTermInput != null) {
                                { showLiveTerminal = true }
                            } else {
                                null
                            },
                        onOpenDevPort = onOpenDevPort,
                        onCleanWorktree = onCleanWorktree,
                    ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = modifier.imePadding(),
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (handsFreeVoice) {
                HandsFreeControlBar(
                    speechRate = handsFreeSpeechRate,
                    onCycleSpeechRate = { handsFreeSpeechRate = nextHandsFreeSpeechRate(handsFreeSpeechRate) },
                    isSpeaking = isSpeaking,
                    onStopSpeaking = { ttsSpeaker.stop() },
                    autoSendSupported = isVoiceInputAvailable && !ui.readOnly,
                    autoSendEnabled = handsFreeAutoSend,
                    onToggleAutoSend = {
                        handsFreeAutoSend = !handsFreeAutoSend
                        if (handsFreeAutoSend) {
                            voiceBufferEnabled = false
                        } else {
                            pendingAutoSendText = null
                            autoSendCountdownSec = null
                        }
                    },
                    autoSendCountdownSec = autoSendCountdownSec,
                    onCancelAutoSend = {
                        pendingAutoSendText = null
                        autoSendCountdownSec = null
                    },
                    voiceBufferEnabled = voiceBufferEnabled,
                    onToggleVoiceBuffer = {
                        voiceBufferEnabled = !voiceBufferEnabled
                        if (voiceBufferEnabled) {
                            handsFreeAutoSend = false
                            pendingAutoSendText = null
                            autoSendCountdownSec = null
                        }
                    },
                    voiceBufferDraft = voiceBufferDraft,
                    onVoiceBufferDraftChange = { voiceBufferDraft = it },
                    onDictateMoreVoiceBuffer = {
                        pendingAutoSendText = null
                        autoSendCountdownSec = null
                        ttsSpeaker.stop()
                        requestVoiceDictateSignal++
                    },
                    onClearVoiceBuffer = { voiceBufferDraft = "" },
                    onSendVoiceBuffer = {
                        val prepared = cleanVoiceDraftText(voiceBufferDraft)
                        if (prepared.isNotEmpty()) {
                            voiceBufferDraft = ""
                            onText(prepared)
                            ttsSpeaker.stop()
                            onSend()
                        }
                    },
                )
            }
            ConnectionBanner(
                state = ui.conn,
                expiredQuickTunnel = expiredQuickTunnel,
                onRepair = onRepair,
                onRetry = onRefresh,
            )
            SyncingBanner(
                syncing = ui.switchingSession || (ui.conn == ConnState.Connected && ui.syncingHistory && ui.chat.items.isNotEmpty()),
                text = if (ui.switchingSession) "Cargando conversación…" else "Sincronizando mensajes…",
                delayMs = if (ui.switchingSession) 0L else 220L,
            )
            ui.chat.terminalWait?.let { w ->
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Esperando en la terminal (diálogo no remoto)" + (w.title?.let { ": $it" } ?: ""),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (ui.isAuto) {
                AutoDeliveryBanner()
            }
            if (ui.interactiveUnavailable) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("En Auto este mensaje no autoriza acciones", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onSwitchToNormal) { Text("Pasar a Normal") }
                    }
                }
            }
            if (ui.chat.todos.isNotEmpty()) {
                TodoBanner(todos = ui.chat.todos)
            }

            PullToRefreshBox(
                isRefreshing = ui.refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f),
            ) {
                val gentleUiActionHandler: ((String) -> Unit)? =
                    if (!ui.readOnly && agent?.online == true && onGentleUiAction != null) {
                        onGentleUiAction
                    } else {
                        null
                    }
                val fileLinkHandler: ((ParsedFileLink) -> Unit)? =
                    if (onReadFile != null || onExportImageFile != null) {
                        { link ->
                            if (isPreviewableImagePath(link.path) && onExportImageFile != null) {
                                viewingImageFilePath = link.path
                            } else if (onReadFile != null) {
                                openedFileLink = link
                            }
                        }
                    } else {
                        null
                    }
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalGentleUiActionHandler provides gentleUiActionHandler,
                    LocalFileLinkHandler provides fileLinkHandler,
                ) {
                    MessageList(
                        ui = ui,
                        modifier = Modifier.fillMaxSize(),
                        busyPromptId = busyPromptId,
                        searchQuery = searchQuery,
                        activeSearchMatchIndex = activeSearchMatchIndex,
                        onSearchMatchCountChanged = { count ->
                            searchMatchCount = count
                            if (count == 0) {
                                activeSearchMatchIndex = 0
                            } else if (activeSearchMatchIndex >= count) {
                                activeSearchMatchIndex = count - 1
                            }
                        },
                        hideToolCalls = hideToolCalls,
                        onAnswerPrompt = onAnswerPrompt,
                        onRetryUserMessage = onRetryUserMessage,
                        listState = listState,
                        resolveAttachmentThumbnail = { blobId ->
                            mediaThumbnailCache[mediaThumbnailCacheKey(agent?.agentId, blobId)]
                        },
                        onOpenAttachmentImage = { ref -> viewingSentBlob = ref },
                        onRequestBlobThumbnail = requestBlobThumbnail,
                        onLoadOlder = onLoadOlder,
                    )
                }
            }

            if (ui.readOnly) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.archived_read_only),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                ConnectionComposerHint(
                    state = ui.conn,
                    expiredQuickTunnel = expiredQuickTunnel,
                )
                Composer(
                    ui = ui,
                    working = working,
                    text = text,
                    onText = { updated ->
                        pendingAutoSendText = null
                        autoSendCountdownSec = null
                        onText(updated)
                    },
                    onChoice = onChoice,
                    onWorkingDelivery = onWorkingDelivery,
                    onPicked = onPicked,
                    onAddAttachmentWithEdit = onAddAttachmentWithEdit,
                    onEditAttachment = onEditAttachment,
                    onDiscardCameraUri = onDiscardCameraUri,
                    decodePreviewBitmap = decodePreviewBitmap,
                    onRemoveAttachment = onRemoveAttachment,
                    onRetryAttachment = onRetryAttachment,
                    newCameraTarget = newCameraTarget,
                    onSend = {
                        pendingAutoSendText = null
                        autoSendCountdownSec = null
                        ttsSpeaker.stop()
                        onSend()
                    },
                    onAbort = onAbort,
                    showShortcuts = showQuickShortcuts,
                    onDismissShortcuts = { showQuickShortcuts = false },
                    onToggleShortcuts = { showQuickShortcuts = !showQuickShortcuts },
                    onOpenPromptSnippets = if (onUpdatePromptSnippets != null) ({ showPromptSnippets = true }) else null,
                    onEditQueuedMessage =
                        onEditQueuedMessage?.let { edit ->
                            { idx -> edit(idx, text, onText) }
                        },
                    onSendQueuedNow = onSendQueuedNow,
                    onRemoveQueuedMessage = onRemoveQueuedMessage,
                    onSendTerminalCommand = onSendTerminalCommand,
                    voiceInputHost = voiceInputHost,
                    isVoiceInputAvailable = isVoiceInputAvailable,
                    fileSuggestions = fileSuggestions,
                    onSelectFileSuggestion = { path ->
                        pendingAutoSendText = null
                        autoSendCountdownSec = null
                        onText(applyAtMention(text, path))
                        fileSuggestions = emptyList()
                    },
                    autoListenSignal = autoListenSignal,
                    requestVoiceDictateSignal = requestVoiceDictateSignal,
                    onVoiceInteraction = {
                        pendingAutoSendText = null
                        autoSendCountdownSec = null
                        ttsSpeaker.stop()
                    },
                    onVoiceFinalResult = { combined ->
                        if (handsFreeVoice && voiceBufferEnabled && !ui.readOnly) {
                            voiceBufferDraft = appendVoiceDraftFragment(voiceBufferDraft, combined)
                            onText("")
                        } else if (
                            shouldAutoSendVoiceTranscript(
                                transcript = combined,
                                handsFreeEnabled = handsFreeVoice,
                                autoSendEnabled = handsFreeAutoSend,
                                readOnly = ui.readOnly,
                                requiresAuth = requiresAuthForSend,
                            )
                        ) {
                            pendingAutoSendText = combined
                        }
                    },
                    onVoiceError = { message ->
                        mediaScope.launch { snackbarHostState.showSnackbar(message) }
                    },
                )
            }
        }
    }

    val activeSentBlob = viewingSentBlob
    if (activeSentBlob != null) {
        val loadedSent by produceState<Pair<Boolean, ImageBitmap?>>(
            initialValue = true to null,
            key1 = activeSentBlob.blobId,
        ) {
            value = true to null
            val decoded = loadChatImageBitmap(activeSentBlob.blobId, FULLSCREEN_IMAGE_DECODE_DIM, activeSentBlob.sha256)?.asImageBitmap()
            value = false to decoded
        }
        ImagePreviewCropDialog(
            image = loadedSent.second,
            loading = loadedSent.first,
            error = if (!loadedSent.first && loadedSent.second == null) "No se pudo cargar la imagen" else null,
            isNewAttachment = false,
            canCrop = false,
            onShare = onShareChatImage?.let { share -> { share(activeSentBlob) } },
            onDismiss = { viewingSentBlob = null },
            onConfirm = { viewingSentBlob = null },
        )
    }

    if (showLiveTerminal && liveTerminalTarget != null && onTermSnapshot != null && onTermInput != null) {
        LiveTerminalSheet(
            paneId = liveTerminalTarget.paneId,
            onSnapshot = { etag -> onTermSnapshot(liveTerminalTarget.paneId, liveTerminalTarget.backend, etag) },
            onInput = { inputText, keys -> onTermInput(liveTerminalTarget.paneId, liveTerminalTarget.backend, inputText, keys) },
            onDismiss = {
                onClearTermUnlock()
                showLiveTerminal = false
            },
            onClearUnlock = onClearTermUnlock,
            connected = ui.conn == ConnState.Connected,
        )
    }

    if (showFileBrowser && onListFiles != null && onReadFile != null) {
        FileBrowserSheet(
            cwd = agent?.cwd.orEmpty(),
            onListFiles = onListFiles,
            onReadFile = onReadFile,
            onMentionFile = { path -> onText(applyAtMention(text, path)) },
            onDownloadFile = onDownloadFile,
            onOpenImageFile = if (onExportImageFile != null) ({ path -> viewingImageFilePath = path }) else null,
            fontScale = ui.fileViewerFontScale,
            onFontScaleChange = onFileViewerFontScaleChange,
            onDismiss = { showFileBrowser = false },
        )
    }

    LaunchedEffect(ui.agent?.status, ui.agent?.online, ui.queuedMessages.size, ui.sending, ui.switchingSession, requiresAuthForSend) {
        if (
            !requiresAuthForSend &&
            !ui.switchingSession &&
            ui.queuedMessages.isNotEmpty() &&
            !ui.sending &&
            ui.agent?.online == true &&
            ui.agent.status != "working" &&
            ui.agent.status != "compacting"
        ) {
            onFlushQueued?.invoke()
        }
    }

    val activeFileLink = openedFileLink
    if (activeFileLink != null && onReadFile != null) {
        FileViewerSheet(
            initialLink = activeFileLink,
            onReadFile = onReadFile,
            onMentionFile = if (!ui.readOnly) ({ path -> onText(applyAtMention(text, path)) }) else null,
            onDownloadFile = onDownloadFile,
            onOpenImageFile = if (onExportImageFile != null) ({ path -> viewingImageFilePath = path }) else null,
            fontScale = ui.fileViewerFontScale,
            onFontScaleChange = onFileViewerFontScaleChange,
            onDismiss = { openedFileLink = null },
        )
    }

    val activeImageFilePath = viewingImageFilePath
    if (activeImageFilePath != null && onExportImageFile != null) {
        val loadedFileImg by produceState<Triple<Boolean, ImageBitmap?, Pair<AttachmentRef?, String?>>>(
            initialValue = Triple(true, null, null to null),
            key1 = activeImageFilePath,
        ) {
            value = Triple(true, null, null to null)
            val exported = onExportImageFile(activeImageFilePath)
            val ref = exported.getOrNull()
            if (ref == null) {
                value = Triple(false, null, null to (exported.exceptionOrNull()?.message ?: "No se pudo cargar la imagen"))
                return@produceState
            }
            val decoded = loadChatImageBitmap(ref.blobId, FULLSCREEN_IMAGE_DECODE_DIM, ref.sha256)?.asImageBitmap()
            value =
                if (decoded != null) {
                    Triple(false, decoded, ref to null)
                } else {
                    Triple(false, null, ref to "No se pudo decodificar la imagen")
                }
        }
        val exportedRef = loadedFileImg.third.first
        ImagePreviewCropDialog(
            image = loadedFileImg.second,
            loading = loadedFileImg.first,
            error = loadedFileImg.third.second,
            isNewAttachment = false,
            canCrop = false,
            onShare =
                if (exportedRef != null && onShareChatImage != null) {
                    { onShareChatImage(exportedRef) }
                } else {
                    null
                },
            onDismiss = { viewingImageFilePath = null },
            onConfirm = { viewingImageFilePath = null },
        )
    }

    if (showMemoryBrowser && onQueryMemory != null) {
        MemoryBrowserSheet(
            cwd = agent?.cwd.orEmpty(),
            onQueryMemory = onQueryMemory,
            onCiteInChat = { obs ->
                val citation =
                    buildString {
                        append("[Memoria #${obs.id}")
                        obs.topicKey?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                        append("] ${obs.title}\n${obs.content}")
                    }
                val next = if (text.isBlank()) citation else "$text\n\n$citation"
                onText(next)
                showMemoryBrowser = false
            },
            onDismiss = { showMemoryBrowser = false },
        )
    }

    if (
        showGentleControl &&
        onGentleControlLoad != null &&
        onGentlePermissionMode != null &&
        onGentleReviewMode != null &&
        onGentleCancelSubagent != null &&
        onGentleApplyProfile != null &&
        onGentleClearProfile != null &&
        onGentleSwitchSession != null
    ) {
        GentleControlSheet(
            onLoadState = onGentleControlLoad,
            onSetPermissionMode = onGentlePermissionMode,
            onSetReviewMode = onGentleReviewMode,
            onCancelSubagent = onGentleCancelSubagent,
            onApplyProfile = onGentleApplyProfile,
            onClearProfile = onGentleClearProfile,
            onSwitchSession = onGentleSwitchSession,
            onControlAction = onGentleControlAction,
            parkedProfileDrafts = parkedProfileDrafts,
            onParkProfileDraft = onParkProfileDraft,
            onMarkProfileDraftStale = onMarkProfileDraftStale,
            onRebaseProfileDraft = onRebaseProfileDraft,
            onDiscardProfileDraft = onDiscardProfileDraft,
            onProfileChanged = { activeProfileName = it },
            initialFocusProfiles = focusGentleProfiles,
            onDismiss = {
                showGentleControl = false
                focusGentleProfiles = false
            },
        )
    }

    if (
        showProfileQuickSwitch &&
        agent != null &&
        onGentleControlAction != null &&
        onGentleApplyProfile != null
    ) {
        ProfileQuickSwitchSheet(
            onLoadEditor = {
                onGentleControlAction(
                    dev.j3pf.rp.protocol.AgentControlRequest(
                        agentId = agent.agentId,
                        action = "get_profile_editor",
                    ),
                )
            },
            onLoadFallbackState = onGentleControlLoad,
            onApplyProfileSession = { profile, confirmation ->
                onGentleApplyProfile(profile, "session", confirmation)
            },
            unsavedProfileNames = parkedProfileDrafts.keys,
            onProfileApplied = { activeProfileName = it },
            onOpenFullEditor = {
                showProfileQuickSwitch = false
                focusGentleProfiles = true
                showGentleControl = true
            },
            onDismiss = { showProfileQuickSwitch = false },
        )
    }

    if (showAgyControl && agent != null && onGentleControlAction != null) {
        AgyControlSheet(
            agent = agent,
            onControlAction = onGentleControlAction,
            onLoadArtifacts = onLoadAgyArtifacts,
            onOpenArtifactPath = { art ->
                showAgyControl = false
                if (art.kind == "image" && onExportImageFile != null) {
                    viewingImageFilePath = art.path
                } else if (onReadFile != null) {
                    openedFileLink = ParsedFileLink(path = art.path)
                }
            },
            onDismiss = { showAgyControl = false },
        )
    }

    if (showModelPicker && agent != null && onGentleControlAction != null) {
        ModelPickerSheet(
            onLoadModels = {
                onGentleControlAction(
                    dev.j3pf.rp.protocol.AgentControlRequest(
                        agentId = agent.agentId,
                        action = "list_models",
                    ),
                )
            },
            onSelectModel = { provider, modelId ->
                onGentleControlAction(
                    dev.j3pf.rp.protocol.AgentControlRequest(
                        agentId = agent.agentId,
                        action = "set_model",
                        provider = provider,
                        modelId = modelId,
                    ),
                )
            },
            currentModelLabel = ui.chat.model ?: agent.model?.label,
            onDismiss = { showModelPicker = false },
        )
    }

    if (showPromptSnippets && onUpdatePromptSnippets != null) {
        PromptSnippetsSheet(
            snippets = ui.promptSnippets,
            onSelectSnippet = { snippet ->
                val next = if (text.isBlank()) snippet else "$text\n$snippet"
                onText(next)
            },
            onUpdateSnippets = onUpdatePromptSnippets,
            onDismiss = { showPromptSnippets = false },
        )
    }

    if (showInfo && agent != null) {
        InfoDialog(
            agent = agent,
            liveModel = ui.chat.model,
            liveThinking = ui.chat.thinkingLevel,
            onDismiss = { showInfo = false },
        )
    }
    if (showMultitaskSwitcher) {
        MultitaskSwitcherOverlay(
            agents = ui.allAgents,
            currentAgentId = agent?.agentId.orEmpty(),
            openPromptsByAgent = ui.openPromptsByAgent,
            groupingMode = MultitaskGroupingMode.fromId(ui.multitaskGrouping),
            onGroupingModeChange = { onMultitaskGroupingChange(it.id) },
            onSelectAgent = onSwitchAgent,
            onOpenPrompt = onOpenPrompt,
            pinnedAgentIds = ui.pinnedAgentIds,
            doneUnseenAgentIds = ui.doneUnseenAgentIds,
            onDismiss = { showMultitaskSwitcher = false },
        )
    }
    if (ui.showForgetConfirmation) {
        AgentCloseConfirmationDialog(
            isWorktree = dev.j3pf.rp.protocol.isManagedWorktreePath(agent?.cwd),
            onConfirm = onConfirmForget,
            onDismiss = onCancelForget,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onSwitchAgent: (String) -> Unit = {},
    onOpenPrompt: ((String) -> Unit)? = null,
    readOnly: Boolean = false,
    showBackButton: Boolean = true,
    expiredQuickTunnel: Boolean = false,
    onRepair: (() -> Unit)? = null,
    vm: ChatViewModel = hiltViewModel(),
    promptVm: PromptSheetViewModel = hiltViewModel(),
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val archivedNotice = stringResource(R.string.archived_fallback_notice)
    val promptStatus by promptVm.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val activity = rememberActivity()
    val applicationContext = LocalContext.current.applicationContext
    val voiceInputHost =
        remember(applicationContext) {
            EntryPointAccessors
                .fromApplication(applicationContext, ChatVoiceInputEntryPoint::class.java)
                .voiceInputHost()
        }
    val persistedDraft by vm.draft.collectAsStateWithLifecycle()
    var text by rememberSaveable(vm.agentId) { mutableStateOf(persistedDraft) }
    LaunchedEffect(persistedDraft) {
        if (persistedDraft != text) {
            text = persistedDraft
        }
    }
    var busyPrompt by remember { mutableStateOf<String?>(null) }
    var authenticatingSend by remember { mutableStateOf(false) }
    val parkedProfileDrafts by vm.parkedProfileDrafts.collectAsStateWithLifecycle()

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    LaunchedEffect(promptStatus) {
        when (val status = promptStatus) {
            AnswerUi.AlreadyResolved -> {
                snackbar.showSnackbar("Ya respondido en otro lugar")
                promptVm.reset()
                busyPrompt = null
            }

            AnswerUi.Done, is AnswerUi.Queued -> {
                promptVm.reset()
                busyPrompt = null
            }

            is AnswerUi.Error -> {
                snackbar.showSnackbar(status.message)
                promptVm.reset()
                busyPrompt = null
            }

            else -> {}
        }
    }

    val handleDownloadFile: (String) -> Unit = { filePath ->
        vm.downloadHostFile(filePath) { uri, mime, name ->
            val ctx = activity ?: applicationContext
            val viewIntent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime.ifBlank { "*/*" })
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            val opened = runCatching { ctx.startActivity(viewIntent) }.isSuccess
            if (!opened) {
                val shareIntent =
                    Intent(Intent.ACTION_SEND).apply {
                        type = mime.ifBlank { "*/*" }
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TITLE, name)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                val chooser =
                    Intent.createChooser(shareIntent, "Abrir o compartir $name").apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                runCatching { ctx.startActivity(chooser) }
                    .onFailure { scope.launch { snackbar.showSnackbar("Archivo descargado: $name") } }
            }
        }
    }

    ChatContent(
        ui = ui.copy(readOnly = readOnly),
        text = text,
        onText = {
            text = it
            vm.setDraft(it)
        },
        onBack = onBack,
        onSend = {
            fun dispatchSend(bodyText: String) {
                vm.send(
                    text = bodyText,
                    onSent = {
                        if (text == bodyText) {
                            text = ""
                        }
                    },
                    onRestoreDraft = { restored ->
                        if (text.isBlank()) {
                            text = restored
                        }
                    },
                )
            }
            if (!vm.needsAuth()) {
                dispatchSend(text)
            } else if (!authenticatingSend && !ui.sending) {
                authenticatingSend = true
                scope.launch {
                    try {
                        if (activity == null) return@launch
                        when (vm.gate.authenticate("Enviar como tecleado", "Este mensaje autoriza acciones en modo Auto")) {
                            AuthResult.OK -> dispatchSend(text)

                            AuthResult.UNAVAILABLE -> {
                                snackbar.showSnackbar("Configura un bloqueo de pantalla para enviar como tecleado")
                            }

                            AuthResult.FAILED -> {
                                snackbar.showSnackbar("Desbloqueo cancelado")
                            }
                        }
                    } finally {
                        authenticatingSend = false
                    }
                }
            }
        },
        onChoice = vm::setChoice,
        onWorkingDelivery = vm::setWorkingDelivery,
        onPicked = vm::addAttachments,
        onAddAttachmentWithEdit = vm::addAttachmentWithEdit,
        onEditAttachment = vm::editAttachment,
        onDiscardCameraUri = vm::discardTempCameraUri,
        decodePreviewBitmap = vm::decodePreviewBitmap,
        loadSentBlobBitmap = vm::loadSentBlobBitmap,
        loadChatImageBitmap = vm::loadChatImageBitmap,
        onShareChatImage = { ref ->
            scope.launch {
                val uri = vm.shareChatImage(ref.blobId, ref.name, ref.sha256)
                if (uri == null) {
                    snackbar.showSnackbar("No se pudo preparar la imagen para compartir")
                    return@launch
                }
                val ctx = activity ?: applicationContext
                val shareIntent =
                    Intent(Intent.ACTION_SEND).apply {
                        type = ref.mime.ifBlank { "image/*" }
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TITLE, ref.name)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                val chooser =
                    Intent.createChooser(shareIntent, "Compartir ${ref.name}").apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                runCatching { ctx.startActivity(chooser) }
                    .onFailure { snackbar.showSnackbar("No se pudo abrir el selector para compartir") }
            }
        },
        onRemoveAttachment = vm::removeAttachment,
        onRetryAttachment = vm::retryAttachment,
        newCameraTarget = vm::newCameraTarget,
        onAbort = vm::abort,
        onRefresh = vm::refresh,
        onLoadOlder = vm::loadOlder,
        onAnswerPrompt = { p, answer ->
            scope.launch {
                if (promptVm.requiresAuth(p)) {
                    if (activity == null) {
                        snackbar.showSnackbar("No se pudo verificar tu identidad")
                        return@launch
                    }
                    val r = promptVm.gate.authenticate("Confirma tu identidad", p.title.take(80))
                    if (r != AuthResult.OK) {
                        snackbar.showSnackbar(
                            if (r ==
                                AuthResult.UNAVAILABLE
                            ) {
                                "Configura un bloqueo de pantalla para aprobar"
                            } else {
                                "Desbloqueo cancelado"
                            },
                        )
                        return@launch
                    }
                }
                busyPrompt = p.promptId
                promptVm.answer(p.promptId, answer)
            }
        },
        onToggleMute = vm::toggleMute,
        onFontScaleChange = vm::setChatFontScale,
        onFileViewerFontScaleChange = vm::setFileViewerFontScale,
        onMessageSpacingChange = vm::setChatMessageSpacing,
        onQuit = { vm.quit(onBack) },
        onForget = {
            vm.forgetWithNotice { outcome, wtNotice ->
                scope.launch {
                    val notice =
                        when {
                            wtNotice != null && outcome == CloseOutcome.Archived -> "$archivedNotice · $wtNotice"
                            wtNotice != null -> wtNotice
                            outcome == CloseOutcome.Archived -> archivedNotice
                            else -> null
                        }
                    if (notice != null) snackbar.showSnackbar(notice)
                    onBack()
                }
            }
        },
        onConfirmForget = { removeWorktree -> vm.confirmForget(removeWorktree) },
        onCancelForget = vm::cancelForget,
        onSwitchToNormal = vm::switchToNormal,
        onRetryUserMessage = vm::retryUserMessage,
        onOpenDiff = vm::openDiffSheet,
        onDownloadFile = handleDownloadFile,
        onExportImageFile = vm::exportAgentFileForPreview,
        onListFiles = vm::listAgentFiles,
        onReadFile = vm::readAgentFile,
        onQueryMemory = vm::queryAgentMemory,
        onGentleControlLoad = vm::getGentleControlState,
        onGentlePermissionMode = vm::setGentlePermissionMode,
        onGentleReviewMode = vm::setGentleReviewMode,
        onGentleCancelSubagent = vm::cancelGentleSubagent,
        onGentleApplyProfile = vm::applyGentleProfile,
        onGentleClearProfile = vm::clearGentleProfile,
        onGentleSwitchSession = vm::switchGentleSession,
        onGentleControlAction = vm::runGentleControlAction,
        parkedProfileDrafts = parkedProfileDrafts,
        onParkProfileDraft = vm::parkProfileDraft,
        onMarkProfileDraftStale = vm::markProfileDraftStale,
        onRebaseProfileDraft = vm::rebaseProfileDraft,
        onDiscardProfileDraft = vm::discardProfileDraft,
        onLoadAgyArtifacts = vm::loadAgyArtifacts,
        onGentleUiAction = { formattedReply ->
            scope.launch {
                if (vm.needsAuth()) {
                    if (activity == null) {
                        snackbar.showSnackbar("No se pudo verificar tu identidad")
                        return@launch
                    }
                    when (vm.gate.authenticate("Enviar acción de interfaz", "Confirma tu identidad para responder al agente")) {
                        AuthResult.OK -> {}
                        AuthResult.UNAVAILABLE -> {
                            snackbar.showSnackbar("Configura un bloqueo de pantalla para enviar esta acción")
                            return@launch
                        }
                        AuthResult.FAILED -> {
                            snackbar.showSnackbar("Desbloqueo cancelado")
                            return@launch
                        }
                    }
                }
                vm.sendGentleUiAction(formattedReply)
            }
        },
        onTermSnapshot = { paneId, backend, etag -> vm.termSnapshot(paneId, backend, ifNoneMatch = etag) },
        onTermInput = { paneId, backend, inputText, keys -> vm.termInput(paneId, backend, inputText, keys) },
        onClearTermUnlock = vm::clearTermUnlock,
        onOpenDevPort = { port ->
            scope.launch {
                vm
                    .openDevPortPreview(port)
                    .onSuccess { url ->
                        val ctx = activity ?: applicationContext
                        val viewIntent =
                            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        runCatching { ctx.startActivity(viewIntent) }
                            .onFailure { snackbar.showSnackbar("No se pudo abrir el navegador para $url") }
                    }.onFailure { err ->
                        snackbar.showSnackbar(err.message ?: "No se pudo abrir preview del puerto $port")
                    }
            }
        },
        onCleanWorktree = vm::cleanWorktree,
        onSendTerminalCommand = vm::sendTerminalCommand,
        onSwitchAgent = onSwitchAgent,
        onOpenPrompt = onOpenPrompt,
        onMultitaskGroupingChange = vm::setMultitaskGrouping,
        onUpdatePromptSnippets = vm::setPromptSnippets,
        onEditQueuedMessage = vm::editQueuedMessage,
        onSendQueuedNow = vm::sendQueuedNow,
        onRemoveQueuedMessage = vm::removeQueuedMessage,
        onFlushQueued = vm::flushNextQueuedIfIdle,
        showBackButton = showBackButton,
        busyPromptId = busyPrompt,
        snackbarHostState = snackbar,
        voiceInputHost = voiceInputHost,
        isVoiceInputAvailable = voiceInputHost.isAvailable,
        requiresAuthForSend = vm.needsAuth(),
        expiredQuickTunnel = expiredQuickTunnel,
        onRepair = onRepair,
    )

    if (ui.showDiffSheet) {
        DiffSheet(
            diff = ui.diffResult,
            selectedFile = ui.selectedDiffFile,
            isLoading = ui.loadingDiff,
            onSelectFile = vm::selectDiffFile,
            onDiscardFile = vm::discardDiffFile,
            onRequestAdjustment = { filePath ->
                val prefix = if (text.isBlank()) "Ajusta en $filePath: " else "$text\nAjusta en $filePath: "
                text = prefix
                vm.setDraft(prefix)
                vm.closeDiffSheet()
            },
            onDismiss = vm::closeDiffSheet,
            onQuickPrompt = { quickText ->
                text = quickText
                vm.setDraft(quickText)
                vm.closeDiffSheet()
            },
            onCommentHunk = { _, prefix ->
                val next = if (text.isBlank()) prefix else "$text\n$prefix"
                text = next
                vm.setDraft(next)
                vm.closeDiffSheet()
            },
            onDownloadFile =
                if (!readOnly && ui.agent?.online == true && ui.agent?.redacted == false) {
                    handleDownloadFile
                } else {
                    null
                },
            downloadingFile = ui.downloadingFile,
        )
    }
}

internal fun ChatUiState.isEffectivelyWorking(): Boolean {
    val hasPendingLocalMessage =
        chat.items.any {
            it is UserMsg &&
                (it.key.startsWith("local:") || it.key.startsWith("ack:")) &&
                !it.failed
        }
    val isAgentSettled =
        agent != null &&
            (
                agent.status == dev.j3pf.rp.protocol.AgentStatus.DONE ||
                    agent.status == dev.j3pf.rp.protocol.AgentStatus.IDLE ||
                    agent.status == dev.j3pf.rp.protocol.AgentStatus.WAITING_INPUT ||
                    agent.status == dev.j3pf.rp.protocol.AgentStatus.ERROR ||
                    dev.j3pf.rp.protocol
                        .parseHerdrTabMeta(agent.herdr?.tabId)
                        .isDone
            ) &&
            !hasPendingLocalMessage
    return sending || agent?.status == "working" || (!isAgentSettled && chat.working)
}

@Composable
internal fun MessageList(
    ui: ChatUiState,
    modifier: Modifier,
    busyPromptId: String?,
    searchQuery: String = "",
    activeSearchMatchIndex: Int = 0,
    onSearchMatchCountChanged: ((Int) -> Unit)? = null,
    hideToolCalls: Boolean = false,
    onAnswerPrompt: (dev.j3pf.rp.protocol.Prompt, dev.j3pf.rp.protocol.Answer) -> Unit,
    onRetryUserMessage: (UserMsg) -> Unit = {},
    listState: androidx.compose.foundation.lazy.LazyListState =
        androidx.compose.foundation.lazy
            .rememberLazyListState(),
    resolveAttachmentThumbnail: (String) -> ImageBitmap? = { null },
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)? = null,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit = { _, _ -> },
    onLoadOlder: () -> Unit = {},
) {
    dev.j3pf.rp.ui.chat.MessageList(
        displayItems = ui.chat.items,
        tools = ui.chat.tools,
        sending = ui.sending,
        isWorking =
            ui.isEffectivelyWorking() &&
                ui.chat.streaming?.blocks.isNullOrEmpty(),
        syncingHistory = ui.syncingHistory || ui.switchingSession,
        refreshing = ui.refreshing,
        conn = ui.conn,
        chatFontScale = ui.chatFontScale,
        chatMessageSpacing = ui.chatMessageSpacing,
        unreadCount = ui.unreadCount,
        busyPromptId = busyPromptId,
        searchQuery = searchQuery,
        activeSearchMatchIndex = activeSearchMatchIndex,
        onSearchMatchCountChanged = onSearchMatchCountChanged,
        hideToolCalls = hideToolCalls,
        onAnswerPrompt = onAnswerPrompt,
        onRetryUserMessage = onRetryUserMessage,
        listState = listState,
        modifier = modifier,
        streaming = ui.chat.streaming,
        resolveAttachmentThumbnail = resolveAttachmentThumbnail,
        onOpenAttachmentImage = onOpenAttachmentImage,
        onRequestBlobThumbnail = onRequestBlobThumbnail,
        hasMoreOlder = ui.chat.hasMoreOlder,
        hasEarlierHistory = ui.chat.hasEarlierHistory && !ui.chat.historyBefore.isNullOrBlank(),
        loadingOlder = ui.loadingOlder,
        onLoadOlder = onLoadOlder,
        showThinkingByDefault = ui.showThinkingByDefault,
    )
}

private sealed interface ImagePreviewTarget {
    val uri: Uri

    data class NewPick(
        override val uri: Uri,
        val isCameraCapture: Boolean,
    ) : ImagePreviewTarget

    data class ExistingAttachment(
        val attachmentId: String,
        override val uri: Uri,
        val canCrop: Boolean,
    ) : ImagePreviewTarget
}

@Composable
internal fun Composer(
    ui: ChatUiState,
    working: Boolean,
    text: String,
    onText: (String) -> Unit,
    onChoice: (DeliveryChoice) -> Unit,
    onWorkingDelivery: (String) -> Unit,
    onPicked: (List<Uri>) -> Unit,
    onAddAttachmentWithEdit: (Uri, ImageEditSpec) -> Unit = { uri, _ -> onPicked(listOf(uri)) },
    onEditAttachment: (String, ImageEditSpec) -> Unit = { _, _ -> },
    onDiscardCameraUri: (Uri) -> Unit = {},
    decodePreviewBitmap: suspend (Uri, Int, Int) -> Bitmap? = { _, _, _ -> null },
    onRemoveAttachment: (String) -> Unit,
    onRetryAttachment: (String) -> Unit = {},
    newCameraTarget: () -> Uri,
    onSend: () -> Unit,
    onAbort: () -> Unit = {},
    showShortcuts: Boolean = false,
    onDismissShortcuts: () -> Unit = {},
    onToggleShortcuts: (() -> Unit)? = null,
    onOpenPromptSnippets: (() -> Unit)? = null,
    onEditQueuedMessage: ((Int) -> Unit)? = null,
    onSendQueuedNow: ((Int) -> Unit)? = null,
    onRemoveQueuedMessage: ((Int) -> Unit)? = null,
    onSendTerminalCommand: ((String) -> Unit)? = null,
    voiceInputHost: VoiceInputHost? = null,
    isVoiceInputAvailable: Boolean = false,
    fileSuggestions: List<HostFileEntry> = emptyList(),
    onSelectFileSuggestion: ((String) -> Unit)? = null,
    autoListenSignal: Int = 0,
    requestVoiceDictateSignal: Int = 0,
    onVoiceInteraction: () -> Unit = {},
    onVoiceFinalResult: (String) -> Unit = {},
    onVoiceError: (String) -> Unit = {},
) {
    var cameraTarget by remember { mutableStateOf<Uri?>(null) }
    var previewTarget by remember { mutableStateOf<ImagePreviewTarget?>(null) }
    val thumbnailCache = remember { mutableStateMapOf<Uri, ImageBitmap>() }

    val activeUris =
        remember(ui.attachments) {
            ui.attachments.mapNotNull { if (it.isImage) it.previewUri else null }.toSet()
        }
    LaunchedEffect(activeUris) {
        thumbnailCache.keys
            .toList()
            .filterNot { it in activeUris }
            .forEach { thumbnailCache.remove(it) }
        for (uri in activeUris) {
            if (uri !in thumbnailCache) {
                decodePreviewBitmap(uri, 128, 0)?.let { bmp ->
                    thumbnailCache[uri] = bmp.asImageBitmap()
                }
            }
        }
    }

    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { onPicked(it) }
    val photos =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
            when {
                uris.size == 1 -> previewTarget = ImagePreviewTarget.NewPick(uris.first(), isCameraCapture = false)
                uris.isNotEmpty() -> onPicked(uris)
            }
        }
    val takePicture =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val target = cameraTarget
            cameraTarget = null
            if (ok && target != null) {
                previewTarget = ImagePreviewTarget.NewPick(target, isCameraCapture = true)
            } else if (target != null) {
                onDiscardCameraUri(target)
            }
        }
    // La app declara CAMERA (escáner QR): sin el permiso concedido, ACTION_IMAGE_CAPTURE lanza SecurityException.
    val cameraPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                val target = newCameraTarget().also { cameraTarget = it }
                takePicture.launch(target)
            }
        }

    var baseVoiceText by remember { mutableStateOf("") }
    val voiceInput =
        rememberVoiceInputHostState(
            hostKey = voiceInputHost,
            isAvailable = isVoiceInputAvailable,
            listeningFlow = voiceInputHost?.listening,
            amplitudeFlow = voiceInputHost?.amplitude,
            start = { onPartial, onFinal, onError ->
                voiceInputHost?.start(
                    object : VoiceListener {
                        override fun onPartial(text: String) = onPartial(text)

                        override fun onFinal(text: String) = onFinal(text)

                        override fun onError(code: Int) {
                            onError()
                            formatVoiceErrorMessage(code)?.let(onVoiceError)
                        }
                    },
                )
            },
            stop = { voiceInputHost?.stop() },
            onPartialResult = { partial ->
                val prefix = if (baseVoiceText.isNotEmpty() && !baseVoiceText.endsWith(" ")) "$baseVoiceText " else baseVoiceText
                onText(prefix + partial)
            },
            onFinalResult = { final ->
                val prefix = if (baseVoiceText.isNotEmpty() && !baseVoiceText.endsWith(" ")) "$baseVoiceText " else baseVoiceText
                val combined = prefix + final
                onText(combined)
                onVoiceFinalResult(combined)
            },
        )
    val context = LocalContext.current
    val recordAudioPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                baseVoiceText = text
                voiceInput.startListening()
            } else {
                onVoiceError("Permiso de micrófono requerido para dictar")
            }
        }
    LaunchedEffect(autoListenSignal) {
        if (autoListenSignal > 0 && isVoiceInputAvailable && !voiceInput.isListening) {
            val granted =
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) {
                baseVoiceText = text
                voiceInput.startListening()
            }
        }
    }
    LaunchedEffect(requestVoiceDictateSignal) {
        if (requestVoiceDictateSignal > 0 && isVoiceInputAvailable && !voiceInput.isListening) {
            val granted =
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            baseVoiceText = text
            if (granted) {
                voiceInput.startListening()
            } else {
                recordAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    ChatComposer(
        state =
            ChatComposerState(
                agent = ui.agent,
                working = working,
                text = text,
                attachments =
                    ui.attachments.map { attachment ->
                        ComposerAttachment(
                            id = attachment.id,
                            name = attachment.name,
                            size = attachment.size,
                            state =
                                when (attachment.state) {
                                    UploadState.PREPARING -> AttachmentUploadState.PREPARING
                                    UploadState.READY -> AttachmentUploadState.READY
                                    UploadState.UPLOADING -> AttachmentUploadState.UPLOADING
                                    UploadState.DONE -> AttachmentUploadState.DONE
                                    UploadState.ERROR -> AttachmentUploadState.ERROR
                                },
                            progress = attachment.progress,
                            error = attachment.error,
                            isImage = attachment.isImage && attachment.previewUri != null && attachment.state != UploadState.PREPARING,
                            thumbnail = attachment.previewUri?.let { thumbnailCache[it] },
                        )
                    },
                canSend = ui.canSend,
                sending = ui.sending,
                choice = ui.choice,
                workingDelivery = ui.workingDelivery,
                isVoiceAvailable = isVoiceInputAvailable,
                isListening = voiceInput.isListening,
                voiceAmplitude = voiceInput.amplitude,
                voiceListeningText = stringResource(R.string.voice_listening),
                voiceInputDescription = stringResource(R.string.action_voice_input),
                showShortcuts = showShortcuts,
                fileSuggestions = fileSuggestions,
                queuedMessages = ui.queuedMessages,
            ),
        actions =
            ChatComposerActions(
                onTextChange = onText,
                onChoice = onChoice,
                onWorkingDelivery = onWorkingDelivery,
                onPickDocuments = { files.launch(arrayOf("*/*")) },
                onPickImages = {
                    photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onCameraCapture = { cameraPermission.launch(Manifest.permission.CAMERA) },
                onRemoveAttachment = onRemoveAttachment,
                onRetryAttachment = onRetryAttachment,
                onPreviewAttachment = { id ->
                    val att = ui.attachments.firstOrNull { it.id == id }
                    val uri = att?.previewUri
                    if (att != null && att.isImage && att.state != UploadState.PREPARING && uri != null) {
                        previewTarget =
                            ImagePreviewTarget.ExistingAttachment(
                                attachmentId = att.id,
                                uri = uri,
                                canCrop = att.canCrop,
                            )
                    }
                },
                onSend = onSend,
                onVoiceToggle = {
                    onVoiceInteraction()
                    baseVoiceText = text
                    recordAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                onVoiceStop = voiceInput::stopListening,
                onAbort = onAbort,
                onDismissShortcuts = onDismissShortcuts,
                onToggleQuickShortcuts = onToggleShortcuts,
                onOpenPromptSnippets = onOpenPromptSnippets,
                onSendTerminalCommand = onSendTerminalCommand,
                onSelectFileSuggestion = onSelectFileSuggestion,
                onEditQueuedMessage = onEditQueuedMessage,
                onSendQueuedNow = onSendQueuedNow,
                onRemoveQueuedMessage = onRemoveQueuedMessage,
            ),
    )

    val activePreview = previewTarget
    if (activePreview != null) {
        var previewRotation by remember(activePreview.uri) { mutableIntStateOf(0) }
        val loadedPreview by produceState<Pair<Boolean, ImageBitmap?>>(
            initialValue = true to null,
            key1 = activePreview.uri,
            key2 = previewRotation,
        ) {
            value = true to null
            val decoded = decodePreviewBitmap(activePreview.uri, 1600, previewRotation)?.asImageBitmap()
            value = false to decoded
        }
        ImagePreviewCropDialog(
            image = loadedPreview.second,
            loading = loadedPreview.first,
            error = if (!loadedPreview.first && loadedPreview.second == null) "No se pudo cargar la imagen" else null,
            isNewAttachment = activePreview is ImagePreviewTarget.NewPick,
            canCrop =
                when (activePreview) {
                    is ImagePreviewTarget.NewPick -> true
                    is ImagePreviewTarget.ExistingAttachment -> activePreview.canCrop
                },
            rotationDegrees = previewRotation,
            onRotate90 = { previewRotation = (previewRotation + 90) % 360 },
            onResetRotation = { previewRotation = 0 },
            onDismiss = {
                if (activePreview is ImagePreviewTarget.NewPick && activePreview.isCameraCapture) {
                    onDiscardCameraUri(activePreview.uri)
                }
                previewTarget = null
            },
            onConfirm = { edit ->
                when (activePreview) {
                    is ImagePreviewTarget.NewPick -> {
                        onAddAttachmentWithEdit(activePreview.uri, edit)
                    }

                    is ImagePreviewTarget.ExistingAttachment -> {
                        if (!edit.isNoOp) {
                            onEditAttachment(activePreview.attachmentId, edit)
                        }
                    }
                }
                previewTarget = null
            },
        )
    }
}

internal fun formatVoiceErrorMessage(code: Int): String? =
    when (code) {
        VoiceErrorCode.NO_PERMISSIONS -> "Permiso de micrófono requerido para dictar"
        VoiceErrorCode.NETWORK -> "Sin conexión para reconocimiento de voz"
        VoiceErrorCode.NO_RECOGNIZER -> "Reconocimiento de voz no disponible en este dispositivo"
        VoiceErrorCode.BUSY -> "Micrófono ocupado, intenta de nuevo"
        VoiceErrorCode.RECOGNIZER_BANNED -> "Servicio de voz temporalmente no disponible"
        else -> null
    }

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ChatVoiceInputEntryPoint {
    fun voiceInputHost(): AndroidVoiceInputHost
}
