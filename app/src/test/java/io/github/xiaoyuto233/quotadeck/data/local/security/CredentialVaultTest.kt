package io.github.xiaoyuto233.quotadeck.data.local.security

import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.security.GeneralSecurityException

class CredentialVaultTest {

    private lateinit var store: InMemoryVaultStore
    private lateinit var vault: CredentialVault

    @Before
    fun setUp() {
        AeadConfig.register()
        val keysetHandle = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        val aead = keysetHandle.getPrimitive(Aead::class.java)
        store = InMemoryVaultStore()
        vault = CredentialVault(aead = aead, store = store)
    }

    @Test
    fun `encrypts and decrypts credentials while keeping ciphertext opaque`() = runTest {
        val secretKey = "sk-super-secret-deepseek-999"
        val payload = CredentialPayload(apiKey = secretKey, extraFields = mapOf("region" to "cn"))

        vault.save("account-alpha", payload)

        val rawStored = store.map["cred_account-alpha"]
        assertNotNull(rawStored)
        assertFalse(rawStored!!.contains(secretKey))

        val loaded = vault.load("account-alpha")
        assertEquals(payload, loaded)
    }

    @Test
    fun `deleting account erases encrypted record`() = runTest {
        vault.save("account-beta", CredentialPayload(apiKey = "sk-beta"))
        assertNotNull(vault.load("account-beta"))

        vault.delete("account-beta")
        assertNull(vault.load("account-beta"))
    }

    @Test
    fun `swapping ciphertext across accountIds fails AEAD associated data verification`() = runTest {
        vault.save("account-1", CredentialPayload(apiKey = "sk-one"))
        val stolenCiphertext = store.map["cred_account-1"]!!
        store.map["cred_account-2"] = stolenCiphertext

        assertThrows(GeneralSecurityException::class.java) {
            kotlinx.coroutines.runBlocking {
                vault.load("account-2")
            }
        }
    }

    private class InMemoryVaultStore : VaultBackingStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }
}
