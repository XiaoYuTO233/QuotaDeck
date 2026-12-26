package io.github.xiaoyuto233.quotadeck.engine.signing

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

data class SignedHeadersResult(
    val headers: Map<String, String>,
    val canonicalRequest: String,
    val stringToSign: String,
)

/**
 * Lightweight Alibaba Cloud OpenAPI V3 (ACS3-HMAC-SHA256) request signer with zero SDK dependencies.
 */
object AliyunV3Signer {

    private const val ALGORITHM = "ACS3-HMAC-SHA256"
    private val DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    fun sign(
        method: String,
        host: String,
        canonicalPath: String = "/",
        queryParams: Map<String, String> = emptyMap(),
        action: String,
        version: String,
        body: ByteArray = ByteArray(0),
        accessKeyId: String,
        accessKeySecret: String,
        timestamp: Instant = Instant.now(),
        nonce: String = UUID.randomUUID().toString().replace("-", ""),
        contentType: String? = null,
    ): SignedHeadersResult {
        val xAcsDate = DATE_FORMATTER.format(timestamp)
        val payloadHash = if (body.isEmpty()) {
            SigningCrypto.EMPTY_SHA256_HEX
        } else {
            SigningCrypto.sha256Hex(body)
        }

        val headersToSign = sortedMapOf<String, String>()
        headersToSign["host"] = host.trim()
        headersToSign["x-acs-action"] = action.trim()
        headersToSign["x-acs-content-sha256"] = payloadHash
        headersToSign["x-acs-date"] = xAcsDate
        headersToSign["x-acs-signature-nonce"] = nonce
        headersToSign["x-acs-version"] = version.trim()
        if (!contentType.isNullOrBlank()) {
            headersToSign["content-type"] = contentType.trim()
        }

        val canonicalUri = SigningCrypto.rfc3986EncodePath(canonicalPath)
        val canonicalQuery = queryParams.entries
            .sortedBy { it.key }
            .joinToString("&") { (k, v) ->
                "${SigningCrypto.rfc3986Encode(k)}=${SigningCrypto.rfc3986Encode(v)}"
            }

        val canonicalHeaders = buildString {
            headersToSign.forEach { (k, v) ->
                append(k.lowercase()).append(':').append(v.trim()).append('\n')
            }
        }
        val signedHeaderNames = headersToSign.keys.joinToString(";") { it.lowercase() }

        val canonicalRequest = buildString {
            append(method.uppercase()).append('\n')
            append(canonicalUri).append('\n')
            append(canonicalQuery).append('\n')
            append(canonicalHeaders).append('\n')
            append(signedHeaderNames).append('\n')
            append(payloadHash)
        }

        val hashedCanonicalRequest = SigningCrypto.sha256Hex(canonicalRequest)
        val stringToSign = "$ALGORITHM\n$hashedCanonicalRequest"
        val signature = SigningCrypto.hmacSha256Hex(
            accessKeySecret.toByteArray(Charsets.UTF_8),
            stringToSign,
        )

        val authorization =
            "$ALGORITHM Credential=$accessKeyId,SignedHeaders=$signedHeaderNames,Signature=$signature"

        val finalHeaders = linkedMapOf<String, String>().apply {
            putAll(headersToSign)
            put("Authorization", authorization)
        }
        return SignedHeadersResult(
            headers = finalHeaders,
            canonicalRequest = canonicalRequest,
            stringToSign = stringToSign,
        )
    }
}
