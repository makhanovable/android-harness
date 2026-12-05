package com.makhanovable.harness.presentation.onboarding

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.makhanovable.harness.domain.model.LlmProvider

@Composable
fun OnboardingScreen(
    onDone: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Permissions change outside the app (system settings), so re-read them on every return.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshPermissions()
        onPauseOrDispose { }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.refreshPermissions() }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Настройка агента", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Три шага — и телефоном можно управлять голосом.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            StepCard(
                title = "1. Подключите ИИ",
                done = state.keyCheck == KeyCheck.Ok,
                description = when (state.provider) {
                    LlmProvider.CLAUDE -> "Нужен API-ключ Claude: platform.claude.com → API keys. " +
                        "Ключ хранится на устройстве в зашифрованном виде."
                    LlmProvider.OPENAI_COMPATIBLE -> "API-ключ OpenAI или любого сервиса с OpenAI-совместимым API. " +
                        "Ключ хранится на устройстве в зашифрованном виде."
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.provider == LlmProvider.CLAUDE,
                        onClick = { viewModel.onProviderChange(LlmProvider.CLAUDE) },
                        label = { Text("Claude") },
                    )
                    FilterChip(
                        selected = state.provider == LlmProvider.OPENAI_COMPATIBLE,
                        onClick = { viewModel.onProviderChange(LlmProvider.OPENAI_COMPATIBLE) },
                        label = { Text("OpenAI-совместимый") },
                    )
                }
                OutlinedTextField(
                    value = state.apiKey,
                    onValueChange = viewModel::onApiKeyChange,
                    label = { Text("API-ключ") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.provider == LlmProvider.OPENAI_COMPATIBLE) {
                    OutlinedTextField(
                        value = state.baseUrl,
                        onValueChange = viewModel::onBaseUrlChange,
                        label = { Text("Адрес API") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = state.model,
                    onValueChange = viewModel::onModelChange,
                    label = { Text("Модель") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = viewModel::verifyAndSave,
                        enabled = state.keyCheck != KeyCheck.Checking,
                    ) { Text("Проверить и сохранить") }
                    if (state.keyCheck == KeyCheck.Checking) {
                        CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                    }
                }
                (state.keyCheck as? KeyCheck.Error)?.let {
                    Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }

            StepCard(
                title = "2. Микрофон и уведомления",
                done = state.permissions.microphone,
                description = "Микрофон нужен, чтобы слышать команды. Уведомление показывает, что агент слушает.",
            ) {
                if (!state.permissions.microphone || !state.permissions.notifications) {
                    OutlinedButton(onClick = {
                        val permissions = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        permissionLauncher.launch(permissions.toTypedArray())
                    }) { Text("Разрешить") }
                }
            }

            StepCard(
                title = "3. Специальные возможности",
                done = state.permissions.accessibility,
                description = "Позволяет агенту видеть экран и нажимать кнопки. В настройках найдите " +
                    "«Harness — голосовой агент» и включите. Если переключатель недоступен: " +
                    "«О приложении» → ⋮ → «Разрешить ограниченные настройки».",
            ) {
                if (!state.permissions.accessibility) {
                    OutlinedButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }) { Text("Открыть настройки") }
                }
            }

            OutlinedTextField(
                value = state.wakeWord,
                onValueChange = viewModel::onWakeWordChange,
                label = { Text("Слово активации") },
                supportingText = { Text("Например: «${state.wakeWord.ifBlank { "агент" }}, открой калькулятор»") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = { viewModel.finish(onDone) },
                enabled = state.canFinish,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Готово") }
        }
    }
}

@Composable
private fun StepCard(
    title: String,
    done: Boolean,
    description: String,
    content: @Composable () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    if (done) "Готово" else "Не настроено",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}
