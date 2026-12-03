package dev.j3pf.rp.platform

import dev.j3pf.rp.BuildConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidPlatformInfoTest {
    @Test
    fun reportsBuildConfigValuesForTheFlavourItWasCompiledFor() {
        val info = AndroidPlatformInfo()

        assertEquals(BuildConfig.VERSION_NAME, info.versionName)
        assertEquals(BuildConfig.VERSION_CODE.toLong(), info.versionCode)
        // Assert the flavour this test task was compiled for, not a literal: the same source runs
        // under the direct and the fcm test tasks, and a literal made `./gradlew test` un-greenable.
        assertEquals(BuildConfig.FLAVOR, info.flavor)
        assertTrue(BuildConfig.FLAVOR.isNotBlank())
    }
}
