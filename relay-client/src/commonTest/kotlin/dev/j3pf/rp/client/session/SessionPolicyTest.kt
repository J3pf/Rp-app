package dev.j3pf.rp.client.session

import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.repo.NotifyCategory
import dev.j3pf.rp.data.repo.PairResult
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.HealthResponse
import dev.j3pf.rp.protocol.OkResponse
import dev.j3pf.rp.protocol.PairDeviceResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionPolicyTest {
    private class Fixture(
        initialSession: Boolean = true,
    ) : SessionPlatform {
        val old = Session("old", "https://old", "Old", "old-device", "old-token", "old-key")
        var session: Session? = old.takeIf { initialSession }
        val events = mutableListOf<String>()
        var work = 3
        var channels = 5
        var cacheRelayId: String? = old.relayId.takeIf { initialSession }
        var direct = true
        var fcm: String? = "fcm"
        var pushPlatform = SessionPushPlatform.ANDROID
        var apns: String? = null
        var apnsEnv: String? = null
        val pushRequests = mutableListOf<List<String?>>()
        var health: ApiResult<HealthResponse> = ApiResult.Ok(HealthResponse())
        var paired: ApiResult<PairDeviceResponse> = ApiResult.Ok(PairDeviceResponse("device", "token", "key"))
        var push: ApiResult<OkResponse> = ApiResult.Ok(OkResponse())
        var healthError: Throwable? = null
        var pairError: Throwable? = null
        var pushError: Throwable? = null
        var revokeError: Throwable? = null
        var revokeDelayMs: Long = 0L
        val policy =
            SessionPolicy(
                normalizeUrl = { raw ->
                    events += "normalize:$raw"
                    if (raw == "bad") null else raw.trim().trimEnd('/')
                },
                healthz = { url ->
                    events += "health:$url"
                    healthError?.let { throw it }
                    health
                },
                pairDevice = { url, code, name, token ->
                    events += "pair:$url:$code:$name:$token"
                    pairError?.let { throw it }
                    paired
                },
                putPush = { token, enabled, platform, apnsToken, apnsEnvironment ->
                    events += "push:${session?.relayId}:$token:$enabled"
                    pushRequests += listOf(token, enabled.toString(), platform, apnsToken, apnsEnvironment)
                    pushError?.let { throw it }
                    push
                },
                revokeDevice = { id ->
                    events += "revoke:$id"
                    if (revokeDelayMs > 0L) delay(revokeDelayMs)
                    revokeError?.let { throw it }
                    ApiResult.Http(503, "ignored")
                },
                platform = this,
            )

        override fun currentSession(): Session? = session

        override fun newRelayId(): String {
            events += "newId"
            return "new"
        }

        override fun saveSession(session: Session) {
            events += "save:${session.relayId}"
            this.session = session
        }

        override suspend fun clearLocalSession() {
            events += "stopConnection"
            events += "cancelWork"
            work = 0
            events += "clearCache:${session?.relayId}"
            cacheRelayId = null
            events += "removeChannels"
            channels = 0
        }

        override suspend fun clearCredentialsAndSettings() {
            events += "clearCredentials"
            session = null
            events += "wipeSettings"
        }

        override suspend fun currentToken(): String? {
            events += "token"
            return fcm
        }

        override fun deviceName(): String = "Phone"

        override suspend fun directPush(): Boolean {
            events += "direct:$direct"
            return direct
        }

        override fun pushPlatform(): SessionPushPlatform = pushPlatform

        override suspend fun currentApnsToken(): String? = apns

        override fun apnsEnvironment(): String? = apnsEnv

        override suspend fun setDirectPush(direct: Boolean) {
            events += "setDirect:$direct"
            this.direct = direct
        }

        override fun startDirectPush() {
            events += "startDirect"
        }

        override fun stopDirectPush() {
            events += "stopDirect"
        }

        override fun startConnection() {
            events += "startConnection"
        }

        fun assertUntouched() {
            assertEquals(old, session)
            assertEquals(3, work)
            assertEquals(5, channels)
            assertEquals("old", cacheRelayId)
            assertFalse(events.any { it.startsWith("stop") || it == "newId" || it.startsWith("save") || it == "cancelWork" })
        }
    }

    private suspend fun rejected(
        expected: String,
        rawUrl: String = "https://new",
        rawCode: String = "ABCDEF",
        configure: Fixture.() -> Unit = {},
    ): Fixture {
        val f = Fixture().apply(configure)
        assertEquals(PairResult.Failure(expected), f.policy.pair(rawUrl, rawCode))
        f.assertUntouched()
        println("T3_POLICY reject:$expected;events=${f.events};state=old;work=${f.work};channels=${f.channels}")
        return f
    }

    @Test
    fun badUrlDoesNotReadTokenOrCallHealth() =
        runTest {
            val f = rejected("URL del relay no válida (debe ser https://…)", rawUrl = "bad")
            assertEquals(listOf("normalize:bad"), f.events)
        }

    @Test
    fun shortNormalizedCodeDoesNotCallHealth() =
        runTest {
            val f = rejected("El código es demasiado corto", rawCode = " ab-c d ")
            assertEquals(listOf("normalize:https://new"), f.events)
        }

    @Test
    fun healthNotReadyDoesNotFetchToken() =
        runTest {
            val f = rejected("El relay no está listo") { health = ApiResult.Ok(HealthResponse(ok = false)) }
            assertEquals(listOf("normalize:https://new", "health:https://new"), f.events)
        }

    @Test
    fun healthHttpDoesNotFetchToken() =
        runTest {
            val f = rejected("El relay respondió HTTP 503") { health = ApiResult.Http(503, "body") }
            assertFalse("token" in f.events)
        }

    @Test
    fun healthNetworkDoesNotFetchToken() =
        runTest {
            val f = rejected("No se pudo conectar con el relay: offline") { health = ApiResult.Network(IllegalStateException("offline")) }
            assertFalse("token" in f.events)
        }

    @Test
    fun pair400MapsToIncorrectOrExpiredCode() =
        runTest { rejected("Código incorrecto o caducado") { paired = ApiResult.Http(400, "body") } }

    @Test
    fun pair404MapsToIncorrectOrExpiredCode() =
        runTest { rejected("Código incorrecto o caducado") { paired = ApiResult.Http(404, "body") } }

    @Test
    fun pair429MapsToTooManyAttempts() =
        runTest { rejected("Demasiados intentos. Espera un minuto") { paired = ApiResult.Http(429, "body") } }

    @Test
    fun otherPairHttpIncludesStatus() =
        runTest { rejected("El relay rechazó el emparejamiento (HTTP 500)") { paired = ApiResult.Http(500, "body") } }

    @Test
    fun pairNetworkIncludesMessage() = runTest { rejected("Error de red: null") { paired = ApiResult.Network(IllegalStateException()) } }

    @Test
    fun initialPairNormalizesCodeUsesUrlCallbackAndSkipsCleanup() =
        runTest {
            val f = Fixture(initialSession = false).apply { direct = false }
            assertEquals(PairResult.Success, f.policy.pair(" https://new/// ", " ab-cd ef "))
            assertEquals(
                listOf(
                    "normalize: https://new/// ",
                    "health:https://new",
                    "token",
                    "pair:https://new:ABCDEF:Phone:fcm",
                    "newId",
                    "save:new",
                    "direct:false",
                    "push:new:fcm:false",
                    "startConnection",
                ),
                f.events,
            )
            assertEquals(Session("new", "https://new", "new", "device", "token", "key"), f.session)
            println("T3_POLICY initialPair:${f.events};session=${f.session}")
        }

    @Test
    fun iosSessionPlatformProvidesApnsRegistrationDuringPair() =
        runTest {
            val f =
                Fixture(initialSession = false).apply {
                    pushPlatform = SessionPushPlatform.IOS
                    apns = "aabbccdd"
                    apnsEnv = "sandbox"
                }

            assertEquals(PairResult.Success, f.policy.pair("https://new", "ABCDEF"))
            assertEquals(listOf("fcm", "true", "ios", "aabbccdd", "sandbox"), f.pushRequests.single())
        }

    @Test
    fun registerApnsTokenSupportsRegistrationKeepAndClearValues() =
        runTest {
            val f = Fixture().apply { pushPlatform = SessionPushPlatform.IOS; direct = false }

            assertTrue(f.policy.registerApnsToken("aabbccdd", "production"))
            assertTrue(f.policy.registerApnsToken(null, null))
            // Clearing sends the "" token sentinel with a null environment ("" would 400 on the relay).
            assertTrue(f.policy.registerApnsToken("", null))

            // Android platform: no registration call at all.
            val androidFixture = Fixture().apply { pushPlatform = SessionPushPlatform.ANDROID; direct = false }
            assertFalse(androidFixture.policy.registerApnsToken("aabbccdd", "sandbox"))
            assertTrue(androidFixture.pushRequests.isEmpty())

            // No session: no-op success.
            val bare = Fixture(initialSession = false)
            assertTrue(bare.policy.registerApnsToken("aabbccdd", "sandbox"))
            assertTrue(bare.pushRequests.isEmpty())

            // Null token (keep) with an explicit environment updates only the environment column.
            val keepDevice = Fixture().apply { pushPlatform = SessionPushPlatform.IOS; direct = false }
            assertTrue(keepDevice.policy.registerApnsToken(null, "sandbox"))
            assertEquals(listOf(listOf("fcm", "false", "ios", null, "sandbox")), keepDevice.pushRequests)

            assertEquals(
                listOf(
                    listOf("fcm", "false", "ios", "aabbccdd", "production"),
                    listOf("fcm", "false", "ios", null, null),
                    listOf("fcm", "false", "ios", "", null),
                ),
                f.pushRequests,
            )
        }

    @Test
    fun normalizationDoesNotAddAnAlphabetLengthOrInternalWhitespaceRestriction() =
        runTest {
            val f = Fixture(false)
            assertEquals(PairResult.Success, f.policy.pair("https://new", " ab\tcd-ef-1234 "))
            assertTrue("pair:https://new:AB\tCDEF1234:Phone:fcm" in f.events)
        }

    @Test
    fun replacementClearsOldCacheBeforeGeneratingAndSavingNewCredentials() =
        runTest {
            val f =
                Fixture().apply {
                    paired = ApiResult.Ok(PairDeviceResponse("device", "token", "key", "Named relay"))
                    push = ApiResult.Http(500, "ignored")
                }
            assertEquals(PairResult.Success, f.policy.pair("https://new", "ABCDEF"))
            assertEquals(
                listOf(
                    "normalize:https://new",
                    "health:https://new",
                    "token",
                    "pair:https://new:ABCDEF:Phone:fcm",
                    "revoke:old-device",
                    "stopConnection",
                    "cancelWork",
                    "clearCache:old",
                    "removeChannels",
                    "newId",
                    "save:new",
                    "direct:true",
                    "push:new:fcm:true",
                    "startDirect",
                    "startConnection",
                ),
                f.events,
            )
            assertEquals("Named relay", assertNotNull(f.session).relayName)
            assertEquals(0, f.work)
            assertEquals(0, f.channels)
            println("T3_POLICY replacement:${f.events};session=${f.session}")
        }

    @Test
    fun httpFallbackNameKeepsHttpPrefixAndNullFcmAndNetworkPushAreAccepted() =
        runTest {
            val f =
                Fixture(false).apply {
                    fcm = null
                    push = ApiResult.Network(IllegalStateException("offline"))
                }
            assertEquals(PairResult.Success, f.policy.pair("http://localhost", "ABCDEF"))
            assertEquals("http://localhost", assertNotNull(f.session).relayName)
            assertTrue("pair:http://localhost:ABCDEF:Phone:null" in f.events)
            assertEquals(listOf("startDirect", "startConnection"), f.events.takeLast(2))
        }

    @Test
    fun healthAndPairCancellationPropagateWithoutChangingOldSession() =
        runTest {
            for (atHealth in listOf(true, false)) {
                val f =
                    Fixture().apply {
                        if (atHealth) healthError = CancellationException("cancel") else pairError = CancellationException("cancel")
                    }
                assertFailsWith<CancellationException> { f.policy.pair("https://new", "ABCDEF") }
                f.assertUntouched()
            }
        }

    @Test
    fun pushCancellationAfterSavePropagatesWithoutStartingConnections() =
        runTest {
            val f = Fixture(false).apply { pushError = CancellationException("cancel") }
            assertFailsWith<CancellationException> { f.policy.pair("https://new", "ABCDEF") }
            assertEquals("new", assertNotNull(f.session).relayId)
            assertFalse("startConnection" in f.events)
            assertFalse("startDirect" in f.events)
        }

    @Test
    fun applyPushPersistsPreferenceBeforeTokenAndIgnoresHttpFailure() =
        runTest {
            val f = Fixture().apply { push = ApiResult.Http(503, "ignored") }
            f.policy.applyPushChannels(false)
            f.policy.applyPushChannels(true)
            assertEquals(
                listOf(
                    "setDirect:false",
                    "token",
                    "push:old:fcm:false",
                    "stopDirect",
                    "setDirect:true",
                    "token",
                    "push:old:fcm:true",
                    "startDirect",
                ),
                f.events,
            )
        }

    @Test
    fun registerTokenWithoutSessionIsSuccessfulNoOp() =
        runTest {
            val f = Fixture(false)
            assertTrue(f.policy.registerFcmToken("new-token"))
            assertTrue(f.events.isEmpty())
        }

    @Test
    fun registerTokenUsesArgumentAndCurrentPreferenceAndReportsFailures() =
        runTest {
            val f = Fixture().apply { direct = false }
            assertTrue(f.policy.registerFcmToken(null))
            f.push = ApiResult.Http(401, "denied")
            assertFalse(f.policy.registerFcmToken("changed"))
            f.push = ApiResult.Network(IllegalStateException())
            assertFalse(f.policy.registerFcmToken("changed"))
            assertEquals(
                listOf(
                    "direct:false",
                    "push:old:null:false",
                    "direct:false",
                    "push:old:changed:false",
                    "direct:false",
                    "push:old:changed:false",
                ),
                f.events,
            )
        }

    @Test
    fun logoutRevocationIsBestEffortThenStopsClearsAndWipesInOriginalOrder() =
        runTest {
            for (error in listOf(null, IllegalStateException("offline"))) {
                val f = Fixture().apply { revokeError = error }
                f.policy.logout()
                assertEquals(
                    listOf(
                        "revoke:old-device",
                        "stopDirect",
                        "stopConnection",
                        "cancelWork",
                        "clearCache:old",
                        "removeChannels",
                        "clearCredentials",
                        "wipeSettings",
                    ),
                    f.events,
                )
                assertNull(f.session)
                println("T3_POLICY logout:${f.events};session=${f.session}")
            }
        }

    @Test
    fun revocationCancellationPropagatesInLogoutAndPairWithoutWipingOldSession() =
        runTest {
            val logoutFixture = Fixture().apply { revokeError = CancellationException("cancel") }
            assertFailsWith<CancellationException> { logoutFixture.policy.logout() }
            logoutFixture.assertUntouched()

            val pairFixture = Fixture().apply { revokeError = CancellationException("cancel") }
            assertFailsWith<CancellationException> { pairFixture.policy.pair("https://new", "ABCDEF") }
            pairFixture.assertUntouched()
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun stalledRevocationTimesOutQuicklyDuringRepairAndLogout() =
        runTest {
            val repairFixture = Fixture().apply { revokeDelayMs = 60_000L }
            val startRepair = currentTime
            assertEquals(PairResult.Success, repairFixture.policy.pair("https://new", "ABCDEF"))
            val repairElapsed = currentTime - startRepair
            assertEquals(SessionPolicy.REVOKE_TIMEOUT_MS, repairElapsed)
            assertEquals("new", assertNotNull(repairFixture.session).relayId)

            val logoutFixture = Fixture().apply { revokeDelayMs = 60_000L }
            val startLogout = currentTime
            logoutFixture.policy.logout()
            val logoutElapsed = currentTime - startLogout
            assertEquals(SessionPolicy.REVOKE_TIMEOUT_MS, logoutElapsed)
            assertNull(logoutFixture.session)
        }

    @Test
    fun logoutWithoutSessionStillCleansNativeStateButDoesNotRevoke() =
        runTest {
            val f = Fixture(false)
            f.policy.logout()
            assertEquals(
                listOf(
                    "stopDirect",
                    "stopConnection",
                    "cancelWork",
                    "clearCache:null",
                    "removeChannels",
                    "clearCredentials",
                    "wipeSettings",
                ),
                f.events,
            )
        }

    @Test
    fun registerApnsTokenRejectsUnknownEnvironmentWithoutSending() =
        runTest {
            val f = Fixture().apply { pushPlatform = SessionPushPlatform.IOS }

            assertFalse(f.policy.registerApnsToken("token", "testing"))
            assertTrue(f.pushRequests.isEmpty())
        }

    @Test
    fun registerApnsTokenRejectsEmptyEnvironmentWithoutSending() =
        runTest {
            val f = Fixture().apply { pushPlatform = SessionPushPlatform.IOS }

            assertFalse(f.policy.registerApnsToken("token", ""))
            assertTrue(f.pushRequests.isEmpty())
        }

    @Test
    fun registerApnsTokenKeepsTokenClearTokenRequestOrder() =
        runTest {
            val f = Fixture().apply { pushPlatform = SessionPushPlatform.IOS; direct = false }

            assertTrue(f.policy.registerApnsToken("a1b2c3d4", "sandbox"))
            assertTrue(f.policy.registerApnsToken("", null))
            assertTrue(f.policy.registerApnsToken("d4c3b2a1", "production"))

            assertEquals(
                listOf(
                    listOf("fcm", "false", "ios", "a1b2c3d4", "sandbox"),
                    listOf("fcm", "false", "ios", "", null),
                    listOf("fcm", "false", "ios", "d4c3b2a1", "production"),
                ),
                f.pushRequests,
            )
        }

    @Test
    fun pairingWithADirectEndpointRequiresValid22CharFingerprint() = runTest {
        for (invalid in listOf(null, "", "   ", "short", "a".repeat(21), "a".repeat(23))) {
            val rejected = Fixture()
            val failure = rejected.policy.pair("https://direct.example", "ABCD2345", Session.ENDPOINT_DIRECT, invalid)
            assertTrue(failure is PairResult.Failure, "Direct pairing must reject fingerprint=$invalid")
            assertTrue(failure.message.contains("huella"))
            assertTrue(rejected.events.none { it.startsWith("pair:") })
        }

        val accepted = Fixture()
        assertEquals(PairResult.Success, accepted.policy.pair("https://direct.example", "ABCD2345", Session.ENDPOINT_DIRECT, "qLNV4haRjb3tLsm-JOmlOP"))
        assertEquals(Session.ENDPOINT_DIRECT, accepted.session?.endpointKind)
        assertEquals("qLNV4haRjb3tLsm-JOmlOP", accepted.session?.fingerprint)
        assertTrue(accepted.session?.isDirect == true)
    }

    @Test
    fun aRelayPairingKeepsTheV1Shape() = runTest {
        val f = Fixture()
        assertEquals(PairResult.Success, f.policy.pair("https://relay.example", "ABCD2345"))
        assertEquals(Session.ENDPOINT_RELAY, f.session?.endpointKind)
        assertEquals(null, f.session?.fingerprint)
    }

    @Test
    fun pairForwardsDevicePubkeyAndInvokesLifecycleHooksOnPairAndLogout() =
        runTest {
            val capturedPubkeys = mutableListOf<String?>()
            var pairedHookCount = 0
            var clearedHookCount = 0
            var storedSession: Session? = null
            val order = mutableListOf<String>()
            val platform =
                object : SessionPlatform {
                    override fun currentSession(): Session? = storedSession

                    override fun newRelayId(): String = "r-new"

                    override fun saveSession(session: Session) {
                        order += "saveSession"
                        storedSession = session
                    }

                    override suspend fun clearLocalSession() {}

                    override suspend fun clearCredentialsAndSettings() {
                        storedSession = null
                    }

                    override suspend fun currentToken(): String? = null

                    override fun deviceName(): String = "Pixel"

                    override fun devicePubkey(): String = "SPKI-DEVICE-PUBKEY"

                    override fun onSessionPaired() {
                        order += "onSessionPaired"
                        pairedHookCount++
                    }

                    override fun onSessionCleared() {
                        clearedHookCount++
                    }

                    override suspend fun directPush(): Boolean = false

                    override suspend fun setDirectPush(direct: Boolean) {}

                    override fun startDirectPush() {}

                    override fun stopDirectPush() {}

                    override fun startConnection() {}
                }

            var pairReply: ApiResult<PairDeviceResponse> = ApiResult.Http(400, "bad")
            val policy =
                SessionPolicy(
                    normalizeUrl = { it.trim().trimEnd('/') },
                    healthz = { ApiResult.Ok(HealthResponse(ok = true)) },
                    pairDevice = { _, _, _, _ -> error("must use pairDeviceWithPubkey") },
                    pairDeviceWithPubkey = { _, _, _, _, pubkey ->
                        capturedPubkeys += pubkey
                        pairReply
                    },
                    putPush = { _, _, _, _, _ -> ApiResult.Ok(OkResponse()) },
                    revokeDevice = { ApiResult.Ok(OkResponse()) },
                    platform = platform,
                )

            // Failed pair must not fire onSessionPaired.
            assertTrue(policy.pair("https://direct.example", "ABCDEF", Session.ENDPOINT_DIRECT, "qLNV4haRjb3tLsm-JOmlOP") is PairResult.Failure)
            assertEquals(listOf<String?>("SPKI-DEVICE-PUBKEY"), capturedPubkeys)
            assertEquals(0, pairedHookCount)

            // Successful pair forwards pubkey and fires onSessionPaired.
            pairReply = ApiResult.Ok(PairDeviceResponse("dev-1", "tok-1", "push-1"))
            assertEquals(PairResult.Success, policy.pair("https://direct.example", "ABCDEF", Session.ENDPOINT_DIRECT, "qLNV4haRjb3tLsm-JOmlOP"))
            assertEquals(listOf<String?>("SPKI-DEVICE-PUBKEY", "SPKI-DEVICE-PUBKEY"), capturedPubkeys)
            assertEquals(1, pairedHookCount)
            assertEquals(listOf("onSessionPaired", "saveSession"), order, "C-03: onSessionPaired must run BEFORE saveSession emits")
            assertEquals(0, clearedHookCount)

            // Logout fires onSessionCleared after clearing credentials.
            policy.logout()
            assertEquals(1, clearedHookCount)
            assertNull(storedSession)
        }

    @Test
    fun sessionWsBaseRetainsExistingConversionBehavior() {
        val s = Fixture().old
        assertEquals("wss://relay/path", s.copy(relayUrl = "https://relay/path///").wsBase)
        assertEquals("ws://localhost", s.copy(relayUrl = "http://localhost/").wsBase)
        assertEquals("HTTPS://relay", s.copy(relayUrl = "HTTPS://relay/").wsBase)
    }

    @Test
    fun registerFcmTokenResultDistinguishesPermanent4xxFromRetryableErrors() =
        runTest {
            val bare = Fixture(initialSession = false)
            assertEquals(PushRegistrationResult.OK, bare.policy.registerFcmTokenResult("tok"))

            val f = Fixture().apply { direct = false }
            f.push = ApiResult.Ok(OkResponse())
            assertEquals(PushRegistrationResult.OK, f.policy.registerFcmTokenResult("tok"))

            for (permanentCode in listOf(400, 401, 403, 404, 422)) {
                f.push = ApiResult.Http(permanentCode, "client error")
                assertEquals(
                    PushRegistrationResult.PERMANENT_FAILURE,
                    f.policy.registerFcmTokenResult("tok"),
                    "HTTP $permanentCode must be classified as PERMANENT_FAILURE",
                )
            }

            for (retryableCode in listOf(429, 500, 502, 503)) {
                f.push = ApiResult.Http(retryableCode, "transient")
                assertEquals(
                    PushRegistrationResult.RETRYABLE_FAILURE,
                    f.policy.registerFcmTokenResult("tok"),
                    "HTTP $retryableCode must be classified as RETRYABLE_FAILURE",
                )
            }

            f.push = ApiResult.Network(IllegalStateException("offline"))
            assertEquals(PushRegistrationResult.RETRYABLE_FAILURE, f.policy.registerFcmTokenResult("tok"))
        }

    @Test
    fun notifyCategoryToWireCategoriesMapsLocalKeysPassesCanonicalAndDropsCriticalAlways() {
        val local =
            mapOf(
                NotifyCategory.APPROVALS to true,
                NotifyCategory.QUESTIONS to false,
                NotifyCategory.FINISHED to true,
                NotifyCategory.ERRORS to true,
                NotifyCategory.TERMINAL to false,
                "criticalAlways" to true,
            )
        assertEquals(
            mapOf(
                "permission" to true,
                "question" to false,
                "settled" to true,
                "error" to true,
                "terminal_wait" to false,
            ),
            NotifyCategory.toWireCategories(local),
        )

        val alreadyCanonical =
            mapOf(
                "permission" to false,
                "question" to true,
                "settled" to false,
                "error" to true,
                "terminal_wait" to true,
                "criticalAlways" to false,
            )
        assertEquals(
            mapOf(
                "permission" to false,
                "question" to true,
                "settled" to false,
                "error" to true,
                "terminal_wait" to true,
            ),
            NotifyCategory.toWireCategories(alreadyCanonical),
        )
    }

    @Test
    fun sessionToStringRedactsDeviceTokenAndPushKey() {
        val s =
            Session(
                relayId = "r-1",
                relayUrl = "https://relay.example",
                relayName = "My Relay",
                deviceId = "dev-1",
                deviceToken = "super-secret-device-token",
                pushKey = "super-secret-push-key",
                endpointKind = Session.ENDPOINT_DIRECT,
                fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
            )
        val rendered = s.toString()
        assertFalse(rendered.contains("super-secret-device-token"), "Session.toString must redact deviceToken")
        assertFalse(rendered.contains("super-secret-push-key"), "Session.toString must redact pushKey")
        assertTrue(rendered.contains("r-1"))
        assertTrue(rendered.contains("https://relay.example"))
    }

    @Test
    fun pairValidatesEndpointKindAndBase64UrlFingerprint() =
        runTest {
            // Invalid endpointKind rejected before health/pair
            val badKind = Fixture()
            val kindRes = badKind.policy.pair("https://new", "ABCDEF", endpointKind = "bogus")
            assertTrue(kindRes is PairResult.Failure)
            assertTrue(badKind.events.isEmpty())

            // Non-base64url 22-char fingerprint rejected on both direct and relay
            for (badFp in listOf("!".repeat(22), "a".repeat(21) + "=", "a".repeat(21) + "+", "a".repeat(21) + "/")) {
                val directBad = Fixture()
                assertTrue(
                    directBad.policy.pair("https://new", "ABCDEF", Session.ENDPOINT_DIRECT, badFp) is PairResult.Failure,
                    "Direct must reject non-base64url fingerprint $badFp",
                )
                assertTrue(directBad.events.isEmpty())

                val relayBad = Fixture()
                assertTrue(
                    relayBad.policy.pair("https://new", "ABCDEF", Session.ENDPOINT_RELAY, badFp) is PairResult.Failure,
                    "Relay must reject non-base64url fingerprint $badFp",
                )
                assertTrue(relayBad.events.isEmpty())
            }

            // Valid base64url 22-char fingerprint accepted on relay too
            val relayGood = Fixture(initialSession = false)
            assertEquals(
                PairResult.Success,
                relayGood.policy.pair("https://new", "ABCDEF", Session.ENDPOINT_RELAY, "qLNV4haRjb3tLsm-JOmlOP"),
            )
        }

    @Test
    fun registerApnsTokenResultValidatesLowercaseHexAndNullsEnvironmentOnEmptyClearToken() =
        runTest {
            val f = Fixture().apply { pushPlatform = SessionPushPlatform.IOS; direct = false }

            // Non-hex, uppercase, odd-length, or whitespace tokens rejected as PERMANENT_FAILURE without sending
            for (badToken in listOf("AABBCCDD", "apns-token", "abc", "aa bb", "zzzz")) {
                assertEquals(
                    PushRegistrationResult.PERMANENT_FAILURE,
                    f.policy.registerApnsTokenResult(badToken, "sandbox"),
                    "Invalid APNs token '$badToken' must be rejected",
                )
            }
            assertTrue(f.pushRequests.isEmpty())

            // Clearing with empty token "" and valid environment nulls environment before sending
            assertEquals(PushRegistrationResult.OK, f.policy.registerApnsTokenResult("", "sandbox"))
            assertEquals(listOf(listOf("fcm", "false", "ios", "", null)), f.pushRequests)
        }

    @Test
    fun logoutWipesCredentialsAndCallsOnSessionClearedEvenWhenClearLocalSessionThrows() =
        runTest {
            var credentialsCleared = false
            var sessionClearedHook = false
            val platform =
                object : SessionPlatform {
                    override fun currentSession(): Session =
                        Session("old", "https://old", "Old", "old-device", "old-token", "old-key")

                    override fun newRelayId(): String = "new"

                    override fun saveSession(session: Session) = Unit

                    override suspend fun clearLocalSession() {
                        throw IllegalStateException("Room DB corrupted")
                    }

                    override suspend fun clearCredentialsAndSettings() {
                        credentialsCleared = true
                    }

                    override fun onSessionCleared() {
                        sessionClearedHook = true
                    }

                    override suspend fun currentToken(): String? = null

                    override fun deviceName(): String = "Phone"

                    override suspend fun directPush(): Boolean = false

                    override suspend fun setDirectPush(direct: Boolean) = Unit

                    override fun startDirectPush() = Unit

                    override fun stopDirectPush() = Unit

                    override fun startConnection() = Unit
                }
            val policy =
                SessionPolicy(
                    normalizeUrl = { it },
                    healthz = { ApiResult.Ok(HealthResponse()) },
                    pairDevice = { _, _, _, _ -> ApiResult.Ok(PairDeviceResponse("d", "t", "k")) },
                    putPush = { _, _, _, _, _ -> ApiResult.Ok(OkResponse()) },
                    revokeDevice = { ApiResult.Ok(OkResponse()) },
                    platform = platform,
                )

            assertFailsWith<IllegalStateException> { policy.logout() }
            assertTrue(credentialsCleared, "clearCredentialsAndSettings must run in finally even if clearLocalSession throws")
            assertTrue(sessionClearedHook, "onSessionCleared must run in finally even if clearLocalSession throws")
        }

    @Test
    fun directSessionSkipsFcmTokenFetchAndUploadAcrossPairApplyAndRegister() =
        runTest {
            val f =
                Fixture(initialSession = false).apply {
                    fcm = "fcm-token-should-not-leak"
                    direct = true
                }
            assertEquals(
                PairResult.Success,
                f.policy.pair(
                    "https://direct.example",
                    "ABCDEF",
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
                ),
            )
            assertFalse("token" in f.events, "Direct Mode pairing must not fetch FCM token")
            assertTrue("pair:https://direct.example:ABCDEF:Phone:null" in f.events)
            assertEquals(listOf(listOf(null, "true", null, null, null)), f.pushRequests)

            f.events.clear()
            f.pushRequests.clear()
            f.policy.applyPushChannels(true)
            assertFalse("token" in f.events, "applyPushChannels on Direct session must not fetch FCM token")
            assertEquals(listOf(listOf(null, "true", null, null, null)), f.pushRequests)

            f.events.clear()
            f.pushRequests.clear()
            assertEquals(
                PushRegistrationResult.OK,
                f.policy.registerFcmTokenResult("fcm-token-should-not-leak"),
            )
            assertTrue(f.pushRequests.isEmpty(), "registerFcmTokenResult on Direct session must skip PUT /v1/devices/me/push")
        }
}
