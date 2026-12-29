package com.aninya.core.datastore

import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.common.AppMessages
import com.aninya.core.common.LocalProfiles
import java.security.KeyStoreException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureTokenStoreTest {
    @Test
    fun unavailableKeystorePreservesTheExistingAccountAndLogoutCanStillClearIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AppMessages.install(context.resources)
        val profile = LocalProfiles(context).forInjection()
        val account = "fixture-" + UUID.randomUUID()
        val access = "$account-token"
        val owner = "$account-id"
        val healthy = SecureTokenStore(context, profile)
        val requests = mutableListOf<Boolean>()
        val unavailable = SecureTokenStore(context, profile) { create ->
            requests += create
            throw KeyStoreException("simulated transient failure")
        }
        try {
            assertTrue(healthy.putSecrets(mapOf(access to "previous", owner to "17")))
            assertNull(unavailable.getSecret(access))
            assertFalse(unavailable.putSecrets(linkedMapOf(owner to null, access to "replacement")))
            assertEquals(listOf(false, true), requests)
            val reopened = SecureTokenStore(context, profile)
            assertEquals("previous", reopened.getSecret(access))
            assertEquals("17", reopened.getSecret(owner))
            assertTrue(unavailable.putSecrets(mapOf(access to null, owner to null)))
            assertEquals(listOf(false, true), requests)
            assertNull(healthy.getSecret(access))
            assertNull(healthy.getSecret(owner))
        } finally {
            healthy.putSecrets(mapOf(access to null, owner to null))
        }
    }
}
