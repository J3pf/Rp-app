package dev.j3pf.rp.data.crypto

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * La capacidad que la app anuncia en `app.hello` depende de si puede abrir contenido sellado de
 * verdad. Anunciar `enc1` sin identidad E2E sería un par que promete lo que no cumple; no anunciarlo
 * con identidad deja al relay mandando sólo la variante sin contenido para siempre (relay filtra por
 * `c.deviceId === sealedFor && c.enc1 === true`).
 */
class E2eContentHubCapsTest {
    private val keys = mutableMapOf<String, String>()

    private val store =
        object : DeviceKeyStore {
            override fun readDeviceKey(tag: String): String? = keys[tag]

            override fun writeDeviceKey(
                tag: String,
                value: String,
            ) {
                keys[tag] = value
            }
        }

    @AfterTest
    fun tearDown() {
        E2eContentHub.reset()
    }

    @Test
    fun `announces enc1 only once a device identity exists`() {
        E2eContentHub.reset()
        assertNull(E2eContentHub.advertisedCaps(), "no identity installed means no capability to announce")

        val installed = E2eContentHub.install(store)
        assertNotNull(installed, "installing with a writable store must create the device identity")
        assertEquals(listOf(E2eContentHub.CAP_ENC), E2eContentHub.advertisedCaps())

        E2eContentHub.reset()
        assertNull(E2eContentHub.advertisedCaps(), "after reset the app can no longer open sealed content")
    }

    @Test
    fun `the announcement survives a second install over the same identity`() {
        E2eContentHub.install(store)
        val firstCaps = E2eContentHub.advertisedCaps()

        E2eContentHub.install(store)

        assertEquals(firstCaps, E2eContentHub.advertisedCaps())
        assertEquals(1, keys.size, "re-installing must reuse the persisted identity, not create a second one")
    }

    @Test
    fun `a sealed body from an unknown machine is left untouched instead of crashing`() {
        E2eContentHub.install(store)
        val sealedBody =
            buildJsonObject {
                put("title", JsonPrimitive("prompt sellado por una máquina que no conocemos"))
                put(
                    "message",
                    buildJsonObject {
                        put("k", JsonPrimitive("no-such-machine-key"))
                        put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                        put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                    },
                )
            }

        val resolved = E2eContentHub.resolve("prompt.opened", sealedBody, "p1")

        // The content stays as it arrived: no exception, nothing invented, nothing dropped.
        assertEquals(sealedBody, resolved)
    }
}
