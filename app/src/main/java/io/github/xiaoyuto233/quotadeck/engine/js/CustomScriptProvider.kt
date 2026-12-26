package io.github.xiaoyuto233.quotadeck.engine.js

import io.github.xiaoyuto233.quotadeck.data.local.security.CredentialPayload
import io.github.xiaoyuto233.quotadeck.domain.model.Account
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderError
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderErrorCode
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.domain.provider.QuotaProvider
import io.github.xiaoyuto233.quotadeck.domain.repository.ScriptRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * QuotaProvider for [PlatformType.CUSTOM_SCRIPT].
 * Loads the account's linked CC Switch JS script from [ScriptRepository] and executes it via [CcSwitchScriptEngine].
 */
@Singleton
class CustomScriptProvider @Inject constructor(
    private val scriptRepository: ScriptRepository,
    private val scriptEngine: CcSwitchScriptEngine,
) : QuotaProvider {

    override val supportedPlatform: PlatformType = PlatformType.CUSTOM_SCRIPT

    override suspend fun fetch(
        account: Account,
        credentials: CredentialPayload,
    ): ProviderFetchResult {
        val now = System.currentTimeMillis()
        val scriptId = account.customScriptId?.takeIf { it.isNotBlank() }
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "No custom script selected for this account",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )

        val script = scriptRepository.getScript(scriptId)
            ?: return ProviderFetchResult.Failure(
                error = ProviderError(
                    code = ProviderErrorCode.INVALID_CONFIGURATION,
                    message = "Selected script no longer exists; please re-select a script",
                    isTransient = false,
                ),
                fetchedAtEpochMs = now,
            )

        val effectiveBaseUrl = account.customBaseUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: script.defaultBaseUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""

        val placeholderContext = ScriptPlaceholderContext(
            apiKey = credentials.apiKey.orEmpty(),
            baseUrl = effectiveBaseUrl,
            accessToken = credentials.extraFields[KEY_ACCESS_TOKEN].orEmpty(),
            userId = credentials.extraFields[KEY_USER_ID].orEmpty(),
        )

        return scriptEngine.execute(
            scriptContent = script.scriptContent,
            context = placeholderContext,
            nowEpochMs = now,
        ).result
    }

    companion object {
        const val KEY_ACCESS_TOKEN = "script_access_token"
        const val KEY_USER_ID = "script_user_id"
    }
}
