package com.makhanovable.harness.presentation.main

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.makhanovable.harness.domain.model.AgentState
import com.makhanovable.harness.domain.model.CommandRecord
import com.makhanovable.harness.domain.model.CommandStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onOpenSettings: () -> Unit,
    viewModel: MainViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }

    LifecycleResumeEffect(Unit) {
        viewModel.refreshPermissions()
        onPauseOrDispose { }
    }

    val running = state.agentState as? AgentState.Running

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Harness") },
                actions = { TextButton(onClick = onOpenSettings) { Text("Настройки") } },
            )
        },
        bottomBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val send = {
                    viewModel.submit(input)
                    input = ""
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Команда текстом") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = send, enabled = input.isNotBlank() && running == null) { Text("Выполнить") }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!state.llmConfigured || !state.permissions.allRequired) {
                item(key = "warning") {
                    WarningCard(
                        text = if (!state.llmConfigured) {
                            "Не указан API-ключ — агент не может выполнять команды."
                        } else if (!state.permissions.accessibility) {
                            "Служба специальных возможностей выключена — агент не может управлять экраном."
                        } else {
                            "Нет доступа к микрофону — голосовые команды не работают."
                        },
                        onFix = onOpenSettings,
                    )
                }
            }

            item(key = "listening") {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Слушать в фоне", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (state.isListening) "Скажите «${state.wakeWord}» и команду" else "Выключено",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.isListening,
                            onCheckedChange = viewModel::setListening,
                            enabled = state.permissions.microphone,
                        )
                    }
                }
            }

            if (running != null) {
                item(key = "running") {
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(running.command, style = MaterialTheme.typography.titleMedium)
                            Text(running.step, style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            TextButton(onClick = viewModel::cancel, modifier = Modifier.align(Alignment.End)) {
                                Text("Остановить")
                            }
                        }
                    }
                }
            }

            item(key = "header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Последние запросы", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (state.commands.isNotEmpty()) {
                        TextButton(onClick = viewModel::clearHistory) { Text("Очистить") }
                    }
                }
            }

            if (state.commands.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp)) {
                        Text(
                            "Пока пусто. Включите прослушивание и скажите:\n«${state.wakeWord}, открой калькулятор»",
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                items(state.commands, key = { it.id }) { CommandItem(it) }
            }
        }
    }
}

@Composable
private fun WarningCard(text: String, onFix: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onFix) { Text("Исправить") }
        }
    }
}

@Composable
private fun CommandItem(command: CommandRecord) {
    val (statusText, statusColor) = when (command.status) {
        CommandStatus.RUNNING -> "Выполняется" to MaterialTheme.colorScheme.primary
        CommandStatus.SUCCESS -> "Выполнено" to MaterialTheme.colorScheme.primary
        CommandStatus.FAILED -> "Ошибка" to MaterialTheme.colorScheme.error
        CommandStatus.CANCELLED -> "Отменено" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(command.text, style = MaterialTheme.typography.bodyLarge)
            command.result?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row {
                Text(statusText, style = MaterialTheme.typography.labelMedium, color = statusColor, modifier = Modifier.weight(1f))
                Text(
                    DateUtils.getRelativeTimeSpanString(command.createdAt).toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
