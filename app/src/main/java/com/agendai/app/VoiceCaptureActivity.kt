package com.agendai.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.agendai.app.calendar.CalendarRepository
import com.agendai.app.data.EventFormatter
import com.agendai.app.data.HistoryItem
import com.agendai.app.data.Settings
import com.agendai.app.parser.EventDraft
import com.agendai.app.parser.EventParser
import com.agendai.app.parser.ParsedCommand
import com.agendai.app.ui.theme.AgendAITheme
import com.agendai.app.widget.AgendAIWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Fluxo de captura por voz, aberto pela tela principal e pelo widget.
 * Ouve o comando, interpreta, grava no Google Agenda e mostra o resultado com "Desfazer".
 */
class VoiceCaptureActivity : ComponentActivity() {

    sealed interface UiState {
        data object Working : UiState
        data class Listening(val prompt: String) : UiState
        data class Done(val draft: EventDraft, val eventId: Long) : UiState
        data class Failed(val message: String, val canRetry: Boolean) : UiState
    }

    private lateinit var settings: Settings
    private lateinit var repo: CalendarRepository
    private var ui by mutableStateOf<UiState>(UiState.Working)
    private var heard by mutableStateOf("")
    private var onSpeech: ((String?) -> Unit)? = null
    private var speaker: Speaker? = null

    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        val cb = onSpeech
        onSpeech = null
        cb?.invoke(if (res.resultCode == RESULT_OK) text?.takeIf { it.isNotBlank() } else null)
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (repo.hasPermission()) begin()
        else ui = UiState.Failed(getString(R.string.error_permission), canRetry = false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        repo = CalendarRepository(this)
        if (settings.speak) speaker = Speaker(this)
        setContent {
            AgendAITheme {
                CaptureScreen(
                    state = ui,
                    heard = heard,
                    onDismiss = { finish() },
                    onUndo = { undo(it) },
                    onRetry = { begin() },
                )
            }
        }
        if (savedInstanceState == null) {
            if (repo.hasPermission()) begin() else permissionLauncher.launch(CalendarRepository.PERMISSIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        heard = ""
        if (repo.hasPermission()) begin() else permissionLauncher.launch(CalendarRepository.PERMISSIONS)
    }

    override fun onDestroy() {
        speaker?.shutdown()
        super.onDestroy()
    }

    private fun begin() {
        val typed = intent.getStringExtra(EXTRA_TEXT)
        if (typed != null) {
            intent.removeExtra(EXTRA_TEXT)
            handleCommand(typed)
            return
        }
        listen(getString(R.string.prompt_command)) { text ->
            if (text == null) finish() else handleCommand(text)
        }
    }

    /** Abre o reconhecimento de voz do sistema em pt-BR. */
    internal fun listen(prompt: String, callback: (String?) -> Unit) {
        ui = UiState.Listening(prompt)
        onSpeech = callback
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, LANGUAGE)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try {
            speechLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            onSpeech = null
            ui = UiState.Failed(getString(R.string.error_no_recognizer), canRetry = false)
        }
    }

    private fun handleCommand(text: String) {
        heard = text
        val parsed = EventParser.parse(text, LocalDateTime.now())
        askMissing(parsed)
    }

    /**
     * Pergunta por voz o que faltou na frase, uma pergunta por vez:
     * 1. "Qual o horário do seu evento?" quando não houve horário (resposta "o dia todo" vira dia inteiro);
     * 2. "Quanto tempo antes devo te avisar?" quando o lembrete não foi dito e a opção está ligada.
     * Se o usuário cancelar uma pergunta, usa o padrão (dia inteiro / lembrete padrão).
     */
    private fun askMissing(parsed: ParsedCommand, askedTime: Boolean = false, attempts: Int = 0) {
        if (!askedTime && !parsed.hasTime && settings.askTime) {
            val question = if (attempts == 0) getString(R.string.ask_time) else getString(R.string.ask_time_retry)
            ask(question) { answer ->
                if (answer == null) return@ask askMissing(parsed, askedTime = true)
                when (val t = EventParser.parseTimeAnswer(answer, LocalDateTime.now())) {
                    null -> if (attempts < 1) askMissing(parsed, askedTime = false, attempts = attempts + 1)
                            else askMissing(parsed, askedTime = true)
                    EventParser.TimeAnswer.AllDay -> askMissing(parsed, askedTime = true)
                    is EventParser.TimeAnswer.At -> askMissing(
                        parsed.copy(
                            time = t.time,
                            endTime = t.endTime ?: parsed.endTime,
                            durationMinutes = t.durationMinutes ?: parsed.durationMinutes,
                            date = parsed.date ?: t.date,
                        ),
                        askedTime = true,
                    )
                }
            }
            return
        }
        if (parsed.reminderMinutes == null && settings.askReminder) {
            ask(getString(R.string.ask_reminder)) { answer ->
                val minutes = answer?.let { EventParser.parseReminderAnswer(it) }
                save(parsed.copy(reminderMinutes = minutes ?: settings.defaultReminder))
            }
            return
        }
        save(parsed)
    }

    /** Fala a pergunta (se a voz estiver ligada) e abre o microfone para a resposta. */
    private fun ask(question: String, onAnswer: (String?) -> Unit) {
        ui = UiState.Listening(question)
        val s = speaker
        if (s == null) listen(question, onAnswer)
        else s.say(question) { listen(question, onAnswer) }
    }

    internal fun save(parsed: ParsedCommand) {
        ui = UiState.Working
        // NO_REMINDER (-1) = o usuário disse que não quer aviso.
        val reminder = parsed.reminderMinutes ?: settings.defaultReminder
        val draft = parsed.copy(reminderMinutes = reminder.takeIf { it >= 0 })
            .toEvent(LocalDateTime.now(), settings.defaultDuration)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val calendarId = repo.resolveCalendarId(settings.calendarId)
                        ?: error(getString(R.string.error_no_calendar))
                    repo.insert(draft, calendarId)
                }
            }
            result.onSuccess { id ->
                val startMillis = if (draft.allDay) draft.start.atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
                else draft.start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                settings.addHistory(HistoryItem(id, draft.title, startMillis, draft.allDay, EventFormatter.whenText(draft)))
                onEventsChanged(this@VoiceCaptureActivity)
                ui = UiState.Done(draft, id)
                onSaved(draft)
            }.onFailure {
                ui = UiState.Failed(it.message ?: getString(R.string.error_generic), canRetry = true)
            }
        }
    }

    /** Gancho chamado após salvar (ex.: falar a confirmação). */
    internal fun onSaved(draft: EventDraft) {
        speaker?.say(EventFormatter.spoken(draft))
    }

    private fun undo(eventId: Long) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { repo.delete(eventId) }
            settings.removeHistory(eventId)
            onEventsChanged(this@VoiceCaptureActivity)
            finish()
        }
    }

    companion object {
        const val EXTRA_TEXT = "com.agendai.app.TEXT"
        const val LANGUAGE = "pt-BR"

        fun intent(context: Context, typedText: String? = null): Intent =
            Intent(context, VoiceCaptureActivity::class.java).apply {
                if (typedText != null) putExtra(EXTRA_TEXT, typedText)
            }

        /** Avisa outras partes do app (ex.: widget) que a lista de eventos mudou. */
        fun onEventsChanged(context: Context) = AgendAIWidget.refresh(context)
    }
}

