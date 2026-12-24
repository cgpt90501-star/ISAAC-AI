package com.mutebi.isaacai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IsaacDiagnosticTokenVaultTest {

    @Test
    fun firstGeneratedDiagnosticTokenIsPersistedAndHasStrongShape() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("isaac_exness_diagnostic_secure_store", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val vault = IsaacDiagnosticTokenVault(context)

        val generated = vault.generateAndSaveToken()

        org.junit.Assert.assertTrue(generated.length >= 40)
        org.junit.Assert.assertTrue(generated.none(Char::isWhitespace))
        assertEquals(generated, vault.read())
        prefs.edit().clear().commit()
    }

    @Test
    fun generatingAgainCannotSilentlyReplaceAnExistingDiagnosticToken() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("isaac_exness_diagnostic_secure_store", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val vault = IsaacDiagnosticTokenVault(context)
        val original = "existing-diagnostic-token-".repeat(3)
        vault.save(original)

        assertThrows(IllegalStateException::class.java) {
            vault.generateAndSaveToken()
        }
        assertEquals(original, vault.read())
        prefs.edit().clear().commit()
    }
}
