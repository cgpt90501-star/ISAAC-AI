package com.mutebi.isaacai

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A real-device instrumentation smoke test.
 *
 * ActivityScenario.launch() fails the test if MainActivity cannot be created.
 * This verifies that the APK installs and its main screen starts on Android,
 * rather than relying on compilation alone.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {

    @Test
    fun mainActivityInstallsAndLaunches() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull("MainActivity must have a window after launch", activity.window)
            }
        }
    }
}
