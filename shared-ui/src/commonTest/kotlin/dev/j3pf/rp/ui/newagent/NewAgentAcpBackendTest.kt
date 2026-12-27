package dev.j3pf.rp.ui.newagent

import dev.j3pf.rp.protocol.HostAgyCatalogResult
import dev.j3pf.rp.protocol.HostBackends
import dev.j3pf.rp.protocol.HostInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NewAgentAcpBackendTest {
    @Test
    fun `acp backend appears only for agy launcher while keeping herdr first`() {
        val host =
            HostInfo(
                machineId = "M1",
                hostname = "devbox",
                online = true,
                backends = HostBackends(herdr = "0.9.0", acp = "1.6.4"),
                defaultBackend = "herdr",
                launchers = listOf("pi", "agy"),
                defaultLauncher = "pi",
            )

        val piUi = NewAgentUi(host = host, form = NewAgentForm(machineId = "M1", launcher = "pi"))
        assertFalse("acp" in piUi.backends)
        assertEquals("herdr", piUi.effectiveBackend)

        val agyUi = NewAgentUi(host = host, form = NewAgentForm(machineId = "M1", launcher = "agy"))
        assertEquals(listOf("herdr", "acp"), agyUi.backends)
        assertEquals("herdr", agyUi.effectiveBackend)
        assertEquals("AGY ACP", backendLabel("acp"))

        val catalogOnlyHost = host.copy(backends = HostBackends(herdr = "0.9.0", acp = null))
        val catalogUi =
            NewAgentUi(
                host = catalogOnlyHost,
                form =
                    NewAgentForm(
                        machineId = "M1",
                        launcher = "agy",
                        agyCatalog = HostAgyCatalogResult(available = true, acpAvailable = true),
                    ),
            )
        assertTrue("acp" in catalogUi.backends)
    }
}
