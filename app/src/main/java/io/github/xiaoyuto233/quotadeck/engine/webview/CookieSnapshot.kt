package io.github.xiaoyuto233.quotadeck.engine.webview

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CookieSnapshot(
    val cookiesByOrigin: Map<String, String> = emptyMap(),
    val capturedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun cookieHeaderFor(origin: String): String? {
        val normalized = normalizeOrigin(origin)
        return cookiesByOrigin[normalized]?.takeIf { it.isNotBlank() }
            ?: cookiesByOrigin.entries.firstOrNull { (k, v) ->
                normalizeOrigin(k) == normalized && v.isNotBlank()
            }?.value
    }

    /**
     * Merges cookies across related origins (e.g. parent domain + subdomain), letting earlier
     * entries in [preferredOrigins] override duplicate cookie names.
     */
    fun mergedCookieHeader(preferredOrigins: List<String> = emptyList()): String {
        val merged = linkedMapOf<String, String>()
        // Put less-specific / remaining origins first, then preferred origins in reverse so preferred[0] wins
        val normalizedPreferred = preferredOrigins.map { normalizeOrigin(it) }
        cookiesByOrigin.entries
            .filter { normalizeOrigin(it.key) !in normalizedPreferred }
            .forEach { (_, header) ->
                parseCookiePairs(header).forEach { (k, v) -> merged[k] = v }
            }
        normalizedPreferred.asReversed().forEach { origin ->
            cookieHeaderFor(origin)?.let { header ->
                parseCookiePairs(header).forEach { (k, v) -> merged[k] = v }
            }
        }
        return merged.entries.joinToString("; ") { (k, v) -> "$k=$v" }
    }

    fun hasAnyCookie(): Boolean = cookiesByOrigin.values.any { it.isNotBlank() }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private val SHARED_PARENT_DOMAINS = listOf(
            "aliyun.com",
            "siliconflow.cn",
            "volcengine.com",
        )

        fun normalizeOrigin(url: String): String {
            val trimmed = url.trim().trimEnd('/')
            val schemeEnd = trimmed.indexOf("://")
            if (schemeEnd < 0) return trimmed
            val pathStart = trimmed.indexOf('/', schemeEnd + 3)
            return if (pathStart < 0) trimmed else trimmed.substring(0, pathStart)
        }

        fun decode(raw: String?): CookieSnapshot? {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return null
            return if (text.startsWith("{")) {
                runCatching { json.decodeFromString<CookieSnapshot>(text) }.getOrNull()
            } else {
                // Allow raw Cookie header pasted manually (e.g. "__Host-console_session=...")
                null
            }
        }

        fun encode(snapshot: CookieSnapshot): String = json.encodeToString(snapshot)

        fun parseCookiePairs(cookieHeader: String): List<Pair<String, String>> {
            return cookieHeader.split(";")
                .mapNotNull { part ->
                    val trimmed = part.trim()
                    val idx = trimmed.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    val name = trimmed.substring(0, idx).trim()
                    val value = trimmed.substring(idx + 1).trim()
                    if (name.isEmpty()) null else name to value
                }
        }

        /**
         * Formats host-scoped Set-Cookie strings suitable for Android CookieManager.setCookie(origin, ...).
         * Respects __Host- and __Secure- cookie prefix rules (Secure; Path=/ without Domain).
         */
        fun buildSetCookieHeaders(cookieHeader: String, origin: String): List<String> {
            val isHttps = origin.startsWith("https://", ignoreCase = true)
            return parseCookiePairs(cookieHeader).map { (name, value) ->
                buildString {
                    append(name).append('=').append(value).append("; Path=/")
                    if (isHttps || name.startsWith("__Host-") || name.startsWith("__Secure-")) {
                        append("; Secure")
                    }
                }
            }
        }

        /**
         * Builds `(targetUrl, setCookieHeader)` pairs for restoring into Android CookieManager.
         * For multi-subdomain SSO portals (.aliyun.com, .siliconflow.cn, .volcengine.com), non-__Host-
         * cookies are also set with `Domain=.<parent>` so billing/auth subdomains share the session.
         */
        fun buildRestoreEntries(cookieHeader: String, origin: String): List<Pair<String, String>> {
            val normalized = normalizeOrigin(origin)
            val isHttps = normalized.startsWith("https://", ignoreCase = true)
            val host = normalized.substringAfter("://").substringBefore(":").lowercase()
            val sharedParent = SHARED_PARENT_DOMAINS.firstOrNull { parent ->
                host == parent || host.endsWith(".$parent")
            }

            val entries = mutableListOf<Pair<String, String>>()
            parseCookiePairs(cookieHeader).forEach { (name, value) ->
                val securePart = if (isHttps || name.startsWith("__Host-") || name.startsWith("__Secure-")) {
                    "; Secure"
                } else {
                    ""
                }
                entries += normalized to "$name=$value; Path=/$securePart"
                if (sharedParent != null && !name.startsWith("__Host-")) {
                    entries += "https://$sharedParent" to "$name=$value; Domain=.$sharedParent; Path=/$securePart"
                }
            }
            return entries
        }
    }
}
