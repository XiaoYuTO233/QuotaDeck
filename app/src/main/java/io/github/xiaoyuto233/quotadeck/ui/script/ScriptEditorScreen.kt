package io.github.xiaoyuto233.quotadeck.ui.script

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xiaoyuto233.quotadeck.R
import io.github.xiaoyuto233.quotadeck.domain.provider.ProviderFetchResult
import io.github.xiaoyuto233.quotadeck.engine.js.ScriptExecutionReport
import io.github.xiaoyuto233.quotadeck.engine.js.StarterScriptTemplates
import io.github.xiaoyuto233.quotadeck.ui.components.QuotaItemRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScriptEditorScreen(
    onBack: () -> Unit,
    viewModel: ScriptEditorViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showTemplateDialog by remember { mutableStateOf(false) }
    var showTestSecrets by remember { mutableStateOf(false) }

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
                        stringResource(
                            if (uiState.isEditing) R.string.script_editor_title_edit else R.string.script_editor_title_add,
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
                actions = {
                    TextButton(
                        onClick = { showTemplateDialog = true },
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.script_insert_template))
                    }
                    IconButton(
                        onClick = viewModel::save,
                        enabled = !uiState.isSaving,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Save,
                            contentDescription = stringResource(R.string.action_save),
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = uiState.name,
                onValueChange = viewModel::updateName,
                label = { Text(stringResource(R.string.script_field_name)) },
                singleLine = true,
                isError = uiState.validationError == ScriptValidationError.NAME_REQUIRED,
                supportingText = if (uiState.validationError == ScriptValidationError.NAME_REQUIRED) {
                    { Text(stringResource(R.string.script_validation_name_required)) }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = uiState.description,
                onValueChange = viewModel::updateDescription,
                label = { Text(stringResource(R.string.script_field_description)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = uiState.defaultBaseUrl,
                onValueChange = viewModel::updateDefaultBaseUrl,
                label = { Text(stringResource(R.string.script_field_default_base_url)) },
                placeholder = { Text("https://api.example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = uiState.scriptContent,
                onValueChange = viewModel::updateScriptContent,
                label = { Text(stringResource(R.string.script_field_code)) },
                supportingText = {
                    Text(
                        stringResource(
                            if (uiState.validationError == ScriptValidationError.CODE_REQUIRED) {
                                R.string.script_validation_code_required
                            } else {
                                R.string.script_field_code_hint
                            },
                        ),
                    )
                },
                isError = uiState.validationError == ScriptValidationError.CODE_REQUIRED,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                ),
                minLines = 10,
                maxLines = 22,
                modifier = Modifier.fillMaxWidth(),
            )

            // Live QuickJS Test Sandbox
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.script_sandbox_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        IconButton(onClick = { showTestSecrets = !showTestSecrets }) {
                            Icon(
                                imageVector = if (showTestSecrets) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(R.string.editor_toggle_secret),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.script_sandbox_tip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    val secretTransformation = if (showTestSecrets) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    }

                    OutlinedTextField(
                        value = uiState.testApiKey,
                        onValueChange = viewModel::updateTestApiKey,
                        label = { Text(stringResource(R.string.script_sandbox_api_key)) },
                        singleLine = true,
                        visualTransformation = secretTransformation,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = uiState.testBaseUrlOverride,
                        onValueChange = viewModel::updateTestBaseUrlOverride,
                        label = { Text(stringResource(R.string.script_sandbox_base_url)) },
                        placeholder = { Text(uiState.defaultBaseUrl) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = uiState.testAccessToken,
                            onValueChange = viewModel::updateTestAccessToken,
                            label = { Text(stringResource(R.string.script_sandbox_access_token)) },
                            singleLine = true,
                            visualTransformation = secretTransformation,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = uiState.testUserId,
                            onValueChange = viewModel::updateTestUserId,
                            label = { Text(stringResource(R.string.script_sandbox_user_id)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    FilledTonalButton(
                        onClick = viewModel::runSandboxTest,
                        enabled = !uiState.isTesting,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (uiState.isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.script_sandbox_running))
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.script_sandbox_run))
                        }
                    }

                    uiState.testReport?.let { report ->
                        SandboxReportCard(report = report)
                    }
                }
            }

            Button(
                onClick = viewModel::save,
                enabled = !uiState.isSaving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.action_save))
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showTemplateDialog) {
        AlertDialog(
            onDismissRequest = { showTemplateDialog = false },
            title = { Text(stringResource(R.string.script_insert_template)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StarterScriptTemplates.all.forEachIndexed { idx, tpl ->
                        if (idx > 0) HorizontalDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showTemplateDialog = false
                                    viewModel.applyTemplate(tpl)
                                }
                                .padding(vertical = 6.dp),
                        ) {
                            Text(
                                text = tpl.name,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = tpl.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTemplateDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SandboxReportCard(report: ScriptExecutionReport) {
    val isSuccess = report.result is ProviderFetchResult.Success
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isSuccess) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (report.httpStatus != null && !report.resolvedUrl.isNullOrBlank()) {
                Text(
                    text = stringResource(
                        R.string.script_sandbox_http_status,
                        report.httpStatus,
                        "${report.httpMethod ?: "GET"} ${report.resolvedUrl}",
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when (val res = report.result) {
                is ProviderFetchResult.Success -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.editor_preview_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                    res.items.forEachIndexed { idx, item ->
                        if (idx > 0) HorizontalDivider()
                        QuotaItemRow(item = item)
                    }
                }

                is ProviderFetchResult.Failure -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.editor_preview_error_title, res.error.code.name),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = res.error.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }

            if (!report.rawResponseSnippet.isNullOrBlank()) {
                Text(
                    text = "${stringResource(R.string.script_sandbox_raw_snippet)}: ${report.rawResponseSnippet}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                )
            }
        }
    }
}
