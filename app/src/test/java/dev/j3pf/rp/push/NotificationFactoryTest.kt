package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.R
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.PushSettledBody
import dev.j3pf.rp.util.stableId
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationFactoryTest {
    private lateinit var ctx: Application
    private lateinit var nm: NotificationManager
    private lateinit var settings: SettingsRepository
    private lateinit var factory: NotificationFactory
    private var clockMs: Long = 10_000L

    @Before
    fun setUp() {
        clockMs = 10_000L
        ctx = ApplicationProvider.getApplicationContext()
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm = ctx.getSystemService(NotificationManager::class.java)
        settings = SettingsRepository(ctx)
        factory =
            NotificationFactory(
                ctx,
                NotificationChannels(ctx),
                settings,
                NotificationDeduper(inMemoryDb(ctx).dedup()),
                nowMs = { clockMs },
            )
    }

    private fun body(
        kind: String = PromptKind.CONFIRM,
        category: String = PromptCategory.PERMISSION,
        options: List<PromptOption> = emptyList(),
        allowFreeText: Boolean = false,
        danger: String = Danger.MEDIUM,
    ) = PushPromptBody(
        promptId = "01PROMPT",
        agentId = "m:s",
        agentLabel = "api-gateway",
        machineId = "01MACH",
        machineName = "PC Empresa",
        machineContext = "work",
        kind = kind,
        category = category,
        title = "⚠ Permitir rm -rf dist?",
        message = "rm -rf dist",
        options = options,
        allowFreeText = allowFreeText,
        danger = danger,
    )

    private fun posted(): Notification =
        shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01PROMPT"))
            ?: error("no se publicó la notificación")

    private fun titles(n: Notification) = n.actions.orEmpty().map { it.title.toString() }

    @Test
    fun `confirm muestra Permitir y Denegar y el titulo lleva la PC`() {
        runBlocking {
            factory.showPrompt(body())
            val n = posted()
            assertEquals(listOf("Permitir", "Denegar"), titles(n))
            assertTrue(n.extras.getString(Notification.EXTRA_TITLE)!!.contains("PC Empresa"))
            assertTrue(n.extras.getString(Notification.EXTRA_TITLE)!!.contains("api-gateway"))
            assertNotNull(n.contentIntent)
        }
    }

    @Test
    fun `select con tres opciones crea una accion por opcion`() {
        runBlocking {
            factory.showPrompt(
                body(
                    kind = PromptKind.SELECT,
                    category = PromptCategory.QUESTION,
                    danger = Danger.LOW,
                    options = listOf(PromptOption("0", "Permitir"), PromptOption("1", "Permitir siempre"), PromptOption("2", "Denegar")),
                ),
            )
            assertEquals(listOf("Permitir", "Permitir siempre", "Denegar"), titles(posted()))
        }
    }

    @Test
    fun `select con mas de tres opciones abre la hoja`() {
        runBlocking {
            factory.showPrompt(
                body(kind = PromptKind.SELECT, category = PromptCategory.QUESTION, options = (0..4).map { PromptOption("$it", "Op $it") }),
            )
            assertEquals(listOf("Abrir"), titles(posted()))
        }
    }

    @Test
    fun `input lleva RemoteInput`() {
        runBlocking {
            factory.showPrompt(body(kind = PromptKind.INPUT, category = PromptCategory.QUESTION))
            val reply = posted().actions.single { it.title.toString() == "Responder" }
            assertEquals(1, reply.remoteInputs.size)
            assertEquals(PromptActionReceiver.KEY_TEXT, reply.remoteInputs.single().resultKey)
        }
    }

    @Test
    fun `select con texto libre añade Responder ademas de las opciones`() {
        runBlocking {
            factory.showPrompt(
                body(
                    kind = PromptKind.SELECT,
                    category = PromptCategory.QUESTION,
                    options = listOf(PromptOption("0", "Sí"), PromptOption("1", "No")),
                    allowFreeText = true,
                ),
            )
            assertEquals(listOf("Sí", "No", "Responder"), titles(posted()))
        }
    }

    @Test
    fun `questionnaire nunca lleva botones de respuesta`() {
        runBlocking {
            factory.showPrompt(body(kind = PromptKind.QUESTIONNAIRE, category = PromptCategory.QUESTION))
            assertEquals(listOf("Abrir"), titles(posted()))
        }
    }

    @Test
    fun `cada PC tiene su grupo con cinco canales`() {
        runBlocking {
            factory.showPrompt(body())
            val groups = nm.notificationChannelGroups.map { it.id }
            assertTrue("rp.machine.01MACH" in groups)
            val ids = nm.notificationChannels.map { it.id }
            listOf("approvals", "questions", "terminal", "finished", "errors").forEach { assertTrue("rp.01MACH.$it" in ids) }
            // Una autorización va por el canal de autorizaciones de esa PC.
            assertEquals("rp.01MACH.approvals", posted().channelId)
        }
    }

    @Test
    fun `cancelPrompt retira la notificacion`() {
        runBlocking {
            factory.showPrompt(body())
            factory.cancelPrompt("01PROMPT")
            assertNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01PROMPT")))
        }
    }

    @Test
    fun `settled ofrece responder con RemoteInput`() {
        runBlocking {
            factory.showPrompt(body()) // para asegurar canales
            factory.showSettled(
                PushSettledBody(agentId = "m:s", agentLabel = "api", preview = "Listo", machineId = "01MACH", machineName = "PC"),
            )
            val n =
                shadowOf(nm).getNotification(
                    NotificationFactory.SETTLED_TAG,
                    dev.j3pf.rp.util
                        .stableId("settled:m:s"),
                )!!
            assertEquals(
                "Responder",
                n.actions
                    .single()
                    .title
                    .toString(),
            )
            assertEquals("rp.01MACH.finished", n.channelId)
        }
    }

    @Test
    fun `showWorking publica notificacion ongoing compacta con proyecto arriba y cancelWorking la retira`() {
        runBlocking {
            val agent =
                dev.j3pf.rp.protocol.AgentSummary(
                    agentId = "m:s1",
                    machineId = "01MACH",
                    machineName = "PC Empresa",
                    machineContext = "work",
                    sessionName = "Trazzik · Antigravity request",
                    gitBranch = "feature/live",
                    status = dev.j3pf.rp.protocol.AgentStatus.WORKING,
                    activeTask = "Corriendo tests",
                )
            factory.showWorking(agent)
            val id = stableId("working:m:s1")
            val n = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id)
            assertNotNull(n)
            assertTrue((n.flags and Notification.FLAG_ONGOING_EVENT) != 0)
            assertTrue(titles(n).isEmpty())
            assertEquals("Trazzik", n.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("⎇ feature/live · PC Empresa", n.extras.getString(Notification.EXTRA_SUB_TEXT))
            assertEquals("Corriendo tests", n.extras.getString(Notification.EXTRA_TEXT))
            assertEquals("Corriendo tests", n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString())
            assertNotNull(n.getLargeIcon())
            assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertEquals("android.app.Notification\$BigTextStyle", n.extras.getString(Notification.EXTRA_TEMPLATE))

            // Repeated call with identical visible fields should be deduplicated (same Notification instance).
            factory.showWorking(agent.copy(lastMessagePreview = "otro preview"))
            val nSame = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id)
            assertTrue(n === nSame)

            // Inline markdown headings, links, and separators in flattened previews are cleaned cleanly.
            clockMs += NotificationFactory.WORKING_THROTTLE_MS
            factory.showWorking(
                agent.copy(
                    activeTask = "Monitoreo (16:51 UTC) ### 1. [Alerta](https://ex.io) --- detalle",
                ),
            )
            val nCleaned = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id)
            assertNotNull(nCleaned)
            assertEquals("Monitoreo (16:51 UTC) · 1. Alerta detalle", nCleaned.extras.getString(Notification.EXTRA_TEXT))

            // Cosmetic activeTask changes within 3s throttle window are suppressed, then flush once >=3s elapses.
            clockMs += 500L
            factory.showWorking(agent.copy(activeTask = "Paso intermedio"))
            assertTrue(nCleaned === shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id))

            clockMs += NotificationFactory.WORKING_THROTTLE_MS
            factory.showWorking(agent.copy(activeTask = "Compilando APK"))
            val nUpdated = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id)
            assertNotNull(nUpdated)
            assertEquals("Trazzik", nUpdated.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("Compilando APK", nUpdated.extras.getString(Notification.EXTRA_TEXT))

            // Determinate progress (todos) shows progress count in title and sets progress bar.
            clockMs += NotificationFactory.WORKING_THROTTLE_MS
            factory.showWorking(agent.copy(activeTask = "Compilando APK", todoCompleted = 2, todoTotal = 5))
            val nTodos = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id)
            assertNotNull(nTodos)
            assertEquals("Trazzik · 2/5", nTodos.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(2, nTodos.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(5, nTodos.extras.getInt(Notification.EXTRA_PROGRESS_MAX))

            factory.cancelWorking("m:s1")
            assertNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id))
        }
    }

    @Test
    fun `showWorking unifica multiples agentes activos y excluye notificaciones settled del mismo agente`() {
        runBlocking {
            val agent1 =
                dev.j3pf.rp.protocol.AgentSummary(
                    agentId = "m:s1",
                    machineId = "01MACH",
                    machineName = "LUCHO TORRE",
                    sessionName = "Trazzik · Viewer 3D",
                    gitBranch = "main",
                    status = dev.j3pf.rp.protocol.AgentStatus.WORKING,
                    activeTask = "Analizando escena",
                )
            val agent2 =
                dev.j3pf.rp.protocol.AgentSummary(
                    agentId = "m:s2",
                    machineId = "01MACH",
                    machineName = "LUCHO TORRE",
                    sessionName = "RemotePi · Notificaciones",
                    gitBranch = "main",
                    status = dev.j3pf.rp.protocol.AgentStatus.WORKING,
                    activeTask = "Compilando APK",
                )

            factory.showWorking(agent1)
            factory.showWorking(agent2)

            val id2 = stableId("working:m:s2")
            val unified = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id2)
            assertNotNull(unified)
            assertEquals("⚡ 2 agentes activos", unified.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("LUCHO TORRE", unified.extras.getString(Notification.EXTRA_SUB_TEXT))
            val unifiedBody = unified.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            assertEquals("RemotePi · Compilando APK\nTrazzik · Analizando escena", unifiedBody)
            assertNotNull(unified.getLargeIcon())

            // When agent2 settles, working notification re-renders for agent1 alone and agent2's working state is cleared.
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:s2",
                    agentLabel = "RemotePi",
                    preview = "Compilación lista",
                    machineId = "01MACH",
                    machineName = "LUCHO TORRE",
                ),
            )
            val id1 = stableId("working:m:s1")
            val singleRemaining = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id1)
            assertNotNull(singleRemaining)
            assertEquals("Trazzik", singleRemaining.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("Analizando escena", singleRemaining.extras.getString(Notification.EXTRA_TEXT))
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:s2")))

            // If agent2 starts working again, its settled notification is removed.
            factory.showWorking(agent2.copy(activeTask = "Ejecutando tests"))
            assertNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:s2")))
        }
    }

    @Test
    fun `showWorking descarta json crudo y bloques de codigo como titulo de notificacion`() {
        runBlocking {
            val agentJson =
                dev.j3pf.rp.protocol.AgentSummary(
                    agentId = "m:trazzik",
                    machineId = "01MACH",
                    machineName = "LUCHO TORRE",
                    sessionName = "Trazzik · Antigravity request",
                    gitBranch = "main",
                    status = dev.j3pf.rp.protocol.AgentStatus.WORKING,
                    activeTask = null,
                    lastMessagePreview = "{\"findings\":[{\"location\":\"lib/features/viewer3d/mesh.dart:12\",\"claim\":\"leak\"}]}",
                )
            factory.showWorking(agentJson)
            val id = stableId("working:m:trazzik")
            val n = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id)
            assertNotNull(n)
            // No debe contener JSON crudo {"findings":...}
            val title = n.extras.getString(Notification.EXTRA_TITLE).orEmpty()
            val text = n.extras.getString(Notification.EXTRA_TEXT).orEmpty()
            assertFalse(title.contains("{\"findings\""))
            assertFalse(text.contains("{"))
            assertEquals("Trazzik", title)
            assertEquals("⎇ main · LUCHO TORRE", n.extras.getString(Notification.EXTRA_SUB_TEXT))
            assertEquals("Antigravity request", text)

            factory.cancelWorking("m:trazzik")
        }
    }

    @Test
    fun `sin permiso showSending y showRetrying no publican notificaciones`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        factory.showSending(101, "api-gateway")
        assertTrue(shadowOf(nm).allNotifications.isEmpty())

        factory.showRetrying(102, "api-gateway")
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }

    @Test
    fun `sin permiso no se publica nada`() {
        runBlocking {
            shadowOf(ctx).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            factory.showPrompt(body())
            assertTrue(shadowOf(nm).allNotifications.isEmpty())
        }
    }

    @Test
    fun `showWorking respects mutedAgents and cancels existing working notification`() {
        runBlocking {
            val agent =
                AgentSummary(
                    agentId = "m:muted-1",
                    machineId = "01MACH",
                    machineName = "PC Empresa",
                    sessionName = "Repo · Task",
                    status = AgentStatus.WORKING,
                    activeTask = "Building",
                )
            factory.showWorking(agent)
            val id = stableId("working:m:muted-1")
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id))
            assertTrue(factory.hasWorkingAgents())

            settings.setAgentMuted("m:muted-1", true)
            factory.showWorking(agent.copy(activeTask = "Still building"))

            assertNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id))
            assertFalse(factory.hasWorkingAgents())

            // New muted agent should never post a working notification.
            val otherMuted = agent.copy(agentId = "m:muted-2")
            settings.setAgentMuted("m:muted-2", true)
            factory.showWorking(otherMuted)
            assertNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, stableId("working:m:muted-2")))
        }
    }

    @Test
    fun `showWorking with redacted suppresses topic branch activeTask and preview`() {
        runBlocking {
            val base =
                AgentSummary(
                    agentId = "m:redacted-1",
                    machineId = "01MACH",
                    machineName = "PC Empresa",
                    cwd = "/home/user/ProjectAlpha",
                    sessionName = "ProjectAlpha · Secret Topic",
                    gitBranch = "secret-branch",
                    status = AgentStatus.WORKING,
                    activeTask = "Secret task details",
                    lastMessagePreview = "Secret preview",
                )
            factory.showWorking(base)

            // Transitioning to redacted=true must clear previously cached sensitive fields.
            factory.showWorking(base.copy(redacted = true))

            val id = stableId("working:m:redacted-1")
            val n = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id)
            assertNotNull(n)
            assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)

            val title = n.extras.getString(Notification.EXTRA_TITLE).orEmpty()
            val subText = n.extras.getString(Notification.EXTRA_SUB_TEXT).orEmpty()
            val text = n.extras.getString(Notification.EXTRA_TEXT).orEmpty()
            assertFalse(title.contains("Secret"))
            assertFalse(subText.contains("secret-branch"))
            assertFalse(text.contains("Secret"))
            assertEquals("ProjectAlpha", title)
            assertEquals("PC Empresa", subText)
            assertEquals(ctx.getString(R.string.agent_working_desc), text)

            factory.cancelWorking("m:redacted-1")
        }
    }

    @Test
    fun `reconcileWorkingAgents cancels stale working notifications`() {
        runBlocking {
            val a1 =
                AgentSummary(
                    agentId = "m:rec-1",
                    machineId = "01MACH",
                    machineName = "PC",
                    sessionName = "Alpha · One",
                    status = AgentStatus.WORKING,
                    activeTask = "Task One",
                )
            val a2 =
                AgentSummary(
                    agentId = "m:rec-2",
                    machineId = "01MACH",
                    machineName = "PC",
                    sessionName = "Beta · Two",
                    status = AgentStatus.WORKING,
                    activeTask = "Task Two",
                )

            factory.reconcileWorkingAgents(listOf(a1, a2))
            assertTrue(factory.hasWorkingAgents())

            factory.reconcileWorkingAgents(listOf(a2))
            assertNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, stableId("working:m:rec-1")))
            val remaining = shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, stableId("working:m:rec-2"))
            assertNotNull(remaining)
            assertEquals("Beta", remaining.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("Task Two", remaining.extras.getString(Notification.EXTRA_TEXT))

            factory.reconcileWorkingAgents(emptyList())
            assertFalse(factory.hasWorkingAgents())
            assertNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, stableId("working:m:rec-2")))
        }
    }

    @Test
    fun `showPrompt sets private visibility and publicVersion for permission and danger high`() {
        runBlocking {
            factory.showPrompt(body(category = PromptCategory.PERMISSION, danger = Danger.MEDIUM))
            val permNotif = posted()
            assertEquals(Notification.VISIBILITY_PRIVATE, permNotif.visibility)
            assertNotNull(permNotif.publicVersion)
            assertEquals(
                ctx.getString(R.string.channel_approvals),
                permNotif.publicVersion.extras.getString(Notification.EXTRA_TEXT),
            )

            factory.showPrompt(body(category = PromptCategory.QUESTION, danger = Danger.LOW))
            val lowQuestionNotif = posted()
            val lowQuestionPublic = assertNotNull(lowQuestionNotif.publicVersion)
            assertEquals(
                ctx.getString(R.string.channel_questions),
                lowQuestionPublic.extras.getString(Notification.EXTRA_TEXT),
            )
        }
    }

    @Test
    fun `showPrompt marks actions authenticationRequired based on requireUnlockToApprove including free-text replies`() {
        runBlocking {
            settings.setRequireUnlock(true)
            factory.showPrompt(body(category = PromptCategory.PERMISSION, danger = Danger.MEDIUM))
            val gated = posted()
            assertTrue(gated.actions.isNotEmpty())
            gated.actions.forEach { action ->
                assertTrue(action.isAuthenticationRequired)
            }

            settings.setRequireUnlock(false)
            factory.showPrompt(body(category = PromptCategory.PERMISSION, danger = Danger.MEDIUM))
            val ungated = posted()
            assertTrue(ungated.actions.isNotEmpty())
            ungated.actions.forEach { action ->
                assertFalse(action.isAuthenticationRequired)
            }

            settings.setRequireUnlock(true)
            factory.showPrompt(body(category = PromptCategory.QUESTION, danger = Danger.LOW))
            val lowQuestion = posted()
            assertTrue(lowQuestion.actions.isNotEmpty())
            lowQuestion.actions.forEach { action ->
                assertFalse(action.isAuthenticationRequired)
            }

            // W-01: Free-text RemoteInput reply on a LOW/QUESTION prompt must still require unlock when setting is enabled.
            factory.showPrompt(body(category = PromptCategory.QUESTION, danger = Danger.LOW, allowFreeText = true))
            val replyableQuestion = posted()
            val replyAction = replyableQuestion.actions.firstOrNull { it.remoteInputs?.isNotEmpty() == true }
            assertNotNull(replyAction)
            assertTrue(replyAction.isAuthenticationRequired)
        }
    }

    @Test
    fun `settled publica MessagingStyle compatible con Android Auto y sanitiza markdown para voz`() {
        runBlocking {
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:s",
                    agentLabel = "api",
                    preview = "## Listo\n```kotlin\nval x = 1\n```\nVer https://example.com/diff",
                    machineId = "01MACH",
                    machineName = "PC",
                ),
            )
            val n = shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:s"))!!
            val style = androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
            assertNotNull(style)
            assertFalse(style.isGroupConversation)
            assertEquals("rp:user", style.user.key)
            val msg = style.messages.single()
            assertEquals("rp:agent:m:s", msg.person?.key)
            assertEquals("api", msg.person?.name?.toString())
            assertNotNull(msg.person?.icon)
            assertEquals("Listo · PC", n.extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT)?.toString())
            assertEquals(0xFF10B981.toInt(), n.color)
            assertTrue(msg.text.toString().contains("Listo."))
            assertFalse(msg.text.toString().contains("```"))
            assertFalse(msg.text.toString().contains("https://"))

            val reply = androidx.core.app.NotificationCompat.getAction(n, 0)!!
            assertEquals(androidx.core.app.NotificationCompat.Action.SEMANTIC_ACTION_REPLY, reply.semanticAction)
            assertFalse(reply.showsUserInterface)
            assertFalse(reply.allowGeneratedReplies)
            assertEquals(1, reply.remoteInputs?.size)
            assertTrue(n.actions.single().isAuthenticationRequired)

            val invisible = androidx.core.app.NotificationCompat.getInvisibleActions(n)
            val markRead = invisible.single()
            assertEquals(androidx.core.app.NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ, markRead.semanticAction)
            assertFalse(markRead.showsUserInterface)
            val markIntent = shadowOf(markRead.actionIntent).savedIntent
            assertEquals(PromptActionReceiver.ACTION_MARK_READ, markIntent.action)
            assertEquals(NotificationFactory.SETTLED_TAG, markIntent.getStringExtra(PromptActionReceiver.EXTRA_NOTIF_TAG))
        }
    }

    @Test
    fun `settled redactado nunca filtra preview en MessagingStyle`() {
        runBlocking {
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:secret",
                    agentLabel = "secret-repo",
                    preview = "API_KEY=super-secret-value",
                    machineId = "01MACH",
                    machineName = "PC",
                    redacted = true,
                ),
            )
            val n = shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:secret"))!!
            val style = androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)!!
            val msgText = style.messages.single().text.toString()
            assertFalse(msgText.contains("super-secret-value"))
            assertEquals(ctx.getString(R.string.channel_finished), msgText)
        }
    }

    @Test
    fun `prompt input publica MessagingStyle con reply y markAsRead manteniendo bloqueo en question`() {
        runBlocking {
            factory.showPrompt(body(kind = PromptKind.INPUT, category = PromptCategory.QUESTION, danger = Danger.LOW))
            val n = posted()
            val style = androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
            assertNotNull(style)
            assertFalse(style.isGroupConversation)
            assertEquals("rp:agent:m:s", style.messages.single().person?.key)

            val replyIdx = n.actions.indexOfFirst { it.title.toString() == "Responder" }
            assertTrue(replyIdx >= 0)
            val reply = androidx.core.app.NotificationCompat.getAction(n, replyIdx)!!
            assertEquals(androidx.core.app.NotificationCompat.Action.SEMANTIC_ACTION_REPLY, reply.semanticAction)
            assertFalse(reply.showsUserInterface)
            assertTrue(n.actions[replyIdx].isAuthenticationRequired)

            val markRead = androidx.core.app.NotificationCompat.getInvisibleActions(n).single()
            assertEquals(androidx.core.app.NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ, markRead.semanticAction)
            assertFalse(markRead.showsUserInterface)
        }
    }

    @Test
    fun `agentMonogram extrae iniciales limpias del proyecto`() {
        assertEquals("CF", NotificationFactory.agentMonogram("CliniFlow · Algo más"))
        assertEquals("HA", NotificationFactory.agentMonogram("hacknicho · algo que"))
        assertEquals("RP", NotificationFactory.agentMonogram("remote-pi · main"))
        assertEquals("RP", NotificationFactory.agentMonogram("   "))
    }

    @Test
    fun `compactAgentDisplayLabel acorta titulos largos en limite de palabra y omite sufijos sin titulo`() {
        assertEquals(
            "Taskflow · Quiero en este…",
            NotificationFactory.compactAgentDisplayLabel("Taskflow · Quiero en este sistema de optimización de BD"),
        )
        assertEquals("Taskflow", NotificationFactory.compactAgentDisplayLabel("Taskflow · Sin título"))
        assertEquals("Clases Boost CCB 2026", NotificationFactory.compactAgentDisplayLabel("Clases Boost CCB 2026 · Review scripts"))
        assertEquals("api · Deploy", NotificationFactory.compactAgentDisplayLabel("api · Deploy"))
    }

    @Test
    fun `resumen de settled usa InboxStyle listando proyectos terminados`() {
        runBlocking {
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:a1",
                    agentLabel = "Taskflow · Quiero en este sistema de optimización",
                    preview = "Quedaron aplicados los 3 bloques",
                    machineId = "01MACH",
                    machineName = "LUCHO TORRE",
                ),
            )
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:a2",
                    agentLabel = "hacknicho · Informe de diagnóstico",
                    preview = "33/33 PASS verificados",
                    machineId = "01MACH",
                    machineName = "LUCHO TORRE",
                ),
            )
            val summary = shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:settled"))
            assertNotNull(summary)
            assertEquals(0xFF10B981.toInt(), summary.color)
            val lines = summary.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
            assertEquals(2, lines.size)
            assertTrue(lines.any { it.startsWith("Taskflow: Quedaron aplicados") })
            assertTrue(lines.any { it.startsWith("hacknicho: 33/33 PASS") })
        }
    }

    @Test
    fun `showPrompt with redacted suppresses option buttons confirm actions and RemoteInput reply`() {
        runBlocking {
            // SELECT with options + allowFreeText + redacted=true -> only "Abrir", no option buttons, no RemoteInput.
            factory.showPrompt(
                body(
                    kind = PromptKind.SELECT,
                    category = PromptCategory.PERMISSION,
                    options = listOf(PromptOption("yes", "Permitir"), PromptOption("no", "Denegar")),
                    allowFreeText = true,
                ).copy(redacted = true),
            )
            val selectRedacted = posted()
            assertEquals(listOf("Abrir"), titles(selectRedacted))
            assertTrue(selectRedacted.actions.all { it.remoteInputs.isNullOrEmpty() })

            // INPUT + redacted=true -> only "Abrir", no RemoteInput.
            factory.showPrompt(
                body(
                    kind = PromptKind.INPUT,
                    category = PromptCategory.QUESTION,
                    allowFreeText = true,
                ).copy(promptId = "01RED-INPUT", redacted = true),
            )
            val inputRedacted =
                shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01RED-INPUT"))
            assertNotNull(inputRedacted)
            assertEquals(listOf("Abrir"), titles(inputRedacted))
            assertTrue(inputRedacted.actions.all { it.remoteInputs.isNullOrEmpty() })

            // CONFIRM + redacted=true -> only "Abrir", no blind Allow/Deny.
            factory.showPrompt(
                body(
                    kind = PromptKind.CONFIRM,
                    category = PromptCategory.PERMISSION,
                ).copy(promptId = "01RED-CONFIRM", redacted = true),
            )
            val confirmRedacted =
                shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01RED-CONFIRM"))
            assertNotNull(confirmRedacted)
            assertEquals(listOf("Abrir"), titles(confirmRedacted))
        }
    }

    @Test
    @Config(sdk = [35])
    fun `showWorking en API 35 preserva BigTextStyle y reserva ProgressStyle para API 36`() {
        runBlocking {
            val agent =
                AgentSummary(
                    agentId = "m:s35",
                    machineId = "01MACH",
                    machineName = "LUCHO TORRE",
                    sessionName = "hacknicho · Monitoreo",
                    gitBranch = "main",
                    status = AgentStatus.WORKING,
                    activeTask = "Revisando alertas",
                )
            factory.showWorking(agent)
            val id = stableId("working:m:s35")
            val indeterminate = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id))
            assertEquals("hacknicho", indeterminate.extras.getString(Notification.EXTRA_TITLE))
            assertTrue(indeterminate.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertEquals("android.app.Notification\$BigTextStyle", indeterminate.extras.getString(Notification.EXTRA_TEMPLATE))

            clockMs += NotificationFactory.WORKING_THROTTLE_MS
            factory.showWorking(agent.copy(todoCompleted = 1, todoTotal = 4))
            val determinate = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, id))
            assertEquals("hacknicho · 1/4", determinate.extras.getString(Notification.EXTRA_TITLE))
            assertTrue(determinate.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertEquals("android.app.Notification\$BigTextStyle", determinate.extras.getString(Notification.EXTRA_TEMPLATE))
            assertFalse(determinate.extras.getBoolean("android.styledByProgress"))
        }
    }
}
