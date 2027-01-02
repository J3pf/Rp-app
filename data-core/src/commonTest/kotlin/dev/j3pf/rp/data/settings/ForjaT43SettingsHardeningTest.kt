package dev.j3pf.rp.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import dev.j3pf.rp.data.ports.FakeSettingsStore
import dev.j3pf.rp.data.repo.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class InMemoryPreferencesDataStore(
    initial: Preferences = emptyPreferences(),
) : DataStore<Preferences> {
    private val state = MutableStateFlow(initial)
    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val next = transform(state.value)
        state.value = next
        return next
    }
}

class ForjaT43SettingsHardeningTest {
    @Test
    fun dataStoreSettingsStoreGuardsNonFiniteFontScalesOnReadAndWrite() =
        runTest {
            val corrupted =
                mutablePreferencesOf(
                    SettingsKeys.CHAT_FONT_SCALE to Float.NaN,
                    SettingsKeys.FILE_VIEWER_FONT_SCALE to Float.POSITIVE_INFINITY,
                )
            val ds = InMemoryPreferencesDataStore(corrupted)
            val store = DataStoreSettingsStore(ds)

            val initial = store.settings.first()
            assertEquals(1.0f, initial.chatFontScale)
            assertEquals(AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE, initial.fileViewerFontScale)

            store.setChatFontScale(Float.NaN)
            store.setFileViewerFontScale(Float.NEGATIVE_INFINITY)
            val afterNaN = store.settings.first()
            assertEquals(1.0f, afterNaN.chatFontScale)
            assertEquals(AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE, afterNaN.fileViewerFontScale)

            store.setChatFontScale(Float.POSITIVE_INFINITY)
            store.setFileViewerFontScale(Float.NaN)
            val afterInf = store.settings.first()
            assertEquals(1.0f, afterInf.chatFontScale)
            assertEquals(AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE, afterInf.fileViewerFontScale)
        }

    @Test
    fun fakeSettingsStoreImplementsAllSevenAdditionalSetters() =
        runTest {
            val store = FakeSettingsStore()
            store.setMultitaskGrouping(AppSettings.MULTITASK_FOLDER)
            store.setAgentsViewMode(AppSettings.AGENTS_VIEW_GALLERY)
            store.setAgentsGroupByProject(true)
            store.setShowThinkingByDefault(true)
            store.setAgentPinned("m1:a1", true)
            store.setPromptSnippets(listOf("  hello  ", "", "hello", "world"))
            store.setFileViewerFontScale(1.15f)

            val s = store.settings.value
            assertEquals(AppSettings.MULTITASK_FOLDER, s.multitaskGrouping)
            assertEquals(AppSettings.AGENTS_VIEW_GALLERY, s.agentsViewMode)
            assertTrue(s.agentsGroupByProject)
            assertTrue(s.showThinkingByDefault)
            assertEquals(setOf("m1:a1"), s.pinnedAgents)
            assertEquals(listOf("hello", "world"), s.promptSnippets)
            assertEquals(1.15f, s.fileViewerFontScale)

            store.setAgentPinned("m1:a1", false)
            assertTrue(store.settings.value.pinnedAgents.isEmpty())

            store.setChatFontScale(Float.NaN)
            store.setFileViewerFontScale(Float.POSITIVE_INFINITY)
            assertEquals(1.0f, store.settings.value.chatFontScale)
            assertEquals(
                AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE,
                store.settings.value.fileViewerFontScale,
            )
        }
}