@Composable
private fun CaptureScreen(
    state: VoiceCaptureActivity.UiState,
    heard: String,
    onDismiss: () -> Unit,
    onUndo: (Long) -> Unit,
    onRetry: () -> Unit,
) {
    if (state is VoiceCaptureActivity.UiState.Done) {
        LaunchedEffect(state) { delay(6000); onDismiss() }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Card(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (state) {
                    is VoiceCaptureActivity.UiState.Working -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                        Spacer(Modifier.size(16.dp))
                        Text("Adicionando…", style = MaterialTheme.typography.titleMedium)
                    }
                    is VoiceCaptureActivity.UiState.Listening -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Mic, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.size(16.dp))
                        Text(state.prompt, style = MaterialTheme.typography.titleMedium)
                    }
                    is VoiceCaptureActivity.UiState.Done -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.size(16.dp))
                            Text("Adicionado ao Google Agenda", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(state.draft.title, style = MaterialTheme.typography.headlineSmall)
                        Text(EventFormatter.whenText(state.draft), style = MaterialTheme.typography.bodyLarge)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { onUndo(state.eventId) }) { Text("Desfazer") }
                            Button(onClick = onDismiss) { Text("OK") }
                        }
                    }
                    is VoiceCaptureActivity.UiState.Failed -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.size(16.dp))
                            Text(state.message, style = MaterialTheme.typography.titleMedium)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = onDismiss) { Text("Fechar") }
                            if (state.canRetry) Button(onClick = onRetry) { Text("Tentar de novo") }
                        }
                    }
                }
                if (heard.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text("“$heard”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
