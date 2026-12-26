package io.github.xiaoyuto233.quotadeck.engine.signing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CloudSignersTest {

    @Test
    fun `AliyunV3Signer produces spec-compliant ACS3-HMAC-SHA256 headers`() {
        val ts = Instant.parse("2026-12-26T08:00:00Z")
        val signed = AliyunV3Signer.sign(
            method = "POST",
            host = "business.aliyuncs.com",
            canonicalPath = "/",
            action = "QueryAccountBalance",
            version = "2017-12-14",
            body = ByteArray(0),
            accessKeyId = "LTAI_TEST_AK",
            accessKeySecret = "TEST_SECRET_KEY",
            timestamp = ts,
            nonce = "fixednonce123456",
        )

        assertEquals("QueryAccountBalance", signed.headers["x-acs-action"])
        assertEquals("2017-12-14", signed.headers["x-acs-version"])
        assertEquals("2026-12-26T08:00:00Z", signed.headers["x-acs-date"])
        assertEquals("fixednonce123456", signed.headers["x-acs-signature-nonce"])
        assertEquals(SigningCrypto.EMPTY_SHA256_HEX, signed.headers["x-acs-content-sha256"])

        val auth = signed.headers["Authorization"]!!
        assertTrue(auth.startsWith("ACS3-HMAC-SHA256 Credential=LTAI_TEST_AK,SignedHeaders="))
        assertTrue(
            auth.contains(
                "SignedHeaders=host;x-acs-action;x-acs-content-sha256;x-acs-date;x-acs-signature-nonce;x-acs-version",
            ),
        )
        assertTrue(auth.contains(",Signature="))
        val sigHex = auth.substringAfter(",Signature=")
        assertEquals(64, sigHex.length)

        // Determinism check
        val signedAgain = AliyunV3Signer.sign(
            method = "POST",
            host = "business.aliyuncs.com",
            canonicalPath = "/",
            action = "QueryAccountBalance",
            version = "2017-12-14",
            body = ByteArray(0),
            accessKeyId = "LTAI_TEST_AK",
            accessKeySecret = "TEST_SECRET_KEY",
            timestamp = ts,
            nonce = "fixednonce123456",
        )
        assertEquals(auth, signedAgain.headers["Authorization"])
    }

    @Test
    fun `VolcengineV4Signer produces spec-compliant HMAC-SHA256 headers and sorted query`() {
        val ts = Instant.parse("2026-12-26T08:00:00Z")
        val signed = VolcengineV4Signer.sign(
            method = "GET",
            host = "open.volcengineapi.com",
            canonicalPath = "/",
            queryParams = mapOf("Version" to "2022-01-01", "Action" to "QueryBalanceAcct"),
            region = "cn-north-1",
            service = "billing",
            body = ByteArray(0),
            accessKeyId = "AKLT_TEST",
            secretAccessKey = "SK_TEST_VALUE",
            timestamp = ts,
        )

        assertEquals("20261226T080000Z", signed.headers["X-Date"])
        assertEquals(SigningCrypto.EMPTY_SHA256_HEX, signed.headers["X-Content-Sha256"])

        // Verify query parameters are sorted ascending in canonical request
        val lines = signed.canonicalRequest.lines()
        assertEquals("GET", lines[0])
        assertEquals("/", lines[1])
        assertEquals("Action=QueryBalanceAcct&Version=2022-01-01", lines[2])

        val auth = signed.headers["Authorization"]!!
        assertTrue(
            auth.startsWith(
                "HMAC-SHA256 Credential=AKLT_TEST/20261226/cn-north-1/billing/request, SignedHeaders=host;x-content-sha256;x-date, Signature=",
            ),
        )
        assertEquals(64, auth.substringAfter("Signature=").length)
    }

    @Test
    fun `RFC 3986 encoding preserves unreserved chars and encodes spaces as percent-20`() {
        assertEquals("hello%20world~-._", SigningCrypto.rfc3986Encode("hello world~-._"))
        assertEquals("/v1/a%20b/c", SigningCrypto.rfc3986EncodePath("/v1/a b/c"))
    }
}
