package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.settings.SettingsKeys
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class ForjaT43KeyValueSettingsStoreTest {
    @Test
    fun guardsNonFiniteFontScalesOnLoadAndWrite() =
        runBlocking {
            val backing = InMemorySecretKeyValueBacking()
            backing.putString(SettingsKeys.K_CHAT_FONT_SCALE, "NaN")
            backing.putString(SettingsKeys.K_FILE_VIEWER_FONT_SCALE, "Infinity")

            val store = KeyValueSettingsStore(backing)
            assertEquals(1.0f, store.settings.value.chatFontScale)
            assertEquals(AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE, store.settings.value.fileViewerFontScale)

            store.setChatFontScale(Float.NaN)
            store.setFileViewerFontScale(Float.NEGATIVE_INFINITY)
            assertEquals(1.0f, store.settings.value.chatFontScale)
            assertEquals(AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE, store.settings.value.fileViewerFontScale)

            val reloaded = KeyValueSettingsStore(backing)
            assertEquals(1.0f, reloaded.settings.value.chatFontScale)
            assertEquals(AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE, reloaded.settings.value.fileViewerFontScale)
        }

    @Test
    fun mutedAndPinnedAgentsUseJsonArraysAndSupportLegacyCsvFallback() =
        runBlocking {
            val backing = InMemorySecretKeyValueBacking()
            // Legacy CSV persisted by older app versions must still decode cleanly.
            backing.putString(SettingsKeys.K_MUTED_AGENTS, "m1:a1,m1:a2")
            backing.putString(SettingsKeys.K_PINNED_AGENTS, "m1:p1,m1:p2")

            val legacyStore = KeyValueSettingsStore(backing)
            assertEquals(setOf("m1:a1", "m1:a2"), legacyStore.settings.value.mutedAgents)
            assertEquals(setOf("m1:p1", "m1:p2"), legacyStore.settings.value.pinnedAgents)

            // Agent IDs containing commas must round-trip losslessly as JSON arrays.
            val commaAgent = "m1:tab,with,commas"
            legacyStore.setAgentMuted(commaAgent, true)
            legacyStore.setAgentPinned(commaAgent, true)

            val reloaded = KeyValueSettingsStore(backing)
            assertEquals(setOf("m1:a1", "m1:a2", commaAgent), reloaded.settings.value.mutedAgents)
            assertEquals(setOf("m1:p1", "m1:p2", commaAgent), reloaded.settings.value.pinnedAgents)
        }

    @Test
    fun callbacksInvokeOutsideLockAndWipeResetsAllState() =
        runBlocking {
            val backing = InMemorySecretKeyValueBacking()
            val observedMuted = mutableListOf<Set<String>>()
            var storeRef: KeyValueSettingsStore? = null
            val store =
                KeyValueSettingsStore(
                    backing = backing,
                    onMutedAgentsChanged = { muted ->
                        observedMuted += muted
                        // Re-entrant state read from callback must never deadlock.
                        storeRef?.settings?.value
                    },
                )
            storeRef = store

            store.setAgentMuted("m1:a,1", true)
            store.setAgentPinned("m1:p,1", true)
            assertEquals(setOf("m1:a,1"), store.settings.value.mutedAgents)
            assertEquals(setOf("m1:p,1"), store.settings.value.pinnedAgents)

            store.wipe()
            assertEquals(emptySet(), store.settings.value.mutedAgents)
            assertEquals(emptySet(), store.settings.value.pinnedAgents)
            assertEquals(emptySet(), observedMuted.last())
        }
}
