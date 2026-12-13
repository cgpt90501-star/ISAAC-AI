package com.mutebi.isaacai

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IsaacBackendTokenVaultTest {
    @Test
    fun encryptsReadsAndClearsBackendToken() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = IsaacBackendTokenVault(context)
        vault.clear()

        val token = "demo-backend-token-".repeat(3)
        vault.save(token)

        assertEquals(token, vault.read())
        assertTrue(vault.hasToken())

        val stored = context.getSharedPreferences(
            "isaac_backend_secure_store", Context.MODE_PRIVATE
        ).getString("encrypted_backend_token", null)
        assertTrue(stored != null)
        assertFalse(stored!!.contains(token))

        vault.clear()
        assertNull(vault.read())
        assertFalse(vault.hasToken())
    }
}
