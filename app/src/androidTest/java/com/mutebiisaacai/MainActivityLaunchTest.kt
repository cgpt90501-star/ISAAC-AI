package com.mutebi.isaacai

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator smoke tests for the current Working Space app entry point.
 * These tests verify installation, launch, and first-frame visibility only.
 * They do not claim to verify all phone-control or third-party app features.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {

    @Test
    fun mainActivityInstallsAndLaunches() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull("MainActivity must have a window after launch", activity.window)
                assertTrue("MainActivity must remain active after launch", !activity.isFinishing)
            }
        }
    }

    @Test
    fun mainActivityRendersVisibleLaidOutWindow() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val decor = activity.window?.decorView
                assertNotNull("The app must provide a window decor view", decor)
                assertTrue("The first app screen must be visible", decor!!.isShown)
                assertTrue("The first app screen must have a measured width", decor.width > 0)
                assertTrue("The first app screen must have a measured height", decor.height > 0)
            }
        }
    }
}
