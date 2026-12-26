package io.github.xiaoyuto233.quotadeck.engine.js

import io.github.xiaoyuto233.quotadeck.domain.model.QuotaItem
import io.github.xiaoyuto233.quotadeck.domain.model.QuotaType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderError
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sandboxed JavaScript evaluator abstraction.
 * Implementations must run JS with zero network/filesystem access, memory limits, and timeout guards.
 */
interface JsScriptEvaluator {
    suspend fun evaluateToJson(jsCode: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5_000L
    }
}

class JsEvaluationException(
    message: String,
    val isTimeout: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)

data class ScriptExecutionReport(
    val resolvedUrl: String? = null,
    val httpMethod: String? = null,
    val httpStatus: Int? = null,
    val rawResponseSnippet: String? = null,
    val result: ProviderFetchResult,
)

/**
 * CC Switch-compatible declarative JavaScript quota engine.
 *
 * Contract:
 * ```js
 * ({
 *   request: { url, method, headers, body },
 *   extractor: function(response) {
 *     return { isValid, invalidMessage, planName, remaining, used, total, unit, extra, resetAt };
 *     // or an array of such objects
 *   }
 * })
 * ```
 */
@Singleton
class CcSwitchScriptEngine @Inject constructor(
    private val jsEvaluator: JsScriptEvaluator,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
) {

    suspend fun execute(
        scriptContent: String,
        context: ScriptPlaceholderContext,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): ScriptExecutionReport {
        val trimmedScript = scriptContent.trim()
        if (trimmedScript.isEmpty()) {
            return ScriptExecutionReport(
                result = failure(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Script content is empty",
                    now = nowEpochMs,
                ),
            )
        }

        val scriptExpr = normalizeScriptExpression(trimmedScript)

        // Step 1: Extract declarative request spec from JS inside sandbox
        val requestSpecJson = try {
            jsEvaluator.evaluateToJson(buildRequestExtractionCode(scriptExpr))
        } catch (ex: JsEvaluationException) {
            return ScriptExecutionReport(
                result = failure(
                    code = ProviderErrorCode.PARSE_ERROR,
                    message = if (ex.isTimeout) "JS request evaluation timed out" else "JS error: ${ex.message}",
                    now = nowEpochMs,
                ),
            )
        }

        val requestSpec = parseRequestSpec(requestSpecJson)
            ?: return ScriptExecutionReport(
                result = failure(
                    code = ProviderErrorCode.PARSE_ERROR,
                    message = "Script must export { request: { url, ... }, extractor: function(response) { ... } }",
                    now = nowEpochMs,
                ),
            )

        // Step 2: Substitute CC Switch placeholders and validate URL
        val resolvedUrl = PlaceholderSubstitutor.substitute(requestSpec.url, context).trim()
        if (!resolvedUrl.startsWith("https://") && !resolvedUrl.startsWith("http://")) {
            return ScriptExecutionReport(
                resolvedUrl = resolvedUrl,
                httpMethod = requestSpec.method,
                result = failure(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Resolved request URL must start with https:// or http:// (got: $resolvedUrl)",
                    now = nowEpochMs,
                ),
            )
        }
        val resolvedHeaders = PlaceholderSubstitutor.substituteHeaders(requestSpec.headers, context)
        val resolvedBody = requestSpec.body?.let { PlaceholderSubstitutor.substitute(it, context) }

        // Step 3: Execute HTTP request on host OkHttpClient
        val httpOutcome = executeHttp(
            url = resolvedUrl,
            method = requestSpec.method,
            headers = resolvedHeaders,
            body = resolvedBody,
        )
        if (httpOutcome.ioError != null) {
            return ScriptExecutionReport(
                resolvedUrl = resolvedUrl,
                httpMethod = requestSpec.method,
                result = failure(
                    code = ProviderErrorCode.NETWORK_ERROR,
                    message = httpOutcome.ioError,
                    now = nowEpochMs,
                ),
            )
        }

        val statusCode = httpOutcome.statusCode
        val responseBody = httpOutcome.body
        val snippet = responseBody.take(400)

        // Step 4: Run extractor(response) inside fresh sandboxed QuickJS context
        val extractorJson = try {
            jsEvaluator.evaluateToJson(buildExtractorExecutionCode(scriptExpr, responseBody))
        } catch (ex: JsEvaluationException) {
            if (statusCode !in 200..299) {
                return ScriptExecutionReport(
                    resolvedUrl = resolvedUrl,
                    httpMethod = requestSpec.method,
                    httpStatus = statusCode,
                    rawResponseSnippet = snippet,
                    result = mapHttpFailure(statusCode, snippet, nowEpochMs),
                )
            }
            return ScriptExecutionReport(
                resolvedUrl = resolvedUrl,
                httpMethod = requestSpec.method,
                httpStatus = statusCode,
                rawResponseSnippet = snippet,
                result = failure(
                    code = ProviderErrorCode.PARSE_ERROR,
                    message = if (ex.isTimeout) "JS extractor timed out" else "Extractor error: ${ex.message}",
                    httpStatus = statusCode,
                    now = nowEpochMs,
                ),
            )
        }

        val mapped = mapExtractorOutput(
            rawJson = extractorJson,
            httpStatus = statusCode,
            responseSnippet = snippet,
            nowEpochMs = nowEpochMs,
        )

        return ScriptExecutionReport(
            resolvedUrl = resolvedUrl,
            httpMethod = requestSpec.method,
            httpStatus = statusCode,
            rawResponseSnippet = snippet,
            result = mapped,
        )
    }

    private data class ParsedRequestSpec(
        val url: String,
        val method: String,
        val headers: Map<String, String>,
        val body: String?,
    )

    private fun parseRequestSpec(rawJson: String): ParsedRequestSpec? {
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val url = (obj["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (url.isEmpty()) return null
        val method = (obj["method"] as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase(Locale.US)
            ?.takeIf { it.isNotEmpty() } ?: "GET"
        val headersObj = obj["headers"] as? JsonObject
        val headers = buildMap {
            headersObj?.forEach { (k, v) ->
                val valueStr = (v as? JsonPrimitive)?.contentOrNull
                if (k.isNotBlank() && valueStr != null) {
                    put(k, valueStr)
                }
            }
        }
        val bodyEl = obj["body"]
        val bodyStr = when (bodyEl) {
            null, JsonNull -> null
            is JsonPrimitive -> bodyEl.contentOrNull
            else -> bodyEl.toString()
        }
        return ParsedRequestSpec(url = url, method = method, headers = headers, body = bodyStr)
    }

    private data class HttpOutcome(
        val statusCode: Int = 0,
        val body: String = "",
        val ioError: String? = null,
    )

    private suspend fun executeHttp(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ): HttpOutcome = withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder().url(url)
            var contentTypeHeader: String? = null
            headers.forEach { (k, v) ->
                if (k.equals("Content-Type", ignoreCase = true)) {
                    contentTypeHeader = v
                }
                builder.header(k, v)
            }
            val normalizedMethod = method.uppercase(Locale.US)
            val requestBody = when (normalizedMethod) {
                "GET", "HEAD" -> null
                else -> {
                    val mediaType = (contentTypeHeader ?: "application/json; charset=utf-8").toMediaTypeOrNull()
                    (body ?: "").toRequestBody(mediaType)
                }
            }
            builder.method(normalizedMethod, requestBody)
            okHttpClient.newCall(builder.build()).execute().use { resp ->
                HttpOutcome(
                    statusCode = resp.code,
                    body = resp.body?.string().orEmpty(),
                )
            }
        } catch (ex: IOException) {
            HttpOutcome(ioError = ex.message ?: "Network I/O error")
        } catch (ex: Exception) {
            HttpOutcome(ioError = ex.message ?: "Request failed")
        }
    }

    private fun mapExtractorOutput(
        rawJson: String,
        httpStatus: Int,
        responseSnippet: String,
        nowEpochMs: Long,
    ): ProviderFetchResult {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
            ?: return if (httpStatus !in 200..299) {
                mapHttpFailure(httpStatus, responseSnippet, nowEpochMs)
            } else {
                failure(ProviderErrorCode.PARSE_ERROR, "Extractor returned non-JSON output", httpStatus, nowEpochMs)
            }

        val objects: List<JsonObject> = when (root) {
            is JsonObject -> listOf(root)
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }

        if (objects.isEmpty()) {
            return if (httpStatus !in 200..299) {
                mapHttpFailure(httpStatus, responseSnippet, nowEpochMs)
            } else {
                failure(ProviderErrorCode.PARSE_ERROR, "Extractor returned empty result", httpStatus, nowEpochMs)
            }
        }

        // Check if script explicitly marked the result invalid
        val firstInvalid = objects.firstOrNull { obj ->
            (obj["isValid"] as? JsonPrimitive)?.booleanOrNull == false
        }
        if (firstInvalid != null) {
            val invalidMsg = (firstInvalid["invalidMessage"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: if (httpStatus !in 200..299) "HTTP $httpStatus" else "Script reported invalid quota state"
            val code = when (httpStatus) {
                401, 403 -> ProviderErrorCode.INVALID_CREDENTIALS
                429 -> ProviderErrorCode.RATE_LIMITED
                else -> ProviderErrorCode.HTTP_ERROR
            }
            return failure(code, invalidMsg, httpStatus, nowEpochMs)
        }

        if (httpStatus !in 200..299) {
            return mapHttpFailure(httpStatus, responseSnippet, nowEpochMs)
        }

        val items = objects.mapIndexed { index, obj ->
            mapSingleItem(obj, index, nowEpochMs)
        }
        return ProviderFetchResult.Success(items = items, fetchedAtEpochMs = nowEpochMs)
    }

    private fun mapSingleItem(obj: JsonObject, index: Int, nowEpochMs: Long): QuotaItem {
        val planName = (obj["planName"] as? JsonPrimitive)?.contentOrNull
            ?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Quota #${index + 1}"
        val remaining = parseDouble(obj["remaining"])
        val used = parseDouble(obj["used"])
        val total = parseDouble(obj["total"])
        val unit = (obj["unit"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val extra = (obj["extra"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val resetAt = parseResetAtEpochMs(obj["resetAt"])
        val explicitType = (obj["type"] as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase(Locale.US)

        val quotaType = when (explicitType) {
            "WINDOW" -> QuotaType.WINDOW
            "BALANCE" -> QuotaType.BALANCE
            else -> {
                val isPercentUnit = unit == "%" || unit.equals("percent", ignoreCase = true)
                val looksLikeWindow = resetAt != null ||
                    isPercentUnit ||
                    (used != null && (total != null || remaining == null))
                if (looksLikeWindow) QuotaType.WINDOW else QuotaType.BALANCE
            }
        }

        val effectiveUnit = when {
            unit.isNotEmpty() -> unit
            quotaType == QuotaType.WINDOW -> "%"
            else -> "USD"
        }

        val slug = planName.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { "item" }

        return QuotaItem(
            id = "script_${index}_$slug",
            planName = planName,
            type = quotaType,
            remaining = remaining,
            used = used,
            total = total,
            unit = effectiveUnit,
            extra = extra,
            resetAtEpochMs = resetAt,
            updatedAtEpochMs = nowEpochMs,
        )
    }

    private fun parseDouble(element: JsonElement?): Double? {
        val prim = element as? JsonPrimitive ?: return null
        prim.doubleOrNull?.let { if (it.isFinite()) return it }
        return prim.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun parseResetAtEpochMs(element: JsonElement?): Long? {
        val prim = element as? JsonPrimitive ?: return null
        val num = prim.longOrNull ?: prim.doubleOrNull?.toLong()
        if (num != null && num > 0L) {
            return if (num < 1_000_000_000_000L) num * 1000L else num
        }
        val str = prim.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        str.toLongOrNull()?.let { parsed ->
            if (parsed > 0L) return if (parsed < 1_000_000_000_000L) parsed * 1000L else parsed
        }
        return runCatching { Instant.parse(str).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(str).toInstant().toEpochMilli() }
            .getOrNull()
    }

    private fun mapHttpFailure(
        statusCode: Int,
        snippet: String,
        nowEpochMs: Long,
    ): ProviderFetchResult.Failure {
        val code = when (statusCode) {
            401, 403 -> ProviderErrorCode.INVALID_CREDENTIALS
            429 -> ProviderErrorCode.RATE_LIMITED
            else -> ProviderErrorCode.HTTP_ERROR
        }
        val detail = snippet.take(160).replace("\n", " ").trim()
        val msg = if (detail.isNotEmpty()) "HTTP $statusCode: $detail" else "HTTP $statusCode"
        return failure(code, msg, statusCode, nowEpochMs)
    }

    private fun failure(
        code: ProviderErrorCode,
        message: String,
        httpStatus: Int? = null,
        now: Long,
    ): ProviderFetchResult.Failure = ProviderFetchResult.Failure(
        error = ProviderError(code = code, message = message, httpStatus = httpStatus),
        fetchedAtEpochMs = now,
    )

    companion object {
        /**
         * Wraps CC Switch script syntax cleanly, handling:
         * - `({ request: ..., extractor: ... })` (with or without trailing semicolons)
         * - `return ({ request: ..., extractor: ... });`
         */
        internal fun normalizeScriptExpression(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.startsWith("return ") || trimmed.startsWith("return\n") || trimmed.startsWith("return(")) {
                return "(function() {\n$trimmed\n})()"
            }
            val withoutTrailingSemicolon = trimmed.trimEnd().trimEnd(';').trimEnd()
            return "(function() {\nreturn (\n$withoutTrailingSemicolon\n);\n})()"
        }

        internal fun buildRequestExtractionCode(scriptExpr: String): String = """
            (function() {
              var __spec = $scriptExpr;
              if (!__spec || typeof __spec !== 'object') {
                throw new Error('Script must evaluate to an object with request and extractor');
              }
              if (!__spec.request || typeof __spec.request !== 'object') {
                throw new Error('Script is missing request object');
              }
              if (typeof __spec.request.url !== 'string' || !__spec.request.url.trim()) {
                throw new Error('Script request.url must be a non-empty string');
              }
              if (typeof __spec.extractor !== 'function') {
                throw new Error('Script is missing extractor(response) function');
              }
              return JSON.stringify(__spec.request);
            })()
        """.trimIndent()

        internal fun buildExtractorExecutionCode(scriptExpr: String, responseBody: String): String {
            val escapedBody = Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(responseBody))
                .replace("\u2028", "\\u2028")
                .replace("\u2029", "\\u2029")
            return """
                (function() {
                  var __spec = $scriptExpr;
                  if (!__spec || typeof __spec.extractor !== 'function') {
                    throw new Error('Script is missing extractor(response) function');
                  }
                  var __rawBody = $escapedBody;
                  var __resp;
                  try {
                    __resp = JSON.parse(__rawBody);
                  } catch (e) {
                    __resp = __rawBody;
                  }
                  var __out = __spec.extractor(__resp);
                  if (__out === undefined || __out === null) {
                    throw new Error('extractor(response) returned null or undefined');
                  }
                  return JSON.stringify(__out);
                })()
            """.trimIndent()
        }
    }
}
