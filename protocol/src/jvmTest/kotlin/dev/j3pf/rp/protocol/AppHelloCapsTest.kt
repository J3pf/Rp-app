package dev.j3pf.rp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `app.hello.caps` es la capacidad que hace que el relay entregue contenido sellado a este
 * dispositivo (PROTOCOLO-V2 §6, relay `appGateway`: `conn.enc1 = (d.caps ?? []).includes("enc1")`).
 * El campo es opcional y sólo debe viajar cuando la app puede abrir de verdad lo sellado.
 */
class AppHelloCapsTest {
    @Test
    fun `carries enc1 on the wire when the app advertises it`() {
        val encoded =
            RpJson.encodeToString(
                AppHello.serializer(),
                AppHello(deviceId = "device-1", app = AppInfo(version = "0.11.0"), caps = listOf("enc1")),
            )

        assertTrue(encoded.contains("\"caps\":[\"enc1\"]"), "encoded hello must carry caps: $encoded")
        assertEquals(listOf("enc1"), RpJson.decodeFromString(AppHello.serializer(), encoded).caps)
    }

    @Test
    fun `omits caps entirely when the app cannot open sealed content`() {
        val encoded =
            RpJson.encodeToString(
                AppHello.serializer(),
                AppHello(deviceId = "device-1", app = AppInfo(version = "0.11.0")),
            )

        // explicitNulls = false: no `caps` key at all, never `"caps":null`. The relay treats a
        // missing field and an absent capability the same, and a false advertisement is worse.
        assertFalse(encoded.contains("caps"), "encoded hello must not mention caps: $encoded")
        assertNull(RpJson.decodeFromString(AppHello.serializer(), encoded).caps)
    }

    @Test
    fun `decodes a relay-shaped hello that announces the capability`() {
        val raw = """{"deviceId":"device-1","app":{"version":"0.11.0"},"subscriptions":"all","caps":["enc1"]}"""

        val hello = RpJson.decodeFromString(AppHello.serializer(), raw)

        assertEquals(listOf("enc1"), hello.caps)
        assertEquals("device-1", hello.deviceId)
    }

    @Test
    fun `decodes a hello from a peer that never announces capabilities`() {
        val raw = """{"deviceId":"device-1","app":{"version":"0.10.0"}}"""

        val hello = RpJson.decodeFromString(AppHello.serializer(), raw)

        assertNull(hello.caps)
    }
}
