package com.agendai.app.data

import com.agendai.app.parser.EventDraft
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object EventFormatter {
    private val ptBR = Locale.forLanguageTag("pt-BR")
    private val dayFmt = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", ptBR)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", ptBR)

    fun whenText(draft: EventDraft, today: LocalDate = LocalDate.now()): String {
        val date = draft.start.toLocalDate()
        val day = when (date) {
            today -> "hoje"
            today.plusDays(1) -> "amanhã"
            else -> date.format(dayFmt)
        }
        if (draft.allDay) return "$day (dia inteiro)"
        val end = if (draft.end.toLocalDate() == date) "–${draft.end.format(timeFmt)}" else ""
        return "$day, ${draft.start.format(timeFmt)}$end"
    }

    /** Texto de data/hora calculado na hora de exibir (não fica desatualizado como "amanhã"). */
    fun whenText(startMillis: Long, allDay: Boolean, today: LocalDate = LocalDate.now()): String {
        val zone = if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDateTime()
        val date = start.toLocalDate()
        val day = when (date) {
            today -> "hoje"
            today.plusDays(1) -> "amanhã"
            today.minusDays(1) -> "ontem"
            else -> date.format(DateTimeFormatter.ofPattern("EEE, d MMM", ptBR))
        }
        return if (allDay) day else "$day, ${start.format(timeFmt)}"
    }

    /** Frase curta para falar em voz alta. */
    fun spoken(draft: EventDraft, today: LocalDate = LocalDate.now()): String {
        val date = draft.start.toLocalDate()
        val day = when (date) {
            today -> "hoje"
            today.plusDays(1) -> "amanhã"
            else -> date.format(dayFmt)
        }
        return if (draft.allDay) "${draft.title}, $day, adicionado à agenda."
        else "${draft.title}, $day às ${draft.start.format(timeFmt)}, adicionado à agenda."
    }
}
