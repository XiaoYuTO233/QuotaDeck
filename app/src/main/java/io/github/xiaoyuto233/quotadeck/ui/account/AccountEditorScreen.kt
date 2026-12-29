package io.github.xiaoyuto233.quotadeck.ui.account

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xiaoyuto233.quotadeck.R
import io.github.xiaoyuto233.quotadeck.domain.model.PlatformType
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.CodexProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.OpenCodeZenProvider
import io.github.xiaoyuto233.quotadeck.engine.nativeprovider.SiliconFlowProvider
import io.github.xiaoyuto233.quotadeck.ui.components.PlatformAccentDot
import io.github.xiaoyuto233.quotadeck.ui.components.QuotaItemRow
import io.github.xiaoyuto233.quotadeck.ui.components.displayNameRes
import io.github.xiaoyuto233.quotadeck.ui.webview.WebViewSessionActivity

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AccountEditorScreen(
    onBack: () -> Unit,
    onOpenScripts: () -> Unit = {},
    viewModel: AccountEditorViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showSecret by remember { mutableStateOf(false) }

    val webViewLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val cookies = data?.getStringExtra(WebViewSessionActivity.RESULT_COOKIES_JSON)
            val cookieCount = data?.getIntExtra(WebViewSessionActivity.RESULT_COOKIE_COUNT, 0) ?: 0
            val verified = data?.getBooleanExtra(WebViewSessionActivity.RESULT_VERIFIED, false) ?: false
            val authJson = data?.getStringExtra(WebViewSessionActivity.RESULT_AUTH_JSON)
            val orgId = data?.getStringExtra(WebViewSessionActivity.RESULT_ORG_ID)
            val suggestedAlias = data?.getStringExtra(WebViewSessionActivity.RESULT_SUGGESTED_ALIAS)
            val note = data?.getStringExtra(WebViewSessionActivity.RESULT_SUMMARY_NOTE)
            viewModel.onWebViewSessionCaptured(
                cookiesJson = cookies,
                cookieCount = cookieCount,
                verified = verified,
                extractedAuthJson = authJson,
                detectedOrgId = orgId,
                suggestedAlias = suggestedAlias,
                summaryNote = note,
            )
            val toastText = when {
                cookieCount <= 0 && authJson.isNullOrBlank() ->
                    context.getString(R.string.editor_webview_capture_empty)
                verified ->
                    context.getString(R.string.editor_webview_capture_verified, cookieCount)
                else ->
                    context.getString(R.string.editor_webview_capture_success, cookieCount)
            }
            Toast.makeText(context, toastText, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(uiState.savedSuccessfully) {
        if (uiState.savedSuccessfully) {
            onBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(
                            if (uiState.isEditing) R.string.editor_title_edit else R.string.editor_title_add,
                        ),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.editor_section_platform),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlatformType.entries.forEach { platform ->
                    val label = if (platform.isAvailable) {
                        stringResource(platform.displayNameRes())
                    } else {
                        "${stringResource(platform.displayNameRes())} (${platform.phaseLabel})"
                    }
                    FilterChip(
                        selected = uiState.selectedPlatform == platform,
                        enabled = platform.isAvailable && !uiState.isEditing,
                        onClick = { viewModel.selectPlatform(platform) },
                        leadingIcon = { PlatformAccentDot(platformType = platform) },
                        label = { Text(label) },
                    )
                }
            }

            OutlinedTextField(
                value = uiState.alias,
                onValueChange = viewModel::updateAlias,
                label = { Text(stringResource(R.string.editor_field_alias)) },
                placeholder = { Text(stringResource(R.string.editor_field_alias_hint)) },
                singleLine = true,
                isError = uiState.validationError == EditorValidationError.ALIAS_REQUIRED,
                supportingText = if (uiState.validationError == EditorValidationError.ALIAS_REQUIRED) {
                    { Text(stringResource(R.string.editor_validation_alias_required)) }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
            )

            // Platform-specific credential inputs
            when (uiState.selectedPlatform) {
                PlatformType.DEEPSEEK, PlatformType.OPENCODE_GO -> {
                    SecretTextField(
                        value = uiState.apiKey,
                        onValueChange = viewModel::updateApiKey,
                        label = stringResource(R.string.editor_field_api_key),
                        placeholder = stringResource(R.string.editor_field_api_key_hint),
                        showSecret = showSecret,
                        onToggleSecret = { showSecret = !showSecret },
                        isError = uiState.validationError == EditorValidationError.KEY_REQUIRED,
                        supportingText = when {
                            uiState.validationError == EditorValidationError.KEY_REQUIRED ->
                                stringResource(R.string.editor_validation_key_required)
                            uiState.hasExistingSecret ->
                                stringResource(R.string.editor_key_saved_hint)
                            else -> stringResource(R.string.editor_field_api_key_hint)
                        },
                    )
                }

                PlatformType.ALIYUN_BAILIAN, PlatformType.VOLCENGINE_ARK -> {
                    val isAliyun = uiState.selectedPlatform == PlatformType.ALIYUN_BAILIAN
                    Text(
                        text = stringResource(R.string.editor_cloud_mobile_tip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    WebViewSessionCard(
                        buttonLabel = stringResource(
                            if (isAliyun) R.string.editor_webview_login_aliyun else R.string.editor_webview_login_volcengine,
                        ),
                        captured = uiState.hasCapturedCookies,
                        captureSuccess = uiState.webviewCaptureSuccess,
                        captureCookieCount = uiState.webviewCaptureCookieCount,
                        captureVerified = uiState.webviewCaptureVerified,
                        captureNote = uiState.webviewCaptureNote,
                        isError = false,
                        onLaunchWebView = {
                            val loginUrl = if (isAliyun) {
                                io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AliyunBailianProvider.CONSOLE_BILLING_URL
                            } else {
                                io.github.xiaoyuto233.quotadeck.engine.nativeprovider.VolcengineArkProvider.CONSOLE_FINANCE_URL
                            }
                            val origins = if (isAliyun) {
                                io.github.xiaoyuto233.quotadeck.engine.nativeprovider.AliyunBailianProvider.CAPTURE_ORIGINS
                            } else {
                                io.github.xiaoyuto233.quotadeck.engine.nativeprovider.VolcengineArkProvider.CAPTURE_ORIGINS
                            }
                            webViewLauncher.launch(
                                WebViewSessionActivity.createLoginIntent(
                                    context = context,
                                    url = loginUrl,
                                    title = context.getString(uiState.selectedPlatform.displayNameRes()),
                                    origins = origins,
                                    platform = uiState.selectedPlatform,
                                    initialCookiesJson = uiState.cookiesJson.takeIf { it.isNotBlank() },
                                ),
                            )
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    OutlinedButton(
                        onClick = {
                            val clipText = clipboard.getText()?.text
                            val ok = viewModel.applySmartPastedAkSk(clipText)
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (ok) R.string.editor_smart_paste_success else R.string.editor_smart_paste_failed,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.editor_action_smart_paste_aksk))
                    }
                    OutlinedTextField(
                        value = uiState.accessKeyId,
                        onValueChange = viewModel::updateAccessKeyId,
                        label = { Text(stringResource(R.string.editor_field_ak)) },
                        singleLine = true,
                        isError = uiState.validationError == EditorValidationError.AK_SK_REQUIRED,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SecretTextField(
                        value = uiState.accessKeySecret,
                        onValueChange = viewModel::updateAccessKeySecret,
                        label = stringResource(R.string.editor_field_sk),
                        placeholder = "",
                        showSecret = showSecret,
                        onToggleSecret = { showSecret = !showSecret },
                        isError = uiState.validationError == EditorValidationError.AK_SK_REQUIRED,
                        supportingText = if (uiState.validationError == EditorValidationError.AK_SK_REQUIRED) {
                            stringResource(R.string.editor_validation_ak_sk_required)
                        } else {
                            stringResource(R.string.editor_cloud_readonly_tip)
                        },
                    )
                }

                PlatformType.ANTIGRAVITY -> {
                    AntigravityOAuthCard(
                        uiState = uiState,
                        showSecret = showSecret,
                        onToggleSecret = { showSecret = !showSecret },
                        onClientIdChange = viewModel::updateOAuthClientId,
                        onClientSecretChange = viewModel::updateOAuthClientSecret,
                        onStartCustomTabsOAuth = {
                            viewModel.startAntigravityOAuth { url -> launchRegularAntigravityTab(context, url) }
                        },
                        onStartEphemeralOAuth = {
                            viewModel.startAntigravityOAuth { url -> launchEphemeralAntigravityTab(context, url) }
                        },
                        onCopyIncognitoUrl = {
                            viewModel.startAntigravityOAuth()
                            viewModel.uiState.value.oauthAuthUrl?.let { url ->
                                clipboard.setText(AnnotatedString(url))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.editor_antigravity_oauth_copied),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onImportJsonFromClipboard = {
                            val clipText = clipboard.getText()?.text
                            val ok = viewModel.applyAntigravityJsonImport(clipText)
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (ok) R.string.editor_antigravity_paste_json_ok else R.string.editor_antigravity_paste_json_fail,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onManualCallbackChange = viewModel::updateOAuthManualCallbackInput,
                        onSubmitManualCallback = viewModel::submitManualAntigravityCallbackUrl,
                        onCancelOAuth = viewModel::cancelAntigravityOAuth,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = stringResource(R.string.editor_antigravity_manual_section),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    SecretTextField(
                        value = uiState.refreshToken,
                        onValueChange = viewModel::updateRefreshToken,
                        label = stringResource(R.string.editor_field_refresh_token),
                        placeholder = "1//0...",
                        showSecret = showSecret,
                        onToggleSecret = { showSecret = !showSecret },
                        isError = uiState.validationError == EditorValidationError.OAUTH_REQUIRED,
                        supportingText = null,
                        enabled = !uiState.isOAuthInProgress,
                    )
                    OutlinedTextField(
                        value = uiState.projectId,
                        enabled = !uiState.isOAuthInProgress,
                        onValueChange = viewModel::updateProjectId,
                        label = { Text(stringResource(R.string.editor_field_project_id)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = uiState.authJson,
                        enabled = !uiState.isOAuthInProgress,
                        onValueChange = viewModel::updateAuthJson,
                        label = { Text(stringResource(R.string.editor_field_auth_json_antigravity)) },
                        minLines = 3,
                        maxLines = 5,
                        isError = uiState.validationError == EditorValidationError.OAUTH_REQUIRED,
                        supportingText = if (uiState.validationError == EditorValidationError.OAUTH_REQUIRED) {
                            { Text(stringResource(R.string.editor_validation_oauth_required)) }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                PlatformType.OPENCODE_ZEN -> {
                    WebViewSessionCard(
                        buttonLabel = stringResource(R.string.editor_webview_login_opencode),
                        captured = uiState.hasCapturedCookies,
                        captureSuccess = uiState.webviewCaptureSuccess,
                        captureCookieCount = uiState.webviewCaptureCookieCount,
                        captureVerified = uiState.webviewCaptureVerified,
                        captureNote = uiState.webviewCaptureNote,
                        isError = uiState.validationError == EditorValidationError.WEBVIEW_REQUIRED,
                        onLaunchWebView = {
                            webViewLauncher.launch(
                                WebViewSessionActivity.createLoginIntent(
                                    context = context,
                                    url = OpenCodeZenProvider.CONSOLE_LOGIN_URL,
                                    title = context.getString(R.string.platform_opencode_zen),
                                    origins = arrayListOf(OpenCodeZenProvider.DEFAULT_BASE_URL),
                                    platform = PlatformType.OPENCODE_ZEN,
                                    initialCookiesJson = uiState.cookiesJson.takeIf { it.isNotBlank() },
                                ),
                            )
                        },
                    )
                    OutlinedTextField(
                        value = uiState.orgId,
                        onValueChange = viewModel::updateOrgId,
                        label = { Text(stringResource(R.string.editor_field_org_id)) },
                        supportingText = { Text(stringResource(R.string.editor_field_org_id_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SecretTextField(
                        value = uiState.apiKey,
                        onValueChange = viewModel::updateApiKey,
                        label = stringResource(R.string.editor_field_zen_api_key),
                        placeholder = "",
                        showSecret = showSecret,
                        onToggleSecret = { showSecret = !showSecret },
                        isError = false,
                        supportingText = null,
                    )
                }

                PlatformType.CODEX -> {
                    WebViewSessionCard(
                        buttonLabel = stringResource(R.string.editor_webview_login_codex),
                        captured = uiState.hasCapturedCookies,
                        captureSuccess = uiState.webviewCaptureSuccess,
                        captureCookieCount = uiState.webviewCaptureCookieCount,
                        captureVerified = uiState.webviewCaptureVerified,
                        captureNote = uiState.webviewCaptureNote,
                        isError = uiState.validationError == EditorValidationError.WEBVIEW_REQUIRED,
                        onLaunchWebView = {
                            webViewLauncher.launch(
                                WebViewSessionActivity.createLoginIntent(
                                    context = context,
                                    url = CodexProvider.DEFAULT_ORIGIN,
                                    title = context.getString(R.string.platform_codex),
                                    origins = arrayListOf(CodexProvider.DEFAULT_ORIGIN),
                                    platform = PlatformType.CODEX,
                                    initialCookiesJson = uiState.cookiesJson.takeIf { it.isNotBlank() },
                                ),
                            )
                        },
                    )
                    OutlinedTextField(
                        value = uiState.authJson,
                        onValueChange = viewModel::updateAuthJson,
                        label = { Text(stringResource(R.string.editor_field_auth_json_codex)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                PlatformType.SILICONFLOW -> {
                    Text(
                        text = stringResource(R.string.editor_siliconflow_tip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    WebViewSessionCard(
                        buttonLabel = stringResource(R.string.editor_webview_login_siliconflow),
                        captured = uiState.hasCapturedCookies,
                        captureSuccess = uiState.webviewCaptureSuccess,
                        captureCookieCount = uiState.webviewCaptureCookieCount,
                        captureVerified = uiState.webviewCaptureVerified,
                        captureNote = uiState.webviewCaptureNote,
                        isError = uiState.validationError == EditorValidationError.WEBVIEW_REQUIRED,
                        onLaunchWebView = {
                            webViewLauncher.launch(
                                WebViewSessionActivity.createLoginIntent(
                                    context = context,
                                    url = SiliconFlowProvider.CONSOLE_LOGIN_URL,
                                    title = context.getString(R.string.platform_siliconflow),
                                    origins = SiliconFlowProvider.CAPTURE_ORIGINS,
                                    platform = PlatformType.SILICONFLOW,
                                    initialCookiesJson = uiState.cookiesJson.takeIf { it.isNotBlank() },
                                ),
                            )
                        },
                    )
                }

                PlatformType.CUSTOM_SCRIPT -> {
                    Text(
                        text = stringResource(R.string.editor_script_section),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (uiState.availableScripts.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.editor_script_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (uiState.validationError == EditorValidationError.SCRIPT_REQUIRED) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                FilledTonalButton(onClick = onOpenScripts) {
                                    Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.editor_script_manage))
                                }
                            }
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            uiState.availableScripts.forEach { script ->
                                FilterChip(
                                    selected = uiState.selectedScriptId == script.id,
                                    onClick = { viewModel.selectCustomScript(script.id) },
                                    label = { Text(script.name) },
                                )
                            }
                        }
                        if (uiState.validationError == EditorValidationError.SCRIPT_REQUIRED) {
                            Text(
                                text = stringResource(R.string.editor_validation_script_required),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        OutlinedButton(onClick = onOpenScripts) {
                            Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.editor_script_manage))
                        }
                    }

                    SecretTextField(
                        value = uiState.apiKey,
                        onValueChange = viewModel::updateApiKey,
                        label = "${stringResource(R.string.editor_field_api_key)} ({{apiKey}})",
                        placeholder = stringResource(R.string.editor_field_api_key_hint),
                        showSecret = showSecret,
                        onToggleSecret = { showSecret = !showSecret },
                        isError = false,
                        supportingText = if (uiState.hasExistingSecret) {
                            stringResource(R.string.editor_key_saved_hint)
                        } else {
                            null
                        },
                    )
                    SecretTextField(
                        value = uiState.scriptAccessToken,
                        onValueChange = viewModel::updateScriptAccessToken,
                        label = stringResource(R.string.editor_script_access_token),
                        placeholder = "",
                        showSecret = showSecret,
                        onToggleSecret = { showSecret = !showSecret },
                        isError = false,
                        supportingText = null,
                    )
                    OutlinedTextField(
                        value = uiState.scriptUserId,
                        onValueChange = viewModel::updateScriptUserId,
                        label = { Text(stringResource(R.string.editor_script_user_id)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (uiState.selectedPlatform.supportsBaseUrlOverride) {
                val defaultUrlHint = if (uiState.selectedPlatform == PlatformType.CUSTOM_SCRIPT) {
                    uiState.selectedScript?.defaultBaseUrl.orEmpty()
                } else {
                    uiState.selectedPlatform.defaultBaseUrl.orEmpty()
                }
                OutlinedTextField(
                    value = uiState.customBaseUrl,
                    enabled = !uiState.isOAuthInProgress,
                    onValueChange = viewModel::updateCustomBaseUrl,
                    label = { Text(stringResource(R.string.editor_field_base_url)) },
                    placeholder = { Text(defaultUrlHint) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    isError = uiState.validationError == EditorValidationError.INVALID_BASE_URL,
                    supportingText = {
                        if (uiState.validationError == EditorValidationError.INVALID_BASE_URL) {
                            Text(stringResource(R.string.editor_validation_url_invalid))
                        } else if (defaultUrlHint.isNotBlank()) {
                            Text(
                                stringResource(
                                    R.string.editor_field_base_url_helper,
                                    defaultUrlHint,
                                ),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = viewModel::testConnection,
                    enabled = !uiState.isTesting && !uiState.isSaving && !uiState.isOAuthInProgress,
                    modifier = Modifier.weight(1f),
                ) {
                    if (uiState.isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.editor_testing))
                    } else {
                        Icon(Icons.Rounded.NetworkCheck, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_test_connection))
                    }
                }

                Button(
                    onClick = viewModel::save,
                    enabled = !uiState.isTesting && !uiState.isSaving && !uiState.isOAuthInProgress,
                    modifier = Modifier.weight(1f),
                ) {
                    if (uiState.isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(stringResource(R.string.action_save))
                    }
                }
            }

            when (val result = uiState.testResult) {
                is ProviderFetchResult.Success -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircleOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.editor_preview_title),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                )
                            }
                            result.items.forEach { item ->
                                QuotaItemRow(item = item)
                            }
                        }
                    }
                }

                is ProviderFetchResult.Failure -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        R.string.editor_preview_error_title,
                                        result.error.code.name,
                                    ),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                            Text(
                                text = result.error.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                null -> Unit
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun AntigravityOAuthCard(
    uiState: AccountEditorUiState,
    showSecret: Boolean,
    onToggleSecret: () -> Unit,
    onClientIdChange: (String) -> Unit,
    onClientSecretChange: (String) -> Unit,
    onStartCustomTabsOAuth: () -> Unit,
    onStartEphemeralOAuth: () -> Unit,
    onCopyIncognitoUrl: () -> Unit,
    onImportJsonFromClipboard: () -> Unit,
    onManualCallbackChange: (String) -> Unit,
    onSubmitManualCallback: () -> Unit,
    onCancelOAuth: () -> Unit,
) {
    val canStart = !uiState.isOAuthInProgress && !uiState.isTesting && !uiState.isSaving
    val waitingForCallback = uiState.oauthAuthUrl != null
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.editor_antigravity_oauth_tip),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedButton(
                onClick = onImportJsonFromClipboard,
                enabled = !uiState.isOAuthInProgress,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.editor_antigravity_paste_json_btn))
            }

            OutlinedTextField(
                value = uiState.oauthClientId,
                enabled = !uiState.isOAuthInProgress,
                onValueChange = onClientIdChange,
                label = { Text(stringResource(R.string.editor_field_oauth_client_id)) },
                placeholder = { Text("xxxx.apps.googleusercontent.com") },
                singleLine = true,
                isError = uiState.validationError == EditorValidationError.OAUTH_CLIENT_ID_REQUIRED ||
                    uiState.validationError == EditorValidationError.OAUTH_CLIENT_ID_INVALID_FORMAT ||
                    uiState.validationError == EditorValidationError.OAUTH_REQUIRED,
                supportingText = when (uiState.validationError) {
                    EditorValidationError.OAUTH_CLIENT_ID_REQUIRED -> {
                        { Text(stringResource(R.string.editor_antigravity_client_id_needed)) }
                    }
                    EditorValidationError.OAUTH_CLIENT_ID_INVALID_FORMAT -> {
                        { Text(stringResource(R.string.editor_antigravity_client_id_format_error)) }
                    }
                    else -> null
                },
                modifier = Modifier.fillMaxWidth(),
            )

            SecretTextField(
                value = uiState.oauthClientSecret,
                onValueChange = onClientSecretChange,
                label = stringResource(R.string.editor_field_oauth_client_secret),
                placeholder = "",
                showSecret = showSecret,
                onToggleSecret = onToggleSecret,
                isError = false,
                supportingText = null,
                enabled = !uiState.isOAuthInProgress,
            )

            FilledTonalButton(
                onClick = onStartCustomTabsOAuth,
                enabled = canStart,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.editor_antigravity_oauth_btn))
            }

            OutlinedButton(
                onClick = onStartEphemeralOAuth,
                enabled = canStart,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.editor_antigravity_oauth_ephemeral))
            }

            val browserError = when (uiState.oauthBrowserError) {
                AntigravityBrowserError.EPHEMERAL_UNAVAILABLE ->
                    R.string.editor_antigravity_oauth_ephemeral_unavailable
                AntigravityBrowserError.EPHEMERAL_LAUNCH_FAILED ->
                    R.string.editor_antigravity_oauth_ephemeral_failed
                AntigravityBrowserError.BROWSER_UNAVAILABLE ->
                    R.string.editor_antigravity_oauth_browser_unavailable
                null -> null
            }
            if (browserError != null) {
                Text(
                    text = stringResource(browserError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            OutlinedButton(
                onClick = onCopyIncognitoUrl,
                enabled = canStart || waitingForCallback,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.editor_antigravity_oauth_copy_url))
            }

            if (uiState.isOAuthInProgress) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (waitingForCallback) R.string.editor_antigravity_oauth_waiting
                                else R.string.editor_antigravity_oauth_exchanging,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = onCancelOAuth) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }

                if (waitingForCallback) {
                    OutlinedTextField(
                        value = uiState.oauthManualCallbackInput,
                        onValueChange = onManualCallbackChange,
                        label = { Text(stringResource(R.string.editor_antigravity_oauth_paste_callback)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (uiState.oauthManualCallbackInput.isNotBlank()) {
                        Button(
                            onClick = onSubmitManualCallback,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.editor_antigravity_oauth_submit_callback))
                        }
                    }
                }
            }

            if (uiState.oauthAuthorized) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.editor_antigravity_oauth_success),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            if (!uiState.oauthErrorMessage.isNullOrBlank()) {
                Text(
                    text = uiState.oauthErrorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun SecretTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    showSecret: Boolean,
    onToggleSecret: () -> Unit,
    isError: Boolean,
    supportingText: String?,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        label = { Text(label) },
        placeholder = if (placeholder.isNotEmpty()) {
            { Text(placeholder) }
        } else {
            null
        },
        singleLine = true,
        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = onToggleSecret) {
                Icon(
                    imageVector = if (showSecret) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = stringResource(R.string.editor_toggle_secret),
                )
            }
        },
        isError = isError,
        supportingText = supportingText?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun WebViewSessionCard(
    buttonLabel: String,
    captured: Boolean,
    captureSuccess: Boolean?,
    captureCookieCount: Int,
    captureVerified: Boolean,
    captureNote: String?,
    isError: Boolean,
    onLaunchWebView: () -> Unit,
) {
    val failedCapture = captureSuccess == false
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = when {
            isError || failedCapture -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
            captureSuccess == true -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton(
                onClick = onLaunchWebView,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Language, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(buttonLabel)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    failedCapture -> {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    captured || captureSuccess == true -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
                val statusText = when {
                    failedCapture -> stringResource(R.string.editor_webview_capture_empty)
                    captureSuccess == true && captureVerified ->
                        stringResource(R.string.editor_webview_capture_verified, captureCookieCount)
                    captureSuccess == true ->
                        stringResource(R.string.editor_webview_capture_success, captureCookieCount)
                    captured -> stringResource(R.string.editor_webview_session_captured)
                    isError -> stringResource(R.string.editor_validation_webview_required)
                    else -> stringResource(R.string.editor_webview_session_missing)
                }
                Text(
                    text = if (!captureNote.isNullOrBlank() && captureSuccess != null) {
                        "$statusText · $captureNote"
                    } else {
                        statusText
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        isError || failedCapture -> MaterialTheme.colorScheme.error
                        captureSuccess == true -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}
