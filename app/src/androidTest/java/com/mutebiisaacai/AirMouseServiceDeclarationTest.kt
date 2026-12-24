package com.mutebi.isaacai

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AirMouseServiceDeclarationTest {
    @Test
    fun cameraServiceAndGestureAccessibilityAreDeclared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val cameraInfo = pm.getServiceInfo(
            ComponentName(context, IsaacAirMouseService::class.java),
            PackageManager.GET_META_DATA
        )
        assertEquals(false, cameraInfo.exported)
        if (Build.VERSION.SDK_INT >= 29) {
            assertTrue(
                cameraInfo.foregroundServiceType and
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA != 0
            )
        }

        val accessibilityInfo = pm.getServiceInfo(
            ComponentName(context, AirMouseAccessibilityService::class.java),
            PackageManager.GET_META_DATA
        )
        assertEquals("android.permission.BIND_ACCESSIBILITY_SERVICE", accessibilityInfo.permission)
        val configId = accessibilityInfo.metaData?.getInt("android.accessibilityservice") ?: 0
        assertTrue("Accessibility service XML must be attached", configId != 0)
        val parser = context.resources.getXml(configId)
        try {
            var foundRoot = false
            while (parser.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG) {
                    foundRoot = true
                    assertTrue(
                        "Air Mouse accessibility must be allowed to dispatch gestures",
                        parser.getAttributeBooleanValue(
                            "http://schemas.android.com/apk/res/android",
                            "canPerformGestures",
                            false
                        )
                    )
                    break
                }
                parser.next()
            }
            assertTrue("Accessibility service XML must have a root element", foundRoot)
        } finally {
            parser.close()
        }

        val requested = pm.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        ).requestedPermissions.orEmpty().toSet()
        assertNotNull(requested)
        assertTrue("Camera permission is required", "android.permission.CAMERA" in requested)
        assertTrue("Overlay permission is required", "android.permission.SYSTEM_ALERT_WINDOW" in requested)
        assertTrue("Camera foreground-service permission is required", "android.permission.FOREGROUND_SERVICE_CAMERA" in requested)
    }
}
