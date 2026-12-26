package io.github.xiaoyuto233.quotadeck.data.local.security

import kotlinx.serialization.Serializable

/**
 * Local-only credential payload encrypted via Tink + Android Keystore.
 * Never serialized into Room, logs, or export files.
 */
@Serializable
data class CredentialPayload(
    val apiKey: String? = null,
    val accessKeyId: String? = null,
    val accessKeySecret: String? = null,
    val refreshToken: String? = null,
    val projectId: String? = null,
    val orgId: String? = null,
    val cookiesJson: String? = null,
    val authJson: String? = null,
    val extraFields: Map<String, String> = emptyMap(),
)
