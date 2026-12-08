package com.agendai.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.agendai.app.calendar.CalendarInfo
import com.agendai.app.calendar.CalendarRepository
import com.agendai.app.data.EventFormatter
import com.agendai.app.data.HistoryItem
import com.agendai.app.data.Settings
import com.agendai.app.ui.theme.AgendAITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AgendAITheme { HomeScreen() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val repo = remember { CalendarRepository(context) }
    val scope = rememberCoroutineScope()

    var hasPermission by remember { mutableStateOf(repo.hasPermission()) }
    var calendars by remember { mutableStateOf(emptyList<CalendarInfo>()) }
    var history by remember { mutableStateOf(settings.history()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var typed by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPermission = repo.hasPermission()
        refreshKey++
    }

    LifecycleResumeEffect(refreshKey) {
        hasPermission = repo.hasPermission()
        history = settings.history()
        scope.launch { calendars = withContext(Dispatchers.IO) { repo.calendars() } }
        onPauseOrDispose {}
    }

    Scaffold(topBar = { TopAppBar(title = { Text("AgendAI") }) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!hasPermission) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Permita o acesso à agenda", style = MaterialTheme.typography.titleMedium)
                        Text("O AgendAI grava os eventos no calendário da sua conta Google neste aparelho, que sincroniza com o Google Agenda.")
                        Button(onClick = { permissionLauncher.launch(CalendarRepository.PERMISSIONS) }) { Text("Permitir") }
                    }
                }
            }

            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(16.dp))
                    LargeFloatingActionButton(
                        onClick = { context.startActivity(VoiceCaptureActivity.intent(context)) },
                        shape = CircleShape,
                        modifier = Modifier.size(120.dp),
                    ) { Icon(Icons.Filled.Mic, contentDescription = "Falar comando", Modifier.size(56.dp)) }
                    Spacer(Modifier.height(12.dp))
                    Text("Toque e diga, por exemplo:", style = MaterialTheme.typography.bodyMedium)
                    Text("“Reunião amanhã às 15h”", style = MaterialTheme.typography.titleMedium)
                }
            }

            item {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Ou digite o comando") },
                    placeholder = { Text("Dentista sexta às 9h30") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (typed.isNotBlank()) { context.startActivity(VoiceCaptureActivity.intent(context, typed)); typed = "" }
                    }),
                    trailingIcon = {
                        IconButton(enabled = typed.isNotBlank(), onClick = {
                            context.startActivity(VoiceCaptureActivity.intent(context, typed)); typed = ""
                        }) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Adicionar") }
                    },
                )
            }

            if (history.isNotEmpty()) {
                item { Text("Adicionados recentemente", style = MaterialTheme.typography.titleMedium) }
                items(history, key = { it.eventId }) { h ->
                    HistoryRow(h) {
                        scope.launch {
                            withContext(Dispatchers.IO) { repo.delete(h.eventId) }
                            settings.removeHistory(h.eventId)
                            VoiceCaptureActivity.onEventsChanged(context)
                            history = settings.history()
                        }
                    }
                }
            }

            item { HorizontalDivider() }
            item { Text("Configurações", style = MaterialTheme.typography.titleMedium) }
            item {
                CalendarPicker(calendars, settings.calendarId ?: calendars.firstOrNull()?.id) {
                    settings.calendarId = it
                    refreshKey++
                }
            }
            item {
                ChoiceRow("Duração padrão", listOf(30 to "30 min", 60 to "1 h", 90 to "1h30", 120 to "2 h"), settings.defaultDuration) {
                    settings.defaultDuration = it; refreshKey++
                }
            }
            item {
                ChoiceRow("Lembrete padrão", listOf(-1 to "Nenhum", 10 to "10 min", 30 to "30 min", 60 to "1 h"), settings.defaultReminder) {
                    settings.defaultReminder = it; refreshKey++
                }
            }
            item { ExtraSettings(settings) { refreshKey++ } }
        }
    }
}

/** Perguntas e voz do assistente. */
@Composable
internal fun ExtraSettings(settings: Settings, onChanged: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwitchRow("Perguntar o horário quando eu não disser", "Se desligado, o evento vira de dia inteiro.", settings.askTime) {
            settings.askTime = it; onChanged()
        }
        SwitchRow("Perguntar quanto tempo antes avisar", "Se desligado, usa o lembrete padrão.", settings.askReminder) {
            settings.askReminder = it; onChanged()
        }
        SwitchRow("Falar as perguntas e a confirmação", null, settings.speak) {
            settings.speak = it; onChanged()
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
    )
}

@Composable
private fun HistoryRow(item: HistoryItem, onDelete: () -> Unit) {
    ListItem(
        headlineContent = { Text(item.title) },
        supportingContent = { Text(EventFormatter.whenText(item.startMillis, item.allDay)) },
        leadingContent = { Icon(Icons.Filled.Event, null) },
        trailingContent = {
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Remover da agenda") }
        },
    )
}

@Composable
private fun ChoiceRow(label: String, options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, text) ->
                FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(text) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarPicker(calendars: List<CalendarInfo>, selectedId: Long?, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selected = calendars.firstOrNull { it.id == selectedId }
    if (calendars.isEmpty()) {
        Box { Text("Nenhuma agenda disponível. Verifique se há uma conta Google no aparelho.", style = MaterialTheme.typography.bodySmall) }
        return
    }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selected?.let { "${it.name} (${it.account})" } ?: "",
            onValueChange = {},
            readOnly = true,
            label = { Text("Agenda") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            calendars.forEach { c ->
                DropdownMenuItem(
                    text = { Text("${c.name} · ${c.account}") },
                    onClick = { onSelect(c.id); expanded = false },
                )
            }
        }
    }
}
