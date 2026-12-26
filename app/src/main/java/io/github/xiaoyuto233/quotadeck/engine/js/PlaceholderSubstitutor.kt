package io.github.xiaoyuto233.quotadeck.engine.js

/**
 * Runtime variable bindings injected into CC Switch-compatible script request templates.
 */
data class ScriptPlaceholderContext(
    val apiKey: String = "",
    val baseUrl: String = "",
    val accessToken: String = "",
    val userId: String = "",
)

/**
 * Substitutes CC Switch standard template placeholders (`{{apiKey}}`, `{{baseUrl}}`,
 * `{{accessToken}}`, `{{userId}}`) in request URL, header values, and request bodies.
 */
object PlaceholderSubstitutor {

    private val PLACEHOLDER_REGEX = Regex("""\{\{\s*(apiKey|baseUrl|accessToken|userId)\s*\}\}""")

    fun substitute(template: String, context: ScriptPlaceholderContext): String {
        if (!template.contains("{{")) return template
        val normalizedBaseUrl = context.baseUrl.trim().trimEnd('/')
        return PLACEHOLDER_REGEX.replace(template) { match ->
            when (match.groupValues[1]) {
                "apiKey" -> context.apiKey
                "baseUrl" -> normalizedBaseUrl
                "accessToken" -> context.accessToken
                "userId" -> context.userId
                else -> match.value
            }
        }
    }

    fun substituteHeaders(
        headers: Map<String, String>,
        context: ScriptPlaceholderContext,
    ): Map<String, String> = headers.mapValues { (_, value) ->
        substitute(value, context)
    }
}
