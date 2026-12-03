package dev.j3pf.rp.data.secure

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.data.crypto.DEVICE_KEY_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * REAL save/load/clear round-trip pins for `SecretStore` under Robolectric — no vacuous scaffold
 * assertions. The probe run (2026-11-06) proved Tink `AndroidKeysetManager` works in Robolectric:
 * `save()` writes all six encrypted fields into `rp_secrets`, `rp_keyset` persists, and a FRESH
 * instance decrypts back. What stays device-bound (UNPROVEN - needs device, S14): real Android
 * Keystore master-key readability on an upgraded install, and the keyset-corruption reset path.
 *
 * Each test runs in its own Robolectric sandbox (fresh app data dir).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecretStoreScaffoldTest {
    private lateinit var context: Context

    private val session =
        Session(
            relayId = "rp-roundtrip",
            relayUrl = "https://relay.example:10000",
            relayName = "PC de escritorio",
            deviceId = "device-f-1994",
            deviceToken = "device-token-secret-12345",
            pushKey = "push-key-Φ-9f",
        )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun freshInstallHasNoSessionAndOnlyTheDeviceIdentityInPrefs() {
        val store = SecretStore(context)
        assertNull(store.current())
        assertNull(store.session.value)
        // La app crea su par E2E al arrancar (PROTOCOLO-V2 §1); no hay sesión ni credenciales todavía.
        val prefs = context.getSharedPreferences("rp_secrets", Context.MODE_PRIVATE)
        assertTrue("only the e2e device key may exist, found ${prefs.all.keys}", prefs.all.keys.all { it == "rp_device_e2e" })
        assertNull(store.readDeviceKey("no-existe"))
    }

    @Test
    fun newRelayIdIsEightBytesAsSixteenLowercaseHexCharsAndUniquePerCall() {
        val store = SecretStore(context)
        val a = store.newRelayId()
        val b = store.newRelayId()
        assertTrue("'$a' must be 8 bytes as 16 lowercase hex", a.matches(Regex("^[0-9a-f]{16}$")))
        assertTrue("'$b' must be 8 bytes as 16 lowercase hex", b.matches(Regex("^[0-9a-f]{16}$")))
        assertNotEquals(a, b)
    }

    @Test
    fun saveRoundTripsEveryFieldThroughAFreshInstance() {
        val store1 = SecretStore(context)
        store1.save(session)

        // Encrypted at rest (S18 + APP-PERF-04): packed single encrypted session_v2 entry, no plaintext leaked.
        val prefs = context.getSharedPreferences("rp_secrets", Context.MODE_PRIVATE)
        // One packed session entry; the E2E device identity is a separate entry created at app start.
        assertEquals(setOf(SecretStore.K_SESSION_V2), prefs.all.keys - DEVICE_KEY_TAG)
        assertTrue(prefs.contains(SecretStore.K_SESSION_V2))
        prefs.all.forEach { (k, v) ->
            val raw = v.toString()
            listOf(session.deviceToken, session.pushKey, session.deviceId, session.relayId)
                .forEach { secret -> assertTrue("field $k leaked plaintext", !raw.contains(secret)) }
        }

        // A FRESH instance (new process) decrypts the same file back to the IDENTICAL session.
        val store2 = SecretStore(context)
        val back = store2.current()
        assertEquals(session, back)
        assertEquals(session, store2.session.value)
    }

    @Test
    fun aDirectSessionPersistsItsEndpointKindAndPinnedFingerprint() {
        val direct =
            session.copy(
                endpointKind = Session.ENDPOINT_DIRECT,
                fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
            )
        SecretStore(context).save(direct)

        val prefs = context.getSharedPreferences("rp_secrets", Context.MODE_PRIVATE)
        // The packed session_v2 entry carries endpointKind and fingerprint inside the ciphertext.
        assertEquals(setOf(SecretStore.K_SESSION_V2), prefs.all.keys - DEVICE_KEY_TAG)
        prefs.all.forEach { (k, v) ->
            assertTrue("field $k leaked plaintext", !v.toString().contains(direct.fingerprint!!))
        }

        val back = SecretStore(context).current()
        assertEquals(direct, back)
        assertTrue(back?.isDirect == true)
    }

    @Test
    fun aSessionWithNoPinnedIdentityReadsBackAsAPlainRelayPairing() {
        // A relay pairing carries neither field, so both travel as their defaults.
        SecretStore(context).save(session)

        val back = SecretStore(context).current()
        assertEquals(Session.ENDPOINT_RELAY, back?.endpointKind)
        assertNull(back?.fingerprint)
        assertTrue(back?.isDirect == false)
    }

    @Test
    fun thePackedSessionAssertionIsNotVacuous() {
        // Negative control for the intent assertion above: if an unexpected key appears in the store,
        // `keys - DEVICE_KEY_TAG` must stop being exactly {session_v2}. Without this, "we changed the
        // assertion" would be indistinguishable from "we loosened it".
        SecretStore(context).save(session)
        val prefs = context.getSharedPreferences("rp_secrets", Context.MODE_PRIVATE)
        prefs.edit().putString("key-that-does-not-belong", "x").commit()

        assertNotEquals(setOf(SecretStore.K_SESSION_V2), prefs.all.keys - DEVICE_KEY_TAG)
    }

    @Test
    fun clearRemovesEverythingForFreshReaders() {
        val store1 = SecretStore(context)
        store1.save(session)
        store1.clear()

        assertNull(store1.current())
        assertNull(SecretStore(context).current())
        assertTrue(context.getSharedPreferences("rp_secrets", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun garbledCiphertextYieldsNullSessionInsteadOfCrashing() {
        val store1 = SecretStore(context)
        store1.save(session)

        // Corrupt session_v2 ciphertext directly at rest (as a damaged upgrade or tampering would).
        context
            .getSharedPreferences("rp_secrets", Context.MODE_PRIVATE)
            .edit()
            .putString(SecretStore.K_SESSION_V2, "###not-valid-base64@@@")
            .commit()

        // Tolerance contract SC-03: load fails soft -> null session, no exception escapes.
        val store2 = SecretStore(context)
        assertNull(store2.current())
        assertNull(store2.session.value)
    }
}
