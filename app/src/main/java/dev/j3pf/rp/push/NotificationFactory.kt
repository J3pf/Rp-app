package dev.j3pf.rp.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.Log
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.j3pf.rp.MainActivity
import dev.j3pf.rp.R
import dev.j3pf.rp.data.repo.NotifyCategory
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.PushSettledBody
import dev.j3pf.rp.protocol.str
import dev.j3pf.rp.ui.chat.sanitizeForSpeech
import dev.j3pf.rp.util.agentTitle
import dev.j3pf.rp.util.lastSegment
import dev.j3pf.rp.util.stableId
import dev.j3pf.rp.util.truncate
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Construye todas las notificaciones (ambos canales de push llaman aquí).
 *
 *  - confirm → [Permitir] [Denegar]; select ≤3 opciones → una acción por opción; >3 o questionnaire → abre la hoja.
 *  - input / allowFreeText → acción "Responder" con `RemoteInput`.
 *  - `setAuthenticationRequired(true)` en acciones de aprobación si el ajuste está activo (API 31+).
 *  - Agrupadas por agente con resumen; `setTimeoutAfter` = `expiresAt`.
 *  - Al asentar un prompt ([cancelPrompt]) se retira el child, su resumen huérfano y la clave del deduper.
 */
@Singleton
class NotificationFactory internal constructor(
    private val context: Context,
    private val channels: NotificationChannels,
    private val settings: SettingsRepository,
    private val deduper: NotificationDeduper,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val workingThrottleMs: Long = WORKING_THROTTLE_MS,
    private val settledAlertCooldownMs: Long = SETTLED_ALERT_COOLDOWN_MS,
    private val globalSettledAlertCooldownMs: Long = GLOBAL_SETTLED_ALERT_COOLDOWN_MS,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        channels: NotificationChannels,
        settings: SettingsRepository,
        deduper: NotificationDeduper,
    ) : this(
        context = context,
        channels = channels,
        settings = settings,
        deduper = deduper,
        nowMs = { System.currentTimeMillis() },
        workingThrottleMs = WORKING_THROTTLE_MS,
        settledAlertCooldownMs = SETTLED_ALERT_COOLDOWN_MS,
        globalSettledAlertCooldownMs = GLOBAL_SETTLED_ALERT_COOLDOWN_MS,
    )

    private val nm get() = NotificationManagerCompat.from(context)
    private val avatarBitmapCache = LruCache<String, Bitmap>(32)
    private val avatarIconCache = LruCache<String, IconCompat>(32)
    private val workingLock = Any()
    private val settledLock = Any()
    private val activeWorkingAgents = ConcurrentHashMap<String, AgentSummary>()
    private val activeSettledAgents = ConcurrentHashMap.newKeySet<String>()
    private val settledSummaryLines = ConcurrentHashMap<String, String>()
    private val activeWorkingNotifIds = ConcurrentHashMap.newKeySet<Int>()
    private val workingOrder = CopyOnWriteArrayList<String>()
    private val workingStartTimes = ConcurrentHashMap<String, Long>()
    private val lastSettledAlertByAgentMs = ConcurrentHashMap<String, Long>()

    private var lastGlobalSettledAlertMs: Long = Long.MIN_VALUE
    private var lastSettledSummarySignature: String? = null

    @Volatile
    private var currentWorkingNotifId: Int? = null

    @Volatile
    private var currentWorkingNotifTag: String? = null

    @Volatile
    private var currentWorkingSignature: String? = null

    @Volatile
    private var lastRenderedStructuralKey: String? = null

    @Volatile
    private var lastWorkingRenderMs: Long = Long.MIN_VALUE

    @Volatile
    private var foregroundSlotId: Int? = null

    @Volatile
    private var onForegroundSlotIdle: (() -> Unit)? = null

    private var lastPostedForegroundIdleKey: Any? = null

    fun bindForegroundSlot(
        notifId: Int,
        onIdle: () -> Unit,
    ) {
        synchronized(workingLock) {
            foregroundSlotId = notifId
            onForegroundSlotIdle = onIdle
            lastPostedForegroundIdleKey = null
        }
    }

    fun unbindForegroundSlot() {
        synchronized(workingLock) {
            foregroundSlotId = null
            onForegroundSlotIdle = null
            lastPostedForegroundIdleKey = null
        }
    }

    /**
     * Posts the idle foreground service notification into [notifId] under [workingLock],
     * ensuring idle restores are serialized with working live-activity updates, skipped while
     * any working agent is active, and deduplicated when [stateKey] is unchanged.
     */
    @SuppressLint("MissingPermission") // Foreground service notification channel; caller handles SecurityException via runCatching
    fun postForegroundIdleIfNeeded(
        notifId: Int,
        stateKey: Any,
        buildNotification: () -> Notification,
    ): Boolean =
        synchronized(workingLock) {
            if (foregroundSlotId != notifId) return false
            if (activeWorkingAgents.isNotEmpty()) return false
            if (lastPostedForegroundIdleKey == stateKey) return false
            val n = buildNotification()
            lastPostedForegroundIdleKey = stateKey
            runCatching {
                context
                    .getSystemService(android.app.NotificationManager::class.java)
                    .notify(notifId, n)
            }.onFailure { err ->
                Log.w(TAG, "Failed to post foreground idle notification id=$notifId", err)
            }
            true
        }

    @SuppressLint("MissingPermission") // Callers guard with canNotify() which checks POST_NOTIFICATIONS on API 33+
    private fun safeNotify(
        tag: String?,
        id: Int,
        notification: Notification,
    ) {
        runCatching {
            nm.notify(tag, id, notification)
        }.onFailure { err ->
            Log.w(TAG, "Failed to post notification tag=$tag id=$id", err)
        }
    }

    private fun boundedBigText(text: CharSequence): CharSequence =
        if (text.length <= MAX_BIG_TEXT_CHARS) {
            text
        } else {
            truncate(text.toString(), MAX_BIG_TEXT_CHARS)
        }

    private fun genericPublicVersion(
        channelId: String,
        contentText: String,
        category: String? = null,
    ): Notification =
        NotificationCompat
            .Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_rp)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(contentText)
            .also { b -> category?.let { b.setCategory(it) } }
            .build()

    fun hasWorkingAgents(): Boolean = activeWorkingAgents.isNotEmpty()

    suspend fun requireUnlockToApprove(): Boolean = settings.current().requireUnlockToApprove

    // ───────────────────────────── Prompt ─────────────────────────────

    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    suspend fun showPrompt(p: PushPromptBody) {
        if (!canNotify()) return
        // Si el agente está preguntando no está "terminado": el aviso anterior es basura en la bandeja.
        synchronized(settledLock) {
            nm.cancel(SETTLED_TAG, stableId("settled:${p.agentId}"))
            activeSettledAgents.remove(p.agentId)
            settledSummaryLines.remove(p.agentId)
            pruneOrphanSummariesLocked()
        }
        val s = settings.settings.first()
        val machineName = p.machineName.ifEmpty { "RP" }
        channels.ensureMachine(p.machineId.ifEmpty { "default" }, machineName, p.machineContext)
        val isPermission = p.category == PromptCategory.PERMISSION
        val isReviewConsent = p.kind == PromptKind.SELECT && isPermission && !p.allowFreeText
        val isEditablePermission = isPermission && p.allowFreeText
        val requiresAppReview = p.danger == Danger.HIGH || isReviewConsent || isEditablePermission
        val category = if (isPermission) NotifyCategory.APPROVALS else NotifyCategory.QUESTIONS
        val channel = channels.channelId(p.machineId.ifEmpty { "default" }, category)
        val id = notificationId(p.promptId)
        val authRequired =
            s.requireUnlockToApprove &&
                (isPermission || p.danger == Danger.HIGH)

        val open = openIntent(p.promptId, p.agentId, id)
        val contentTitle = "$machineName · ${p.agentLabel.ifEmpty { "agente" }}".trim()
        val displayTitle =
            if (p.redacted) {
                context.getString(if (isPermission) R.string.channel_approvals else R.string.channel_questions)
            } else {
                p.title
            }
        val displayMessage = if (p.redacted) null else p.message
        val isReplyablePrompt =
            !p.redacted &&
                !requiresAppReview &&
                (p.kind == PromptKind.INPUT || p.allowFreeText) &&
                p.kind != PromptKind.QUESTIONNAIRE
        val promptFullText =
            listOfNotNull(
                displayTitle.takeIf { it.isNotBlank() },
                displayMessage?.takeIf { it.isNotBlank() },
            ).joinToString("\n")
        val now = nowMs()
        val promptStyle: NotificationCompat.Style =
            if (isReplyablePrompt) {
                val spokenText =
                    if (p.redacted) {
                        displayTitle
                    } else {
                        sanitizeForSpeech(promptFullText, maxChars = 280).ifEmpty { displayTitle }
                    }
                buildAgentMessagingStyle(
                    agentId = p.agentId,
                    senderLabel = compactAgentDisplayLabel(p.agentLabel, fallback = contentTitle),
                    messageText = spokenText,
                    timestampMs = now,
                )
            } else {
                NotificationCompat.BigTextStyle().bigText(boundedBigText(promptFullText))
            }
        val builder =
            NotificationCompat
                .Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setContentTitle(contentTitle)
                .setContentText(boundedBigText(displayTitle))
                .also { b -> if (p.machineName.isNotBlank()) b.setSubText(p.machineName) }
                .setStyle(promptStyle)
                .setContentIntent(open)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setGroup(groupKey(p.agentId))
                .setWhen(now)
                .setShowWhen(true)
        p.expiresAt?.let { exp ->
            val remaining = exp - now
            if (remaining > 0) builder.setTimeoutAfter(remaining)
        }
        builder.setColor(if (p.danger == Danger.HIGH) DANGER_COLOR_ARGB else ACCENT_COLOR_ARGB)
        val publicTextRes =
            if (p.danger == Danger.HIGH || isPermission) R.string.channel_approvals else R.string.channel_questions
        builder.setPublicVersion(
            genericPublicVersion(
                channelId = channel,
                contentText = context.getString(publicTextRes),
                category = NotificationCompat.CATEGORY_MESSAGE,
            ),
        )

        // Acciones (Android solo muestra hasta 3 acciones visibles; reservar 1 hueco para Responder si es replyable).
        val maxInlineOptions = if (isReplyablePrompt) 2 else 3
        when {
            p.redacted || requiresAppReview -> {
                builder.addAction(openAction(R.string.action_open, open))
            }

            p.kind == PromptKind.QUESTIONNAIRE -> {
                builder.addAction(openAction(R.string.action_open, open))
            }

            p.kind == PromptKind.CONFIRM && p.options.isEmpty() -> {
                builder.addAction(
                    answerAction(R.string.action_allow, p, id, PromptActionReceiver.ANSWER_CONFIRM_YES, null, authRequired),
                )
                builder.addAction(answerAction(R.string.action_deny, p, id, PromptActionReceiver.ANSWER_CONFIRM_NO, null, authRequired))
            }

            p.options.isNotEmpty() && p.options.size <= maxInlineOptions && !(p.kind == PromptKind.INPUT) -> {
                p.options.forEachIndexed { i, opt ->
                    builder.addAction(answerActionRaw(opt.label, p, id, PromptActionReceiver.ANSWER_OPTION, opt.id, authRequired, i))
                }
            }

            else -> {
                builder.addAction(openAction(R.string.action_open, open))
            }
        }
        if (isReplyablePrompt) {
            builder.addAction(replyAction(p, id, s.requireUnlockToApprove))
            builder.addInvisibleAction(markAsReadAction(PROMPT_TAG, id, salt = 17))
        }
        // Se avisa la primera vez con sonido; cada actualización posterior es silenciosa.
        safeNotify(PROMPT_TAG, id, builder.build())
        postAgentSummary(p.agentId, channel, p.agentLabel.ifEmpty { "agente" })
    }

    private fun answerAction(
        label: Int,
        p: PushPromptBody,
        id: Int,
        kind: String,
        optionId: String?,
        auth: Boolean,
    ) = answerActionRaw(context.getString(label), p, id, kind, optionId, auth, kind.hashCode())

    private fun answerActionRaw(
        label: String,
        p: PushPromptBody,
        id: Int,
        kind: String,
        optionId: String?,
        auth: Boolean,
        salt: Int,
    ): NotificationCompat.Action {
        val intent =
            Intent(context, PromptActionReceiver::class.java).apply {
                action = PromptActionReceiver.ACTION_ANSWER
                putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, p.promptId)
                putExtra(PromptActionReceiver.EXTRA_AGENT_ID, p.agentId)
                putExtra(PromptActionReceiver.EXTRA_MACHINE_ID, p.machineId)
                putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, id)
                putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, p.agentLabel)
                putExtra(PromptActionReceiver.EXTRA_PROMPT_CATEGORY, p.category)
                putExtra(PromptActionReceiver.EXTRA_PROMPT_DANGER, p.danger)
                putExtra(PromptActionReceiver.EXTRA_PROMPT_KIND, p.kind)
                putExtra(PromptActionReceiver.EXTRA_ALLOW_FREE_TEXT, p.allowFreeText)
                putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, kind)
                optionId?.let { putExtra(PromptActionReceiver.EXTRA_OPTION_ID, it) }
            }
        val pi =
            PendingIntent.getBroadcast(
                context,
                id * 31 + salt,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat.Action
            .Builder(0, label, pi)
            .also { b ->
                if (auth && Build.VERSION.SDK_INT >= 31) b.setAuthenticationRequired(true)
            }.build()
    }

    private fun replyAction(
        p: PushPromptBody,
        id: Int,
        auth: Boolean,
    ): NotificationCompat.Action {
        val remote = RemoteInput.Builder(PromptActionReceiver.KEY_TEXT).setLabel(context.getString(R.string.notif_reply_hint)).build()
        val intent =
            Intent(context, PromptActionReceiver::class.java).apply {
                action = PromptActionReceiver.ACTION_ANSWER
                putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, p.promptId)
                putExtra(PromptActionReceiver.EXTRA_AGENT_ID, p.agentId)
                putExtra(PromptActionReceiver.EXTRA_MACHINE_ID, p.machineId)
                putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, id)
                putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, p.agentLabel)
                putExtra(PromptActionReceiver.EXTRA_PROMPT_CATEGORY, p.category)
                putExtra(PromptActionReceiver.EXTRA_PROMPT_DANGER, p.danger)
                putExtra(PromptActionReceiver.EXTRA_PROMPT_KIND, p.kind)
                putExtra(PromptActionReceiver.EXTRA_ALLOW_FREE_TEXT, p.allowFreeText)
                putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_TEXT)
            }
        // RemoteInput necesita un PendingIntent mutable para que el sistema rellene el texto.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(context, id * 31 + 7, intent, flags)
        return NotificationCompat.Action
            .Builder(0, context.getString(R.string.action_reply), pi)
            .addRemoteInput(remote)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAllowGeneratedReplies(false)
            .also { if (auth && Build.VERSION.SDK_INT >= 31) it.setAuthenticationRequired(true) }
            .build()
    }

    private fun markAsReadAction(
        tag: String,
        id: Int,
        salt: Int,
    ): NotificationCompat.Action {
        val intent =
            Intent(context, PromptActionReceiver::class.java).apply {
                action = PromptActionReceiver.ACTION_MARK_READ
                putExtra(PromptActionReceiver.EXTRA_NOTIF_TAG, tag)
                putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, id)
            }
        val pi =
            PendingIntent.getBroadcast(
                context,
                id * 31 + salt,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat.Action
            .Builder(0, context.getString(R.string.action_mark_read), pi)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
    }

    private fun buildAgentMessagingStyle(
        agentId: String,
        senderLabel: String,
        messageText: String,
        timestampMs: Long,
    ): NotificationCompat.MessagingStyle {
        val cleanSender = senderLabel.ifBlank { "RP" }
        val user =
            Person
                .Builder()
                .setName(context.getString(R.string.notif_me_label))
                .setKey("rp:user")
                .build()
        val sender =
            Person
                .Builder()
                .setName(cleanSender)
                .setKey("rp:agent:$agentId")
                .setIcon(buildAgentAvatarIcon(cleanSender, agentId))
                .build()
        return NotificationCompat
            .MessagingStyle(user)
            .setGroupConversation(false)
            .addMessage(messageText, timestampMs, sender)
    }

    private fun buildAgentAvatarBitmap(
        label: String,
        agentId: String,
        badgeSafeOffset: Boolean = true,
    ): Bitmap {
        val project = primaryProjectSegment(label)
        val monogram = agentMonogram(label)
        val bgColor = AVATAR_PALETTE[stableId(project.ifBlank { agentId }.lowercase()) % AVATAR_PALETTE.size]
        val cacheKey = "$monogram:$bgColor:$badgeSafeOffset"
        synchronized(avatarBitmapCache) {
            avatarBitmapCache.get(cacheKey)?.let { return it }
        }
        val sizePx = 128
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = sizePx / 2f
        val bgPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bgColor
                style = Paint.Style.FILL
            }
        canvas.drawCircle(radius, radius, radius, bgPaint)

        val ringStroke = sizePx * 0.025f
        val ringPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(42, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = ringStroke
            }
        canvas.drawCircle(radius, radius, radius - ringStroke / 2f, ringPaint)

        val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                // Slightly smaller and shifted up-left for MessagingStyle so Android's bottom-right app badge never touches the 2nd letter.
                textSize =
                    if (badgeSafeOffset) {
                        if (monogram.length <= 1) sizePx * 0.40f else sizePx * 0.33f
                    } else {
                        if (monogram.length <= 1) sizePx * 0.44f else sizePx * 0.36f
                    }
            }
        val fm = textPaint.fontMetrics
        val cx = if (badgeSafeOffset) radius - sizePx * 0.07f else radius
        val cy = if (badgeSafeOffset) radius - sizePx * 0.06f else radius
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(monogram, cx, baseline, textPaint)
        synchronized(avatarBitmapCache) {
            avatarBitmapCache.put(cacheKey, bmp)
        }
        return bmp
    }

    private fun buildMultiWorkingAvatarBitmap(count: Int): Bitmap {
        val label = count.coerceAtMost(99).toString()
        val cacheKey = "multi:$label"
        synchronized(avatarBitmapCache) {
            avatarBitmapCache.get(cacheKey)?.let { return it }
        }
        val sizePx = 128
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = sizePx / 2f

        val bgPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ACCENT_COLOR_ARGB
                style = Paint.Style.FILL
            }
        canvas.drawCircle(radius, radius, radius, bgPaint)

        val ringStroke = sizePx * 0.025f
        val ringPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(46, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = ringStroke
            }
        canvas.drawCircle(radius, radius, radius - ringStroke / 2f, ringPaint)

        val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textSize = if (label.length <= 1) sizePx * 0.46f else sizePx * 0.38f
            }
        val fm = textPaint.fontMetrics
        val baseline = radius - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, radius, baseline, textPaint)

        // Subtle emerald live-activity dot in top-right so it reads as active agents, not charging.
        val dotX = sizePx * 0.77f
        val dotY = sizePx * 0.23f
        val dotRadius = sizePx * 0.11f
        val dotBorderPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ACCENT_COLOR_ARGB
                style = Paint.Style.FILL
            }
        canvas.drawCircle(dotX, dotY, dotRadius + sizePx * 0.035f, dotBorderPaint)
        val dotPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = DONE_COLOR_ARGB
                style = Paint.Style.FILL
            }
        canvas.drawCircle(dotX, dotY, dotRadius, dotPaint)

        synchronized(avatarBitmapCache) {
            avatarBitmapCache.put(cacheKey, bmp)
        }
        return bmp
    }

    private fun buildMultiWorkingBody(
        agents: List<AgentSummary>,
        maxLines: Int,
        taskMaxLen: Int,
    ): CharSequence {
        val sb = SpannableStringBuilder()
        val shown = agents.take(maxLines)
        shown.forEachIndexed { idx, a ->
            if (idx > 0) sb.append('\n')
            val p = parseAgentParts(a)
            val start = sb.length
            sb.append(p.project)
            sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val t =
                if (a.redacted) {
                    "trabajando"
                } else {
                    cleanPreview(a.activeTask, taskMaxLen)
                        ?: cleanPreview(a.lastMessagePreview, taskMaxLen)
                        ?: p.topic?.let { truncate(it, taskMaxLen) }
                        ?: "trabajando"
                }
            sb.append(" · ")
            sb.append(truncate(t, taskMaxLen))
        }
        val remaining = agents.size - shown.size
        if (remaining > 0) {
            sb.append("\n+$remaining más")
        }
        return sb
    }

    private fun buildAgentAvatarIcon(
        label: String,
        agentId: String,
    ): IconCompat {
        val project = primaryProjectSegment(label)
        val monogram = agentMonogram(label)
        val bgColor = AVATAR_PALETTE[stableId(project.ifBlank { agentId }.lowercase()) % AVATAR_PALETTE.size]
        val cacheKey = "$monogram:$bgColor"
        synchronized(avatarIconCache) {
            avatarIconCache.get(cacheKey)?.let { return it }
        }
        return IconCompat.createWithBitmap(buildAgentAvatarBitmap(label, agentId, badgeSafeOffset = true)).also { icon ->
            synchronized(avatarIconCache) {
                avatarIconCache.put(cacheKey, icon)
            }
        }
    }

    private fun openAction(
        label: Int,
        pi: PendingIntent,
    ) = NotificationCompat.Action.Builder(0, context.getString(label), pi).build()

    // ───────────────────────────── Otros tipos ─────────────────────────────

    /** `k=settled`: el agente terminó; acción "Responder" (RemoteInput → `POST /v1/agents/{id}/messages`). */
    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    suspend fun showSettled(s: PushSettledBody) {
        if (!canNotify()) return
        cancelWorking(s.agentId)
        val machineId = s.machineId.ifEmpty { "default" }
        val channel = channels.channelId(machineId, NotifyCategory.FINISHED)
        channels.ensureMachine(machineId, s.machineName.ifEmpty { "RP" }, s.machineContext)
        val id = stableId("settled:${s.agentId}")
        val requireUnlock = settings.settings.first().requireUnlockToApprove
        val auth = requireUnlock && Build.VERSION.SDK_INT >= 31
        val remote = RemoteInput.Builder(PromptActionReceiver.KEY_TEXT).setLabel(context.getString(R.string.notif_reply_hint)).build()
        val reply =
            Intent(context, PromptActionReceiver::class.java).apply {
                action = PromptActionReceiver.ACTION_REPLY_AGENT
                putExtra(PromptActionReceiver.EXTRA_AGENT_ID, s.agentId)
                putExtra(PromptActionReceiver.EXTRA_MACHINE_ID, s.machineId)
                putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, id)
                putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, s.agentLabel)
            }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val replyPi = PendingIntent.getBroadcast(context, id, reply, flags)
        val bodyText =
            if (s.redacted) {
                context.getString(R.string.channel_finished)
            } else {
                val rawBody = s.preview ?: s.message ?: "Terminó"
                cleanPreview(rawBody, maxLen = 140) ?: "Terminó"
            }
        val spokenBody =
            if (s.redacted) {
                context.getString(R.string.channel_finished)
            } else {
                val rawBody = s.preview ?: s.message ?: "Terminó"
                sanitizeForSpeech(rawBody, maxChars = 280).ifEmpty { bodyText }
            }
        val contentTitle =
            "${s.machineName.ifEmpty { "RP" }} · ${s.agentLabel.ifEmpty { "agente" }}".trim()
        val displaySender = compactAgentDisplayLabel(s.agentLabel, fallback = s.machineName.ifBlank { "RP" })
        val settledSubText =
            if (s.machineName.isNotBlank()) "Listo · ${s.machineName}" else "Listo"
        val inboxProject = primaryProjectSegment(s.agentLabel).ifBlank { displaySender }
        val summaryLine = "$inboxProject: ${truncate(bodyText, 72)}"
        val publicVersion =
            genericPublicVersion(
                channelId = channel,
                contentText = context.getString(R.string.channel_finished),
                category = NotificationCompat.CATEGORY_MESSAGE,
            )
        synchronized(settledLock) {
            activeSettledAgents.add(s.agentId)
            settledSummaryLines[s.agentId] = summaryLine
            val now = nowMs()
            val lastAgentMs = lastSettledAlertByAgentMs[s.agentId]
            val withinAgentCooldown =
                settledAlertCooldownMs > 0L &&
                    lastAgentMs != null &&
                    (now - lastAgentMs) in 0L until settledAlertCooldownMs
            val withinGlobalCooldown =
                globalSettledAlertCooldownMs > 0L &&
                    lastGlobalSettledAlertMs != Long.MIN_VALUE &&
                    (now - lastGlobalSettledAlertMs) in 0L until globalSettledAlertCooldownMs
            val suppressAlert = withinAgentCooldown || withinGlobalCooldown
            if (!suppressAlert) {
                lastSettledAlertByAgentMs[s.agentId] = now
                lastGlobalSettledAlertMs = now
            }
            val builder =
                NotificationCompat
                    .Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_stat_rp)
                    .setColor(DONE_COLOR_ARGB)
                    .setContentTitle(contentTitle)
                    .setContentText(bodyText)
                    .setSubText(settledSubText)
                    .setStyle(
                        buildAgentMessagingStyle(
                            agentId = s.agentId,
                            senderLabel = displaySender,
                            messageText = spokenBody,
                            timestampMs = now,
                        ),
                    ).setContentIntent(openIntent(null, s.agentId, id))
                    .setAutoCancel(true)
                    .setGroup(SETTLED_GROUP_KEY)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(publicVersion)
                    .addAction(
                        NotificationCompat.Action
                            .Builder(0, context.getString(R.string.action_reply), replyPi)
                            .addRemoteInput(remote)
                            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                            .setShowsUserInterface(false)
                            .setAllowGeneratedReplies(false)
                            .also { if (auth) it.setAuthenticationRequired(true) }
                            .build(),
                    ).addInvisibleAction(markAsReadAction(SETTLED_TAG, id, salt = 13))
            if (suppressAlert) {
                builder.setSilent(true).setOnlyAlertOnce(true)
            }
            safeNotify(SETTLED_TAG, id, builder.build())
            postSettledSummaryIfNeededLocked(channel)
        }
    }

    /** `k=error` y `k=terminal_wait`: aviso simple que abre el chat del agente. */
    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    suspend fun showSimple(
        kind: String,
        body: JsonObject,
    ) {
        if (!canNotify()) return
        val agentId = body.str("agentId") ?: return
        val machineId = body.str("machineId")?.ifEmpty { null } ?: "default"
        val machineName = body.str("machineName") ?: "RP"
        channels.ensureMachine(machineId, machineName, body.str("machineContext") ?: "personal")
        val category = if (kind == PushKind.TERMINAL_WAIT) NotifyCategory.TERMINAL else NotifyCategory.ERRORS
        val channelId = channels.channelId(machineId, category)
        val label = body.str("agentLabel") ?: "agente"
        val redacted = (body["redacted"] as? JsonPrimitive)?.booleanOrNull == true
        val text =
            if (kind == PushKind.TERMINAL_WAIT) {
                if (redacted) {
                    "Esperando tu respuesta en la terminal"
                } else {
                    "Esperando tu respuesta en la terminal" + (body.str("title")?.let { ": $it" } ?: "")
                }
            } else {
                if (redacted) {
                    "El agente tuvo un error"
                } else {
                    body.str("detail") ?: body.str("message") ?: body.str("title") ?: "El agente tuvo un error"
                }
            }
        val id = stableId("$kind:$agentId")
        val contentTitle = "$machineName · $label".trim()
        val publicText =
            context.getString(if (kind == PushKind.TERMINAL_WAIT) R.string.channel_terminal else R.string.channel_errors)
        val publicVersion = genericPublicVersion(channelId, publicText)
        val n =
            NotificationCompat
                .Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setColor(if (kind == PushKind.TERMINAL_WAIT) WARN_COLOR_ARGB else DANGER_COLOR_ARGB)
                .setContentTitle(contentTitle)
                .setContentText(truncate(text, 140))
                .setStyle(NotificationCompat.BigTextStyle().bigText(boundedBigText(text)))
                .setContentIntent(openIntent(null, agentId, id))
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .build()
        safeNotify(SIMPLE_TAG, id, n)
    }

    /** `k=test`: notificación de diagnóstico enviada desde `POST /v1/devices/me/push-test`. */
    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    fun showTest(body: JsonObject) {
        if (!canNotify()) return
        channels.ensureTestChannel()
        val title = body.str("title")?.takeIf { it.isNotBlank() } ?: context.getString(R.string.app_name)
        val text =
            body.str("message")?.takeIf { it.isNotBlank() }
                ?: body.str("detail")?.takeIf { it.isNotBlank() }
                ?: "Notificación de prueba"
        val id = stableId("test")
        val n =
            NotificationCompat
                .Builder(context, NotificationChannels.TEST_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setContentTitle(title)
                .setContentText(truncate(text, 140))
                .setStyle(NotificationCompat.BigTextStyle().bigText(boundedBigText(text)))
                .setContentIntent(openIntent(null, null, id))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(genericPublicVersion(NotificationChannels.TEST_CHANNEL, "Notificación de prueba"))
                .build()
        safeNotify(SIMPLE_TAG, id, n)
    }

    suspend fun reconcileWorkingAgents(working: List<AgentSummary>) {
        val muted = settings.current().mutedAgents
        val eligible = working.filter { it.agentId !in muted }
        val eligibleIds = eligible.map { it.agentId }.toSet()

        val staleSettledToCancel = mutableListOf<String>()
        var idleCallback: (() -> Unit)? = null

        synchronized(workingLock) {
            val hadTracked = activeWorkingNotifIds.isNotEmpty() || currentWorkingNotifId != null
            val stopped = activeWorkingAgents.keys.toSet() - eligibleIds
            var removedAny = false
            for (id in stopped) {
                if (removeWorkingEntryLocked(id)) {
                    removedAny = true
                }
            }
            if (eligible.isEmpty()) {
                if (activeWorkingAgents.isEmpty()) {
                    idleCallback = clearWorkingStateLocked(removed = removedAny, hadTracked = hadTracked, removedAgentId = null)
                }
            } else if (!canNotify()) {
                val clearedAny = activeWorkingAgents.isNotEmpty()
                activeWorkingAgents.clear()
                workingOrder.clear()
                workingStartTimes.clear()
                if (clearedAny || removedAny || hadTracked) {
                    idleCallback =
                        clearWorkingStateLocked(removed = clearedAny || removedAny, hadTracked = hadTracked, removedAgentId = null)
                }
            } else {
                for (agent in eligible) {
                    val isNew = upsertWorkingEntryLocked(agent)
                    if (isNew) {
                        staleSettledToCancel.add(agent.agentId)
                    }
                }
                val primary =
                    workingOrder.firstNotNullOfOrNull { activeWorkingAgents[it] }
                        ?: activeWorkingAgents.values.firstOrNull()
                if (primary != null) {
                    channels.ensureMachine(
                        primary.machineId.ifEmpty { "default" },
                        primary.machineName.ifEmpty { "RP" },
                        primary.machineContext,
                    )
                }
                renderWorkingNotificationLocked(forceImmediate = removedAny)
            }
        }

        cancelStaleSettledNotifications(staleSettledToCancel)
        idleCallback?.invoke()
    }

    /**
     * Agente(s) en ejecución: Live Activity promocionada (Android 16 ProgressStyle / One UI 8) con 3 líneas
     * visibles (actividad en vivo, proyecto/rama/PC y prompt o resumen de múltiples agentes) + barra de progreso.
     */
    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    suspend fun showWorking(agent: AgentSummary) {
        if (agent.agentId in settings.current().mutedAgents) {
            cancelWorking(agent.agentId)
            return
        }
        if (!canNotify()) return

        var cancelStaleSettled = false
        synchronized(workingLock) {
            cancelStaleSettled = upsertWorkingEntryLocked(agent)
            val merged = activeWorkingAgents[agent.agentId] ?: agent
            val machineId = merged.machineId.ifEmpty { "default" }
            val machineName = merged.machineName.ifEmpty { "RP" }
            channels.ensureMachine(machineId, machineName, merged.machineContext)
            renderWorkingNotificationLocked()
        }
        if (cancelStaleSettled) {
            cancelStaleSettledNotifications(listOf(agent.agentId))
        }
    }

    private fun upsertWorkingEntryLocked(agent: AgentSummary): Boolean {
        val prev = activeWorkingAgents[agent.agentId]
        val merged =
            if (prev == null) {
                agent
            } else {
                agent.copy(
                    sessionName = if (agent.redacted) null else (agent.sessionName?.takeIf { it.isNotBlank() } ?: prev.sessionName),
                    cwd = agent.cwd?.takeIf { it.isNotBlank() } ?: prev.cwd,
                    gitBranch = if (agent.redacted) null else (agent.gitBranch?.takeIf { it.isNotBlank() } ?: prev.gitBranch),
                    activeTask = if (agent.redacted) null else (agent.activeTask?.takeIf { it.isNotBlank() } ?: prev.activeTask),
                    lastMessagePreview =
                        if (agent.redacted) {
                            null
                        } else {
                            agent.lastMessagePreview?.takeIf { it.isNotBlank() } ?: prev.lastMessagePreview
                        },
                    todoTotal = if (agent.todoTotal > 0) agent.todoTotal else prev.todoTotal,
                    todoCompleted = if (agent.todoTotal > 0) agent.todoCompleted else prev.todoCompleted,
                )
            }
        activeWorkingAgents[agent.agentId] = merged
        workingStartTimes.putIfAbsent(agent.agentId, nowMs())
        if (!workingOrder.contains(agent.agentId)) {
            workingOrder.add(0, agent.agentId)
        } else if (!agent.activeTask.isNullOrBlank() && agent.activeTask != prev?.activeTask) {
            workingOrder.remove(agent.agentId)
            workingOrder.add(0, agent.agentId)
        }
        return prev == null
    }

    private fun removeWorkingEntryLocked(agentId: String): Boolean {
        val id = stableId("working:$agentId")
        val removed = activeWorkingAgents.remove(agentId) != null
        workingOrder.remove(agentId)
        workingStartTimes.remove(agentId)
        if (id != currentWorkingNotifId && (removed || activeWorkingNotifIds.contains(id))) {
            nm.cancel(WORKING_TAG, id)
            activeWorkingNotifIds.remove(id)
        }
        return removed
    }

    private fun clearWorkingStateLocked(
        removed: Boolean,
        hadTracked: Boolean,
        removedAgentId: String?,
    ): (() -> Unit)? {
        val slotId = foregroundSlotId
        val activeId = currentWorkingNotifId
        currentWorkingNotifId = null
        currentWorkingNotifTag = null
        currentWorkingSignature = null
        lastRenderedStructuralKey = null
        lastWorkingRenderMs = Long.MIN_VALUE
        if (activeId != null && activeId != slotId) {
            nm.cancel(WORKING_TAG, activeId)
            activeWorkingNotifIds.remove(activeId)
        }
        if (removedAgentId != null) {
            val id = stableId("working:$removedAgentId")
            if (removed || activeWorkingNotifIds.remove(id)) {
                nm.cancel(WORKING_TAG, id)
                activeWorkingNotifIds.remove(id)
            }
        }
        cancelTrackedOtherWorkingNotifications(keepId = -1)
        if (!removed && !hadTracked) {
            cancelOtherWorkingNotificationsFromSystem(keepId = -1)
        }
        return if (slotId != null && (removed || hadTracked)) onForegroundSlotIdle else null
    }

    private fun cancelStaleSettledNotifications(agentIds: List<String>) {
        if (agentIds.isEmpty()) return
        synchronized(settledLock) {
            var removedAny = false
            for (agentId in agentIds) {
                nm.cancel(SETTLED_TAG, stableId("settled:$agentId"))
                settledSummaryLines.remove(agentId)
                if (activeSettledAgents.remove(agentId)) {
                    removedAny = true
                }
            }
            if (removedAny) {
                pruneOrphanSummariesLocked()
            }
        }
    }

    fun cancelWorking(agentId: String) {
        var idleCallback: (() -> Unit)? = null
        synchronized(workingLock) {
            val hadTracked = activeWorkingNotifIds.isNotEmpty() || currentWorkingNotifId != null
            val removed = removeWorkingEntryLocked(agentId)
            if (activeWorkingAgents.isEmpty()) {
                idleCallback = clearWorkingStateLocked(removed = removed, hadTracked = hadTracked, removedAgentId = agentId)
            } else if (canNotify()) {
                renderWorkingNotificationLocked(forceImmediate = true)
            }
        }
        idleCallback?.invoke()
    }

    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    private fun renderWorkingNotificationLocked(forceImmediate: Boolean = false) {
        val allWorking =
            workingOrder.mapNotNull { activeWorkingAgents[it] }.ifEmpty {
                activeWorkingAgents.values.toList()
            }
        val primary = allWorking.firstOrNull() ?: return
        val machineName = primary.machineName.ifEmpty { "RP" }
        channels.ensureWorkingChannel()
        val channel = NotificationChannels.WORKING_CHANNEL
        val slotId = foregroundSlotId
        val id = slotId ?: stableId("working:${primary.agentId}")
        val targetTag = if (slotId != null) null else WORKING_TAG
        val rawParts = parseAgentParts(primary)
        val parts = if (primary.redacted) rawParts.copy(topic = null) else rawParts
        val branch = if (primary.redacted) "" else primary.gitBranch?.takeIf { it.isNotBlank() }.orEmpty()
        val hasTodos = allWorking.any { it.todoTotal > 0 }
        val totalTodos = allWorking.sumOf { it.todoTotal.coerceAtLeast(0) }
        val doneTodos = allWorking.sumOf { it.todoCompleted.coerceIn(0, it.todoTotal.coerceAtLeast(0)) }

        val rawTask =
            if (primary.redacted) {
                null
            } else {
                primary.activeTask?.takeIf { it.isNotBlank() }
                    ?: primary.lastMessagePreview?.takeIf { it.isNotBlank() }
            }
        val cleanTask = cleanPreview(rawTask, maxLen = 140)

        val oscProgress = primary.progress?.takeIf { it in 0..100 }
        val hasDeterminateProgress = hasTodos || oscProgress != null
        val progressCurrent = if (hasTodos) doneTodos else (oscProgress ?: 0)
        val progressMax = if (hasTodos) totalTodos.coerceAtLeast(1) else 100

        val title: String
        val subText: String
        val text: CharSequence
        val expandedText: CharSequence
        val shortCritical: String

        if (allWorking.size == 1) {
            title =
                when {
                    hasTodos -> "${parts.project} · $doneTodos/$totalTodos"
                    oscProgress != null -> "${parts.project} · $oscProgress%"
                    else -> parts.project
                }
            subText =
                buildString {
                    if (branch.isNotEmpty()) {
                        append("⎇ $branch · ")
                    }
                    append(machineName)
                }
            text =
                cleanTask
                    ?: parts.topic
                    ?: context.getString(R.string.agent_working_desc)
            expandedText = text
            shortCritical =
                when {
                    hasTodos -> "${truncate(parts.project, 10)} $doneTodos/$totalTodos"
                    oscProgress != null -> "${truncate(parts.project, 10)} $oscProgress%"
                    else -> truncate(parts.project, 12)
                }
        } else {
            val distinctMachines = allWorking.map { it.machineName.ifEmpty { "RP" } }.distinct()
            title =
                if (hasTodos) {
                    "⚡ ${allWorking.size} agentes · $doneTodos/$totalTodos"
                } else {
                    "⚡ ${allWorking.size} agentes activos"
                }
            subText = distinctMachines.joinToString(" · ")
            text = buildMultiWorkingBody(allWorking, maxLines = 3, taskMaxLen = 44)
            expandedText = buildMultiWorkingBody(allWorking, maxLines = 5, taskMaxLen = 68)
            shortCritical = "⚡ ${allWorking.size}"
        }

        val structuralKey =
            buildString {
                append(channel)
                append('|')
                append(targetTag)
                append('|')
                append(id)
                append('|')
                allWorking.forEach { a ->
                    append(a.agentId)
                    append(':')
                    append(a.status)
                    append(':')
                    append(a.redacted)
                    append(',')
                }
            }
        val signature = "$channel|$targetTag|$id|${allWorking.size}|$title|$subText|$text|$doneTodos/$totalTodos|$oscProgress"
        val isTrackedActive =
            currentWorkingNotifId == id &&
                currentWorkingNotifTag == targetTag &&
                (targetTag != WORKING_TAG || id in activeWorkingNotifIds)
        if (currentWorkingSignature == signature && isTrackedActive) {
            return
        }

        val now = nowMs()
        val isCosmeticUpdate =
            !forceImmediate &&
                isTrackedActive &&
                lastRenderedStructuralKey == structuralKey &&
                lastWorkingRenderMs != Long.MIN_VALUE
        if (isCosmeticUpdate && workingThrottleMs > 0L && (now - lastWorkingRenderMs) in 0L until workingThrottleMs) {
            return
        }

        val prevId = currentWorkingNotifId
        if (prevId != null && prevId != id && prevId != slotId) {
            nm.cancel(WORKING_TAG, prevId)
            activeWorkingNotifIds.remove(prevId)
        }
        cancelTrackedOtherWorkingNotifications(keepId = if (slotId != null) -1 else id)

        val open = openIntent(null, primary.agentId, id)
        val startTime = workingStartTimes[primary.agentId] ?: now
        val isPromotedCapable = Build.VERSION.SDK_INT >= 36
        // Only apply Android 16+ ProgressStyle when we have real determinate progress; otherwise
        // One UI 8/9 draws a frozen 0% dot on a grey bar. Indeterminate working keeps a live chronometer.
        val usePromotedProgress = isPromotedCapable && hasDeterminateProgress
        val usesChronometer = !usePromotedProgress
        // One UI 8/9 promoted ongoing header renders the chronometer flush against contentTitle with 0dp gap.
        val displayTitle =
            if (isPromotedCapable && usesChronometer) {
                "$title\u00A0\u00A0"
            } else {
                title
            }

        val builder =
            NotificationCompat
                .Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setColor(ACCENT_COLOR_ARGB)
                .setContentTitle(displayTitle)
                .setSubText(subText)
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setWhen(startTime)
                .setShowWhen(true)
                .setUsesChronometer(usesChronometer)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(
                    if (isPromotedCapable) {
                        NotificationCompat.CATEGORY_STATUS
                    } else {
                        NotificationCompat.CATEGORY_PROGRESS
                    },
                ).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat
                        .Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_stat_rp)
                        .setContentTitle(context.getString(R.string.app_name))
                        .setContentText(context.getString(R.string.agent_working_desc))
                        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                        .build(),
                )
        val largeIcon =
            if (allWorking.size == 1) {
                buildAgentAvatarBitmap(parts.project, primary.agentId, badgeSafeOffset = false)
            } else {
                buildMultiWorkingAvatarBitmap(allWorking.size)
            }
        builder.setLargeIcon(largeIcon)
        if (hasDeterminateProgress) {
            builder.setProgress(progressMax, progressCurrent, false)
        }
        if (!usePromotedProgress) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(boundedBigText(expandedText)))
        }

        val notif = builder.build()
        if (isPromotedCapable) {
            notif.flags = notif.flags or FLAG_PROMOTED_ONGOING
            notif.extras.apply {
                putBoolean("android.requestPromotedOngoing", true)
                putString("android.shortCriticalText", shortCritical)
                if (usePromotedProgress) {
                    remove("androidx.core.app.extra.COMPAT_TEMPLATE")
                    putString(Notification.EXTRA_TEMPLATE, "android.app.Notification\$ProgressStyle")
                    putBoolean("android.styledByProgress", true)
                    putInt(Notification.EXTRA_PROGRESS, progressCurrent)
                    putInt(Notification.EXTRA_PROGRESS_MAX, progressMax)
                    putBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
                    val points = ArrayList<Bundle>()
                    if (hasTodos && totalTodos in 2..8) {
                        for (i in 1 until totalTodos) {
                            points.add(
                                Bundle().apply {
                                    putInt("position", i)
                                    putInt("colorInt", ACCENT_COLOR_ARGB)
                                    putInt("id", i)
                                },
                            )
                        }
                    }
                    putParcelableArrayList("android.progressPoints", points)
                    val segment =
                        Bundle().apply {
                            putInt("length", progressMax)
                            putInt("colorInt", ACCENT_COLOR_ARGB)
                            putInt("id", 0)
                            putInt("semanticStyle", 0)
                        }
                    putParcelableArrayList("android.progressSegments", arrayListOf(segment))
                }
            }
        }

        currentWorkingNotifId = id
        currentWorkingNotifTag = targetTag
        currentWorkingSignature = signature
        lastRenderedStructuralKey = structuralKey
        lastWorkingRenderMs = now
        if (targetTag == WORKING_TAG) {
            activeWorkingNotifIds.add(id)
        } else if (slotId != null && targetTag == null) {
            lastPostedForegroundIdleKey = null
        }
        safeNotify(targetTag, id, notif)
    }

    private fun cancelTrackedOtherWorkingNotifications(keepId: Int) {
        val staleIds = activeWorkingNotifIds.filter { it != keepId }
        for (staleId in staleIds) {
            nm.cancel(WORKING_TAG, staleId)
            activeWorkingNotifIds.remove(staleId)
        }
    }

    private fun cancelOtherWorkingNotificationsFromSystem(keepId: Int) {
        runCatching {
            context
                .getSystemService(android.app.NotificationManager::class.java)
                .activeNotifications
                .filter { it.tag == WORKING_TAG && it.id != keepId }
                .forEach { nm.cancel(WORKING_TAG, it.id) }
        }
    }

    // ───────────────────────────── Estado desde el receiver ─────────────────────────────

    /** Feedback inmediato tras pulsar una acción: "Enviando…" sin botones. */
    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    fun showSending(
        notifId: Int,
        agentLabel: String,
        channelId: String? = null,
        tag: String = PROMPT_TAG,
    ) {
        if (!canNotify()) return
        safeNotify(
            tag,
            notifId,
            statusNotification(
                agentLabel,
                context.getString(R.string.notif_sending),
                ongoing = true,
                channelId = channelId,
                notifIdHint = notifId,
                tag = tag,
                timeoutMs = SENDING_TIMEOUT_MS,
            ),
        )
    }

    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    fun showRetrying(
        notifId: Int,
        agentLabel: String,
        channelId: String? = null,
        tag: String = PROMPT_TAG,
    ) {
        if (!canNotify()) return
        safeNotify(
            tag,
            notifId,
            statusNotification(
                agentLabel,
                context.getString(R.string.notif_retrying),
                ongoing = false,
                channelId = channelId,
                notifIdHint = notifId,
                tag = tag,
            ),
        )
    }

    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    fun showStatus(
        tag: String,
        notifId: Int,
        agentLabel: String,
        text: String,
        ongoing: Boolean = false,
        channelId: String? = null,
        contentIntent: PendingIntent? = null,
    ) {
        if (!canNotify()) {
            nm.cancel(tag, notifId)
            pruneOrphanSummaries()
            return
        }
        safeNotify(
            tag,
            notifId,
            statusNotification(
                agentLabel = agentLabel,
                text = text,
                ongoing = ongoing,
                channelId = channelId,
                notifIdHint = notifId,
                tag = tag,
                contentIntent = contentIntent,
            ),
        )
    }

    private fun statusNotification(
        agentLabel: String,
        text: String,
        ongoing: Boolean,
        channelId: String?,
        notifIdHint: Int,
        tag: String = PROMPT_TAG,
        timeoutMs: Long? = null,
        contentIntent: PendingIntent? = null,
    ): Notification {
        val existing = existingNotification(notifIdHint, tag)
        val resolvedChannelId = channelId ?: existing?.channelId ?: NotificationChannels.SERVICE_CHANNEL
        val builder =
            NotificationCompat
                .Builder(context, resolvedChannelId)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setContentTitle(agentLabel.ifEmpty { "RP" })
                .setContentText(text)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, ongoing)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(genericPublicVersion(resolvedChannelId, context.getString(R.string.app_name)))
        contentIntent?.let { builder.setContentIntent(it) }
        // Conserva el grupo del prompt: si no, el resumen del agente queda huérfano al reemplazarlo.
        existing?.group?.let { builder.setGroup(it) }
        // "Enviando…" es transitorio: si el flujo muere a medias no puede quedarse ongoing para siempre.
        timeoutMs?.let { builder.setTimeoutAfter(it) }
        return builder.build()
    }

    /** Notificación activa con ese id (para conservar canal y grupo al reemplazarla). */
    private fun existingNotification(
        id: Int,
        tag: String = PROMPT_TAG,
    ): Notification? =
        runCatching {
            context
                .getSystemService(android.app.NotificationManager::class.java)
                .activeNotifications
                .firstOrNull { it.id == id && it.tag == tag }
                ?.notification
        }.getOrNull()

    /**
     * Asienta un prompt: retira el child, su resumen de grupo si quedó huérfano y la clave del deduper
     * (para que un id reutilizado legítimamente se pueda volver a notificar).
     */
    suspend fun cancelPrompt(promptId: String) {
        nm.cancel(PROMPT_TAG, notificationId(promptId))
        deduper.forget(NotificationDeduper.promptKey(promptId))
        deduper.markAnswered(promptId)
        pruneOrphanSummaries()
    }

    /**
     * Retira la notificación de un prompt cuyo envío falló, SIN marcarlo como respondido en el deduper
     * para no bloquear entregas futuras del mismo prompt.
     */
    suspend fun dismissPromptNotification(promptId: String) {
        nm.cancel(PROMPT_TAG, notificationId(promptId))
        deduper.forget(NotificationDeduper.promptKey(promptId))
        pruneOrphanSummaries()
    }

    /**
     * Reemplaza la notificación "Sin conexión · se reintentará" cuando el worker agota sus reintentos
     * o recibe un fallo definitivo, evitando dejarla atascada en la bandeja.
     */
    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    fun showAnswerFailed(promptId: String) {
        val notifId = notificationId(promptId)
        if (!canNotify()) {
            nm.cancel(PROMPT_TAG, notifId)
            pruneOrphanSummaries()
            return
        }
        val existing = existingNotification(notifId)
        val channelId = existing?.channelId ?: NotificationChannels.SERVICE_CHANNEL
        val title =
            existing
                ?.extras
                ?.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()
                ?.ifBlank { "RP" }
                ?: "RP"
        val builder =
            NotificationCompat
                .Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setContentTitle(title)
                .setContentText("No se pudo enviar la respuesta")
                .setContentIntent(openIntent(promptId, null, notifId))
                .setOngoing(false)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(genericPublicVersion(channelId, context.getString(R.string.channel_approvals)))
        existing?.group?.let { builder.setGroup(it) }
        safeNotify(PROMPT_TAG, notifId, builder.build())
    }

    /**
     * Retira los resúmenes de grupo que se quedaron sin hijos: respuesta desde la bandeja, respuesta en
     * otro dispositivo, prompt cancelado por el relay o un proceso que murió a medias.
     */
    private fun pruneOrphanSummaries() {
        synchronized(settledLock) {
            pruneOrphanSummariesLocked()
        }
    }

    private fun pruneOrphanSummariesLocked() {
        val active = runCatching { nm.activeNotifications.toList() }.getOrNull() ?: return
        val childGroups = active.filter { it.tag != SUMMARY_TAG }.mapNotNull { it.notification.group }.toSet()
        val settledSummaryId = stableId("summary:settled")
        active
            .filter { it.tag == SUMMARY_TAG && it.notification.group !in childGroups }
            .forEach {
                nm.cancel(SUMMARY_TAG, it.id)
                if (it.id == settledSummaryId) {
                    lastSettledSummarySignature = null
                }
            }
        val activeSettled = active.filter { it.tag == SETTLED_TAG }
        val activeSettledIds = activeSettled.map { it.id }.toSet()
        val staleAgents = activeSettledAgents.filter { stableId("settled:$it") !in activeSettledIds }
        staleAgents.forEach {
            activeSettledAgents.remove(it)
            settledSummaryLines.remove(it)
        }
        val settledSummary = active.firstOrNull { it.tag == SUMMARY_TAG && it.id == settledSummaryId }
        if (activeSettled.size < 2) {
            if (settledSummary != null) {
                nm.cancel(SUMMARY_TAG, settledSummaryId)
            }
            lastSettledSummarySignature = null
        } else {
            val channel = settledSummary?.notification?.channelId ?: activeSettled.first().notification.channelId
            postSettledSummaryIfNeededLocked(channel)
        }
    }

    fun cancelNotification(
        tag: String,
        id: Int,
    ) {
        if (tag == WORKING_TAG) {
            activeWorkingNotifIds.remove(id)
        }
        nm.cancel(tag, id)
        if (tag == PROMPT_TAG || tag == SETTLED_TAG) {
            synchronized(settledLock) {
                if (tag == SETTLED_TAG) {
                    val matchingAgent = activeSettledAgents.firstOrNull { stableId("settled:$it") == id }
                    if (matchingAgent != null) {
                        activeSettledAgents.remove(matchingAgent)
                        settledSummaryLines.remove(matchingAgent)
                    }
                }
                pruneOrphanSummariesLocked()
            }
        }
    }

    // ───────────────────────────── Utilidades ─────────────────────────────

    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    private fun postAgentSummary(
        agentId: String,
        channel: String,
        label: String,
    ) {
        if (!canNotify()) return
        val summary =
            NotificationCompat
                .Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setContentTitle(label)
                .setGroup(groupKey(agentId))
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(genericPublicVersion(channel, context.getString(R.string.channel_questions)))
                .build()
        safeNotify(SUMMARY_TAG, stableId("summary:$agentId"), summary)
    }

    @SuppressLint("MissingPermission") // Guarded by canNotify() which checks POST_NOTIFICATIONS on API 33+
    private fun postSettledSummaryIfNeededLocked(channel: String) {
        if (!canNotify()) return
        val active =
            runCatching {
                context
                    .getSystemService(android.app.NotificationManager::class.java)
                    .activeNotifications
                    .toList()
            }.getOrElse { return }
        val activeSettled = active.filter { it.tag == SETTLED_TAG }
        val activeSettledCount = activeSettled.size
        if (activeSettledCount < 2) return
        val activeSettledIds = activeSettled.map { it.id }.toSet()
        val lines =
            activeSettledAgents
                .asSequence()
                .filter { stableId("settled:$it") in activeSettledIds }
                .mapNotNull { agentId -> settledSummaryLines[agentId]?.let { agentId to it } }
                .sortedBy { it.first }
                .map { it.second }
                .take(5)
                .toList()
        val summaryId = stableId("summary:settled")
        val signature = "$channel|$activeSettledCount|${lines.joinToString("\u001F")}"
        val summaryAlreadyVisible = active.any { it.tag == SUMMARY_TAG && it.id == summaryId }
        if (summaryAlreadyVisible && lastSettledSummarySignature == signature) return
        val inbox =
            NotificationCompat
                .InboxStyle()
                .setBigContentTitle("$activeSettledCount agentes terminaron")
                .setSummaryText("$activeSettledCount finalizados")
        lines.forEach { line -> inbox.addLine(line) }
        val summary =
            NotificationCompat
                .Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setColor(DONE_COLOR_ARGB)
                .setContentTitle("$activeSettledCount agentes terminaron")
                .setSubText("$activeSettledCount finalizados")
                .setStyle(inbox)
                .setGroup(SETTLED_GROUP_KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(genericPublicVersion(channel, context.getString(R.string.channel_finished)))
                .build()
        lastSettledSummarySignature = signature
        safeNotify(SUMMARY_TAG, summaryId, summary)
    }

    private data class AgentLabelParts(
        val project: String,
        val topic: String?,
    )

    private fun parseAgentParts(agent: AgentSummary): AgentLabelParts {
        val rawName = agent.sessionName?.trim().orEmpty()
        val cwdProject = lastSegment(agent.cwd).takeIf { it.isNotBlank() }
        if (rawName.contains(" · ")) {
            val left = rawName.substringBefore(" · ").trim()
            val right = rawName.substringAfter(" · ").trim()
            val project = left.ifEmpty { cwdProject ?: agentTitle(agent.sessionName, agent.cwd, agent.agentId) }
            val topic =
                right.takeIf {
                    it.isNotBlank() &&
                        !it.equals("sin título", ignoreCase = true) &&
                        !it.equals("sin titulo", ignoreCase = true) &&
                        !it.equals("untitled", ignoreCase = true) &&
                        !it.equals(project, ignoreCase = true)
                }
            return AgentLabelParts(project = project, topic = topic)
        }
        val fallbackTitle = agentTitle(agent.sessionName, agent.cwd, agent.agentId)
        val project = cwdProject ?: fallbackTitle
        val topic =
            rawName.takeIf {
                it.isNotBlank() &&
                    !it.equals("sin título", ignoreCase = true) &&
                    !it.equals("sin titulo", ignoreCase = true) &&
                    !it.equals("untitled", ignoreCase = true) &&
                    !it.equals(project, ignoreCase = true)
            }
        return AgentLabelParts(project = project, topic = topic)
    }

    private fun isRawJsonOrCode(s: String): Boolean {
        val t = s.trim()
        return t.startsWith("{") || t.startsWith("[") || t.startsWith("```")
    }

    private fun cleanPreview(
        raw: String?,
        maxLen: Int = 100,
    ): String? {
        if (raw.isNullOrBlank()) return null
        if (isRawJsonOrCode(raw)) return null
        val cleaned =
            raw
                .lineSequence()
                .map { line ->
                    line
                        .trim()
                        .replace(MD_HEADER_REGEX, "")
                        .replace(MD_BULLET_REGEX, "")
                }.filter { line ->
                    line.isNotBlank() && !isRawJsonOrCode(line)
                }.joinToString(" ")
                .replace(MD_LINK_REGEX, "$1")
                .replace(MD_TRUNCATED_LINK_URL_REGEX, "$1")
                .replace(MD_TRUNCATED_LINK_OPEN_REGEX, "$1")
                .replace(MD_INLINE_HEADER_REGEX, " · ")
                .replace(MD_HR_REGEX, " ")
                .replace(MD_TABLE_PIPE_REGEX, " · ")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replace(WHITESPACE_REGEX, " ")
                .trim(' ', '·')
        if (cleaned.isEmpty() || isRawJsonOrCode(cleaned)) return null
        return truncate(cleaned, maxLen)
    }

    internal fun openIntent(
        promptId: String?,
        agentId: String?,
        requestCode: Int,
    ): PendingIntent {
        val i =
            Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                promptId?.let { putExtra(MainActivity.EXTRA_PROMPT_ID, it) }
                agentId?.let { putExtra(MainActivity.EXTRA_AGENT_ID, it) }
            }
        return PendingIntent.getActivity(context, requestCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return nm.areNotificationsEnabled()
    }

    private fun groupKey(agentId: String) = "rp.agent.$agentId"

    companion object {
        private const val TAG = "NotificationFactory"
        internal const val MAX_BIG_TEXT_CHARS = 2_000

        const val PROMPT_TAG = "rp.prompt"
        const val SETTLED_TAG = "rp.settled"
        const val SIMPLE_TAG = "rp.simple"
        const val SUMMARY_TAG = "rp.summary"
        const val WORKING_TAG = "rp.working"

        const val SETTLED_GROUP_KEY = "rp.group.settled"
        const val SERVICE_GROUP_KEY = "rp.group.service"

        private const val ACCENT_COLOR_ARGB = 0xFF5B8CFF.toInt()
        private const val DONE_COLOR_ARGB = 0xFF10B981.toInt()
        private const val WARN_COLOR_ARGB = 0xFFF59E0B.toInt()
        private const val DANGER_COLOR_ARGB = 0xFFB3261E.toInt()
        private const val FLAG_PROMOTED_ONGOING = 0x00040000
        private val AVATAR_PALETTE =
            intArrayOf(
                0xFF3B6FD8.toInt(),
                0xFF0E8A7D.toInt(),
                0xFF7B52C7.toInt(),
                0xFFC45B38.toInt(),
                0xFF2B82A6.toInt(),
                0xFF4F8A46.toInt(),
                0xFFB85483.toInt(),
                0xFF5A6782.toInt(),
            )
        private val WORD_SPLIT_REGEX = Regex("[\\s_\\-/]+")
        private val MD_HEADER_REGEX = Regex("^#{1,6}\\s+")
        private val MD_INLINE_HEADER_REGEX = Regex("\\s+#{1,6}\\s+")
        private val MD_BULLET_REGEX = Regex("^[-*]\\s+")
        private val MD_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
        private val MD_TRUNCATED_LINK_URL_REGEX = Regex("\\[([^\\]]+)]\\([^)]*$")
        private val MD_TRUNCATED_LINK_OPEN_REGEX = Regex("\\[([^\\[\\]\\n]+)$")
        private val MD_HR_REGEX = Regex("(?:^|\\s)[-*_]{3,}(?=\\s|$)")
        private val MD_TABLE_PIPE_REGEX = Regex("\\s+\\|\\s+")
        private val WHITESPACE_REGEX = Regex("\\s+")

        /** Minimum interval between cosmetic working notification redraws for the same active agent(s). */
        internal const val WORKING_THROTTLE_MS = 3_000L

        /** Minimum interval between audible/vibrating settled alerts for the same agent. */
        internal const val SETTLED_ALERT_COOLDOWN_MS = 10_000L

        /** Minimum interval between audible/vibrating settled alerts across any agents to prevent Android noisy-mute. */
        internal const val GLOBAL_SETTLED_ALERT_COOLDOWN_MS = 3_000L

        /** "Enviando…" nunca debe sobrevivir al flujo que lo publicó. */
        private const val SENDING_TIMEOUT_MS = 30_000L

        /** id = hash de `promptId`. */
        fun notificationId(promptId: String) = stableId(promptId)

        internal fun primaryProjectSegment(label: String): String =
            label
                .split("·")
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()

        /**
         * Builds a compact display label for MessagingStyle senders so One UI / Android doesn't clip
         * long session titles mid-sentence before the timestamp.
         */
        internal fun compactAgentDisplayLabel(
            rawLabel: String,
            fallback: String = "RP",
        ): String {
            val trimmed = rawLabel.trim()
            if (trimmed.isEmpty()) return fallback
            if (!trimmed.contains("·")) return truncate(trimmed, 28)
            val project = trimmed.substringBefore("·").trim().ifEmpty { fallback }
            val topic =
                trimmed
                    .substringAfter("·")
                    .trim()
                    .takeIf {
                        it.isNotBlank() &&
                            !it.equals("sin título", ignoreCase = true) &&
                            !it.equals("sin titulo", ignoreCase = true) &&
                            !it.equals("untitled", ignoreCase = true) &&
                            !it.equals(project, ignoreCase = true)
                    }
                    ?: return truncate(project, 28)
            if (project.length >= 18) return truncate(project, 28)
            val shortTopic =
                if (topic.length <= 22) {
                    topic
                } else {
                    val slice = topic.take(21)
                    val lastSpace = slice.lastIndexOf(' ')
                    val wordTrimmed = if (lastSpace >= 10) slice.substring(0, lastSpace) else slice
                    "${wordTrimmed.trimEnd(' ', ',', '.', ';', ':')}…"
                }
            return "$project · $shortTopic"
        }

        /** Generates a clean 2-letter uppercase monogram for MessagingStyle agent avatars. */
        internal fun agentMonogram(label: String): String {
            val primary = primaryProjectSegment(label)
            if (primary.isEmpty()) return "RP"
            val words = WORD_SPLIT_REGEX.split(primary).map { it.filter(Char::isLetterOrDigit) }.filter { it.isNotEmpty() }
            if (words.size >= 2) {
                return "${words[0].first().uppercaseChar()}${words[1].first().uppercaseChar()}"
            }
            val token = words.firstOrNull().orEmpty()
            if (token.isEmpty()) return "RP"
            val secondUpper = token.drop(1).firstOrNull { it.isUpperCase() }
            if (secondUpper != null) {
                return "${token.first().uppercaseChar()}$secondUpper"
            }
            return token.take(2).uppercase()
        }
    }
}
