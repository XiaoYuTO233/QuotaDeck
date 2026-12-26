package io.github.xiaoyuto233.quotadeck.data.local.security

import android.content.Context
import android.content.SharedPreferences
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

interface VaultBackingStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class SharedPrefsVaultBackingStore(
    private val prefs: SharedPreferences,
) : VaultBackingStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

/**
 * Pure-local encrypted vault using Google Tink AEAD (AES256-GCM) backed by Android Keystore.
 * Associated Data is bound to accountId so ciphertext cannot be replayed across accounts.
 * Intentionally exposes NO bulk-export API to preserve the strict non-export security boundary.
 */
class CredentialVault(
    private val aead: Aead,
    private val store: VaultBackingStore,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    },
) {
    suspend fun save(accountId: String, payload: CredentialPayload) = withContext(Dispatchers.IO) {
        require(accountId.isNotBlank()) { "accountId must not be blank" }
        val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val aad = accountId.toByteArray(Charsets.UTF_8)
        val ciphertext = aead.encrypt(plaintext, aad)
        val encoded = Base64.getEncoder().encodeToString(ciphertext)
        store.putString(storageKey(accountId), encoded)
    }

    suspend fun load(accountId: String): CredentialPayload? = withContext(Dispatchers.IO) {
        val encoded = store.getString(storageKey(accountId)) ?: return@withContext null
        val ciphertext = Base64.getDecoder().decode(encoded)
        val aad = accountId.toByteArray(Charsets.UTF_8)
        val plaintext = aead.decrypt(ciphertext, aad)
        json.decodeFromString<CredentialPayload>(plaintext.toString(Charsets.UTF_8))
    }

    suspend fun delete(accountId: String) = withContext(Dispatchers.IO) {
        store.remove(storageKey(accountId))
    }

    private fun storageKey(accountId: String): String = "cred_$accountId"

    companion object {
        private const val KEYSET_NAME = "quotadeck_tink_keyset"
        private const val KEYSET_PREF_FILE = "quotadeck_tink_keyset_prefs"
        private const val VAULT_PREF_FILE = "quotadeck_encrypted_vault_prefs"
        private const val MASTER_KEY_URI = "android-keystore://quotadeck_master_key_v1"

        fun createAndroidVault(context: Context, json: Json): CredentialVault {
            AeadConfig.register()
            val keysetHandle = AndroidKeysetManager.Builder()
                .withSharedPref(context.applicationContext, KEYSET_NAME, KEYSET_PREF_FILE)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
            val aead = keysetHandle.getPrimitive(Aead::class.java)
            val prefs = context.applicationContext.getSharedPreferences(
                VAULT_PREF_FILE,
                Context.MODE_PRIVATE,
            )
            return CredentialVault(
                aead = aead,
                store = SharedPrefsVaultBackingStore(prefs),
                json = json,
            )
        }
    }
}
