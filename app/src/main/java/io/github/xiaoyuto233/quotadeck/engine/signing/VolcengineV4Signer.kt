package io.github.xiaoyuto233.quotadeck.engine.signing

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Lightweight Volcengine OpenAPI V4 (HMAC-SHA256) request signer with zero SDK dependencies.
 * Uses raw secretKey bytes (without AWS4 prefix) as the initial HMAC key per Volcengine V4 spec.
 */
object VolcengineV4Signer {

    private const val ALGORITHM = "HMAC-SHA256"
    private const val TERMINATOR = "request"
    private val X_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    private val SHORT_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC)

    fun sign(
        method: String,
        host: String,
        canonicalPath: String = "/",
        queryParams: Map<String, String>,
        region: String,
        service: String,
        body: ByteArray = ByteArray(0),
        accessKeyId: String,
        secretAccessKey: String,
        timestamp: Instant = Instant.now(),
        contentType: String? = null,
    ): SignedHeadersResult {
        val xDate = X_DATE_FORMATTER.format(timestamp)
        val shortDate = SHORT_DATE_FORMATTER.format(timestamp)
        val payloadHash = if (body.isEmpty()) {
            SigningCrypto.EMPTY_SHA256_HEX
        } else {
            SigningCrypto.sha256Hex(body)
        }

        val headersToSign = sortedMapOf<String, String>()
        headersToSign["host"] = host.trim()
        headersToSign["x-content-sha256"] = payloadHash
        headersToSign["x-date"] = xDate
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

        val credentialScope = "$shortDate/$region/$service/$TERMINATOR"
        val stringToSign = buildString {
            append(ALGORITHM).append('\n')
            append(xDate).append('\n')
            append(credentialScope).append('\n')
            append(SigningCrypto.sha256Hex(canonicalRequest))
        }

        val kDate = SigningCrypto.hmacSha256(secretAccessKey.toByteArray(Charsets.UTF_8), shortDate)
        val kRegion = SigningCrypto.hmacSha256(kDate, region)
        val kService = SigningCrypto.hmacSha256(kRegion, service)
        val kSigning = SigningCrypto.hmacSha256(kService, TERMINATOR)
        val signature = SigningCrypto.hmacSha256Hex(kSigning, stringToSign)

        val authorization =
            "$ALGORITHM Credential=$accessKeyId/$credentialScope, SignedHeaders=$signedHeaderNames, Signature=$signature"

        val finalHeaders = linkedMapOf<String, String>().apply {
            put("Host", headersToSign["host"]!!)
            put("X-Date", xDate)
            put("X-Content-Sha256", payloadHash)
            if (!contentType.isNullOrBlank()) {
                put("Content-Type", contentType.trim())
            }
            put("Authorization", authorization)
        }

        return SignedHeadersResult(
            headers = finalHeaders,
            canonicalRequest = canonicalRequest,
            stringToSign = stringToSign,
        )
    }
}
