package io.github.xiaoyuto233.quotadeck.data.repository

import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Pure script-only import/export bundle serializer.
 *
 * Security boundary: strictly contains ONLY script metadata and JS source code.
 * Never exports accounts, API keys, OAuth tokens, cookies, or any CredentialVault data.
 */
object ScriptTransferSerializer {

    const val SCHEMA_VERSION = 1

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    @Serializable
    data class ScriptBundle(
        val format: String = "quotadeck-scripts",
        val schemaVersion: Int = SCHEMA_VERSION,
        val exportedAtEpochMs: Long,
        val scripts: List<ExportedScript>,
    )

    @Serializable
    data class ExportedScript(
        val name: String,
        val description: String = "",
        val defaultBaseUrl: String? = null,
        val scriptContent: String,
    )

    fun exportScripts(
        scripts: List<CustomScript>,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String {
        val bundle = ScriptBundle(
            exportedAtEpochMs = nowEpochMs,
            scripts = scripts.map { script ->
                ExportedScript(
                    name = script.name.trim(),
                    description = script.description.trim(),
                    defaultBaseUrl = script.defaultBaseUrl?.trim()?.takeIf { it.isNotEmpty() },
                    scriptContent = script.scriptContent,
                )
            },
        )
        return json.encodeToString(bundle)
    }

    /**
     * Parses a JSON script bundle or a single exported script object.
     * Always assigns fresh local UUIDs so imported scripts never silently overwrite unrelated records.
     */
    fun importScripts(
        rawJson: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Result<List<CustomScript>> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "Empty script file" }

        val exportedList: List<ExportedScript> = runCatching {
            json.decodeFromString<ScriptBundle>(trimmed).scripts
        }.recoverCatching {
            listOf(json.decodeFromString<ExportedScript>(trimmed))
        }.getOrElse { ex ->
            throw IllegalArgumentException("Invalid script JSON format: ${ex.message}", ex)
        }

        val valid = exportedList.filter { it.name.isNotBlank() && it.scriptContent.isNotBlank() }
        require(valid.isNotEmpty()) { "No valid scripts found in JSON file" }

        valid.map { item ->
            CustomScript(
                id = UUID.randomUUID().toString(),
                name = item.name.trim(),
                description = item.description.trim(),
                scriptContent = item.scriptContent,
                defaultBaseUrl = item.defaultBaseUrl?.trim()?.takeIf { it.isNotEmpty() },
                updatedAtEpochMs = nowEpochMs,
            )
        }
    }
}
