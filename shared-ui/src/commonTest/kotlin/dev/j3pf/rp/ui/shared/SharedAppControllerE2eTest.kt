package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.protocol.ContentCodec
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SharedAppControllerE2eTest {
    @Test
    fun `controller registers unseal and websocket preserves content sealed for an unknown key`() {
        val previousResolver = ContentCodec.unseal
        val previousDirectoryCallback = E2eContentHub.onDirectoryUsable
        E2eContentHub.onDirectoryUsable = null
        ContentCodec.unseal = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var controller: SharedAppController? = null

        try {
            val active = createInMemorySocketController(scope)
            controller = active
            assertNotNull(ContentCodec.unseal)
            assertNotNull(E2eContentHub.onDirectoryUsable, "directory usability must trigger a fresh app.hello")

            val body =
                buildJsonObject {
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("seq", JsonPrimitive(3))
                                    put(
                                        "lastPreview",
                                        buildJsonObject {
                                            put("s", JsonPrimitive(1))
                                            put("k", JsonPrimitive("unknown-controller-wiring-key"))
                                            put("n", JsonPrimitive("nonce"))
                                            put("c", JsonPrimitive("ciphertext"))
                                        },
                                    )
                                },
                            )
                        },
                    )
                }
            var received: Envelope? = null
            val collector =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    active.wsClient.messages
                        .take(1)
                        .collect { received = it }
                }

            val inbound = Envelope(t = MsgType.AGENT_HISTORY, d = body).encode()
            active.wsClient.onText(inbound)

            val delivered = assertNotNull(received)
            assertEquals(body, delivered.d)
            assertTrue(collector.isCompleted)
        } finally {
            controller?.dispose()
            scope.cancel()
            ContentCodec.unseal = previousResolver
            E2eContentHub.onDirectoryUsable = previousDirectoryCallback
        }
    }
}
