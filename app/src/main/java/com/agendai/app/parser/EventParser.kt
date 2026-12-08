package com.agendai.app.parser

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Resultado da interpretação de uma frase.
 *
 * [date] e [time] ficam nulos quando a frase não os menciona, para que o app possa
 * perguntar ao usuário (ou aplicar um padrão) antes de criar o evento.
 */
data class ParsedCommand(
    val title: String,
    val date: LocalDate?,
    val time: LocalTime?,
    val endTime: LocalTime?,
    val durationMinutes: Int?,
    val reminderMinutes: Int?,
) {
    val hasTime: Boolean get() = time != null

    /** Monta o evento final. Sem horário vira evento de dia inteiro. */
    fun toEvent(now: LocalDateTime, defaultDurationMinutes: Int): EventDraft {
        val start = time
        if (start == null) {
            val day = date ?: now.toLocalDate()
            return EventDraft(title, day.atStartOfDay(), day.plusDays(1).atStartOfDay(), allDay = true, reminderMinutes)
        }
        var day = date ?: now.toLocalDate()
        // "às 8h" dito às 10h sem data -> amanhã às 8h.
        if (date == null && day.atTime(start).isBefore(now)) day = day.plusDays(1)
        val startDt = day.atTime(start)
        val endDt = when {
            endTime != null -> day.atTime(endTime).let { if (!it.isAfter(startDt)) it.plusDays(1) else it }
            durationMinutes != null -> startDt.plusMinutes(durationMinutes.toLong())
            else -> startDt.plusMinutes(defaultDurationMinutes.toLong())
        }
        return EventDraft(title, startDt, endDt, allDay = false, reminderMinutes)
    }
}

data class EventDraft(
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val allDay: Boolean,
    val reminderMinutes: Int?,
)

/**
 * Interpretador de comandos de voz em português do Brasil.
 *
 * Exemplos: "reunião amanhã às 15h", "dentista sexta às 9 e meia por 1 hora",
 * "almoço com a Ana dia 20 de dezembro ao meio-dia", "academia das 18h às 19h30".
 */
object EventParser {

    fun parse(text: String, now: LocalDateTime = LocalDateTime.now()): ParsedCommand =
        Session(text, now).run()

    /** Interpreta só um horário (resposta à pergunta "Qual o horário?"). */
    fun parseTimeAnswer(text: String, now: LocalDateTime = LocalDateTime.now()): TimeAnswer? {
        val n = normalize(text)
        if (Regex("\\b(dia (todo|inteiro)|o dia todo|sem horario|nenhum)\\b").containsMatchIn(n)) return TimeAnswer.AllDay
        val p = Session(text, now).run()
        val t = p.time ?: return null
        return TimeAnswer.At(t, p.endTime, p.durationMinutes, p.date)
    }

    /** Interpreta a antecedência do lembrete ("10 minutos antes", "meia hora", "não precisa"). */
    fun parseReminderAnswer(text: String): Int? {
        val n = normalize(text)
        if (Regex("\\b(nao|nenhum|sem|nada|dispensa)\\b").containsMatchIn(n)) return NO_REMINDER
        val toks = n.split(Regex("[^a-z0-9:]+")).filter { it.isNotEmpty() }
        var i = 0
        var total = 0
        var found = false
        while (i < toks.size) {
            val t = toks[i]
            if (t == "meia" && toks.getOrNull(i + 1)?.startsWith("hora") == true) { total += 30; found = true; i += 2; continue }
            val num = t.toIntOrNull() ?: NUMBERS[t]
            val unit = toks.getOrNull(i + 1)
            if (num != null && unit != null) {
                val mult = unitMinutes(unit)
                if (mult != null) {
                    total += num * mult; found = true; i += 2
                    if (toks.getOrNull(i) == "e" && toks.getOrNull(i + 1) == "meia") { total += mult / 2; i += 2 }
                    continue
                }
            }
            if (num != null && unit == null && !found) { total += num; found = true } // "15" -> 15 minutos
            i++
        }
        if (!found && Regex("\\bna hora\\b").containsMatchIn(n)) return 0
        return if (found) total else null
    }

    const val NO_REMINDER = -1

    sealed interface TimeAnswer {
        data object AllDay : TimeAnswer
        data class At(val time: LocalTime, val endTime: LocalTime?, val durationMinutes: Int?, val date: LocalDate?) : TimeAnswer
    }

    // ---------------------------------------------------------------------------------------

    private class Tok(val text: String, val norm: String, val start: Int, val end: Int)

    private class TimeMatch(val hour: Int, val minute: Int, val next: Int, val strong: Boolean, val period: String?, val zeroPadded: Boolean)

    private class Session(val original: String, val now: LocalDateTime) {
        val toks: List<Tok> = tokenize(original)
        val used = BooleanArray(toks.size)
        val today: LocalDate = now.toLocalDate()

        var date: LocalDate? = null
        var time: LocalTime? = null
        var endTime: LocalTime? = null
        var duration: Int? = null
        var reminder: Int? = null

        fun t(i: Int): String? = toks.getOrNull(i)?.takeIf { !used[i] }?.norm
        fun use(from: Int, toExclusive: Int) { for (k in from until toExclusive) if (k in used.indices) used[k] = true }

        /** Consome palavras de ligação imediatamente antes de [i] ("na", "para as", ...). */
        fun usePrefix(i: Int, words: Set<String>, max: Int = 3) {
            var k = i - 1
            var n = 0
            while (k >= 0 && n < max && !used[k] && toks[k].norm in words) { used[k] = true; k--; n++ }
        }

        fun run(): ParsedCommand {
            parseReminders()
            parseDates()
            parseDurations()
            parseTimes()
            parsePeriodsOnly()
            return ParsedCommand(buildTitle(), date, time, endTime, duration, reminder)
        }

        // ---- lembretes: "me avise 10 minutos antes", "com lembrete de 1 hora" ----
        fun parseReminders() {
            for (i in toks.indices) {
                if (used[i]) continue
                val start = i
                var j = i
                if (t(j) == "lembrete" || t(j) == "aviso" || t(j) == "alerta") {
                    j++
                    if (t(j) == "de") j++
                    val m = readAmount(j) ?: continue
                    if (t(m.second) == "antes") use(start, m.second + 1) else use(start, m.second)
                    usePrefix(start, setOf("com", "e"))
                    reminder = m.first
                    return
                }
                val m = readAmount(j) ?: continue
                if (t(m.second) == "antes") {
                    // "me avise 10 minutos antes", "avisar 1 hora antes"
                    use(start, m.second + 1)
                    usePrefix(start, setOf("me", "avise", "avisa", "avisar", "lembre", "lembrar", "notifique", "notificar", "com", "e"), 4)
                    reminder = m.first
                    return
                }
            }
        }

        /** Lê "10 minutos", "1 hora", "meia hora", "uma hora e meia", "2 dias". Retorna (minutos, próximo índice). */
        fun readAmount(i: Int): Pair<Int, Int>? {
            val a = t(i) ?: return null
            if (a == "meia" && t(i + 1)?.let { it == "hora" } == true) return 30 to i + 2
            val num = a.toIntOrNull() ?: NUMBERS[a] ?: return null
            val unit = t(i + 1) ?: return null
            val mult = unitMinutes(unit) ?: return null
            var total = num * mult
            var j = i + 2
            if (t(j) == "e" && t(j + 1) == "meia") { total += mult / 2; j += 2 }
            else if (t(j) == "e" && mult == 60) {
                val mm = t(j + 1)?.let { it.toIntOrNull() ?: NUMBERS[it] }
                val u = t(j + 2)
                if (mm != null && u != null && unitMinutes(u) == 1) { total += mm; j += 3 }
            }
            return total to j
        }

        // ---- datas ----
        fun parseDates() {
            for (i in toks.indices) {
                if (used[i] || date != null) continue
                val w = toks[i].norm
                when {
                    w == "hoje" -> { date = today; use(i, i + 1); usePrefix(i, DATE_PREFIX) }
                    w == "amanha" -> { date = today.plusDays(1); use(i, i + 1); usePrefix(i, DATE_PREFIX) }
                    w == "depois" && t(i + 1) == "de" && t(i + 2) == "amanha" -> {
                        date = today.plusDays(2); use(i, i + 3); usePrefix(i, DATE_PREFIX)
                    }
                    (w == "daqui" && t(i + 1) == "a") || w == "em" -> {
                        val j = if (w == "daqui") i + 2 else i + 1
                        val n = t(j)?.let { it.toIntOrNull() ?: NUMBERS[it] } ?: continue
                        val days = when (t(j + 1)) {
                            "dia", "dias" -> n.toLong()
                            "semana", "semanas" -> n * 7L
                            "mes", "meses" -> { date = today.plusMonths(n.toLong()); use(i, j + 2); usePrefix(i, DATE_PREFIX); continue }
                            else -> continue
                        }
                        date = today.plusDays(days); use(i, j + 2); usePrefix(i, DATE_PREFIX)
                    }
                    weekday(w) != null -> {
                        val dow = weekday(w)!!
                        var j = i + 1
                        if (t(j) == "feira") j++
                        var nextWeek = false
                        if (t(j) == "que" && t(j + 1) == "vem") { nextWeek = true; j += 2 }
                        if (t(j) == "da" && t(j + 1) == "semana" && t(j + 2) == "que" && t(j + 3) == "vem") { nextWeek = true; j += 4 }
                        if (t(j) == "da" && t(j + 1) == "proxima" && t(j + 2) == "semana") { nextWeek = true; j += 3 }
                        // "segunda" e "quinta" também são ordinais: exige contexto se vierem sozinhas no meio do título.
                        val prev = toks.getOrNull(i - 1)?.norm
                        val hasContext = (prev in WEEKDAY_PREFIX && prev != "a" && prev != "o") || j > i + 1 || toks[i].text.lowercase().endsWith("feira") || i == 0 ||
                            (dow != DayOfWeek.MONDAY && dow != DayOfWeek.THURSDAY)
                        if (!hasContext) continue
                        var d = today.with(TemporalAdjusters.next(dow))
                        if (nextWeek && d.isBefore(today.plusDays(7)) && today.dayOfWeek.value < dow.value) d = d.plusDays(7)
                        date = d
                        use(i, j)
                        usePrefix(i, WEEKDAY_PREFIX)
                    }
                    else -> parseAbsoluteDate(i)
                }
            }
            if (date == null) {
                for (i in toks.indices) {
                    if (used[i]) continue
                    if ((t(i) == "semana" && t(i + 1) == "que" && t(i + 2) == "vem")) {
                        date = today.plusWeeks(1); use(i, i + 3); usePrefix(i, setOf("na", "para", "pra", "a")); break
                    }
                    if (t(i) == "proxima" && t(i + 1) == "semana") {
                        date = today.plusWeeks(1); use(i, i + 2); usePrefix(i, setOf("na", "para", "pra", "a")); break
                    }
                }
            }
        }

        fun parseAbsoluteDate(i: Int) {
            val w = toks[i].norm
            // 15/03 ou 15/03/2027 ou 15-03
            Regex("^(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{2,4}))?$").matchEntire(w)?.let { m ->
                val d = m.groupValues[1].toInt()
                val mo = m.groupValues[2].toInt()
                val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
                buildDate(d, mo, y)?.let { date = it; use(i, i + 1); usePrefix(i, DATE_PREFIX + "dia") }
                return
            }
            // "dia 15", "dia 15 de março", "15 de março de 2027", "dia primeiro"
            var j = i
            val hasDia = w == "dia"
            if (hasDia) j++
            val dayTok = t(j) ?: return
            val day = dayTok.toIntOrNull() ?: if (dayTok == "primeiro") 1 else if (hasDia) NUMBERS[dayTok] else null
            if (day == null || day !in 1..31) return
            j++
            var month: Int? = null
            var year: Int? = null
            if (t(j) == "de" && MONTHS[t(j + 1)] != null) {
                month = MONTHS[t(j + 1)]; j += 2
                if (t(j) == "de" && t(j + 1)?.matches(Regex("\\d{4}")) == true) { year = t(j + 1)!!.toInt(); j += 2 }
            } else if (MONTHS[t(j)] != null) {
                month = MONTHS[t(j)]; j += 1
            }
            if (!hasDia && month == null) return
            // "dia 3 às..." — evita confundir "dia" com outra coisa: exige que não seja seguido de "h"/horas
            if (month == null && (t(j) == "h" || t(j)?.startsWith("hora") == true)) return
            val d = if (month == null) {
                var candidate = buildDate(day, today.monthValue, today.year)
                if (candidate != null && candidate.isBefore(today)) candidate = buildDate(day, today.plusMonths(1).monthValue, today.plusMonths(1).year)
                candidate
            } else buildDate(day, month, year)
            d?.let { date = it; use(i, j); usePrefix(i, DATE_PREFIX) }
        }

        fun buildDate(d: Int, m: Int, y: Int?): LocalDate? = try {
            val base = LocalDate.of(y ?: today.year, m, d)
            if (y == null && base.isBefore(today)) base.plusYears(1) else base
        } catch (_: Exception) { null }

        // ---- duração: "por 2 horas", "durante 30 minutos", "por uma hora e meia" ----
        fun parseDurations() {
            for (i in toks.indices) {
                if (used[i] || duration != null) continue
                if (toks[i].norm != "por" && toks[i].norm != "durante") continue
                val m = readAmount(i + 1) ?: continue
                duration = m.first
                use(i, m.second)
            }
        }

        // ---- horários ----
        fun readTime(i: Int): TimeMatch? {
            var j = i
            val w = t(j) ?: return null
            var h: Int
            var m = 0
            var strong: Boolean
            var zero = false
            when {
                w == "meio-dia" || (w == "meio" && t(j + 1) == "dia") -> { h = 12; j += if (w == "meio") 2 else 1; strong = true }
                w == "meia-noite" || (w == "meia" && t(j + 1) == "noite") -> { h = 0; j += if (w == "meia") 2 else 1; strong = true }
                else -> {
                    val r = Regex("^(\\d{1,2})(?:(:|h)(\\d{2})?)?(?:h|hs|hrs|hr|min)?$").matchEntire(w)
                    if (r != null) {
                        h = r.groupValues[1].toInt()
                        zero = r.groupValues[1].length == 2 && r.groupValues[1][0] == '0'
                        if (r.groupValues[3].isNotEmpty()) m = r.groupValues[3].toInt()
                        strong = w.contains(':') || w.contains('h')
                        j++
                    } else {
                        h = NUMBERS[w] ?: return null
                        strong = false
                        j++
                    }
                    if (t(j) in setOf("h", "hs", "hr", "hrs", "hora", "horas")) { strong = true; j++ }
                }
            }
            // "e meia", "e 15", "e quinze minutos"
            if (m == 0 && t(j) == "e") {
                val n = t(j + 1)
                val mm = when {
                    n == "meia" -> 30
                    n != null -> n.toIntOrNull() ?: NUMBERS[n]
                    else -> null
                }
                if (mm != null && mm in 1..59 && t(j + 2).let { it == null || !it.startsWith("hora") }) {
                    m = mm; j += 2
                    if (t(j) in setOf("min", "minuto", "minutos")) j++
                }
            }
            var period: String? = null
            if (t(j) in setOf("da", "de", "pela", "a") && t(j + 1) in PERIODS) { period = t(j + 1); j += 2 }
            if (h > 23 || m > 59) return null
            return TimeMatch(h, m, j, strong, period, zero)
        }

        fun resolve(tm: TimeMatch, reference: LocalTime? = null): LocalTime {
            var h = tm.hour
            when (tm.period) {
                "tarde", "noite" -> if (h in 1..11) h += 12 else if (h == 12 && tm.period == "noite") h = 0
                "madrugada", "manha" -> if (h == 12) h = 0
                null -> {
                    if (reference != null && h < 12 && LocalTime.of(h, tm.minute) <= reference && h + 12 < 24 &&
                        LocalTime.of(h + 12, tm.minute) > reference) h += 12
                    else if (reference == null && !tm.zeroPadded && h in 1..6) h += 12 // "às 3" -> 15h
                }
            }
            return LocalTime.of(h, tm.minute)
        }

        fun parseTimes() {
            for (i in toks.indices) {
                if (used[i] || time != null) continue
                val tm = readTime(i) ?: continue
                val prev = toks.getOrNull(i - 1)?.takeIf { !used[i - 1] }?.norm
                if (!tm.strong && tm.period == null && prev !in TIME_PREFIX) continue
                val start = resolve(tm)
                time = start
                use(i, tm.next)
                usePrefix(i, TIME_PREFIX, 2)
                // intervalo: "das 14h às 16h", "de 9 até 11"
                var j = tm.next
                if (t(j) in setOf("as", "a", "ate")) {
                    var k = j + 1
                    if (t(j) == "ate" && t(k) == "as") k++
                    val end = readTime(k)
                    if (end != null) {
                        endTime = resolve(end, start)
                        use(j, end.next)
                        j = end.next
                    }
                }
            }
        }

        /** "amanhã de manhã" sem horário explícito -> horário padrão do período. */
        fun parsePeriodsOnly() {
            if (time != null) return
            for (i in toks.indices) {
                if (used[i]) continue
                val w = toks[i].norm
                val p = when {
                    w in PERIODS && toks.getOrNull(i - 1)?.norm in setOf("de", "a", "pela", "na", "nesta", "esta", "hoje") -> w
                    w == "noite" && toks.getOrNull(i - 1)?.norm == "hoje" -> w
                    else -> null
                } ?: continue
                time = when (p) {
                    "manha" -> LocalTime.of(9, 0)
                    "tarde" -> LocalTime.of(14, 0)
                    "noite" -> LocalTime.of(20, 0)
                    else -> LocalTime.of(2, 0)
                }
                if (toks[i - 1].norm == "hoje" && date == null) date = today
                use(i, i + 1)
                usePrefix(i, setOf("de", "a", "pela", "na", "nesta", "esta", "hoje"), 2)
                if (date == null && toks.getOrNull(i - 1)?.norm == "hoje") date = today
                return
            }
        }

        // ---- título ----
        fun buildTitle(): String {
            val rest = toks.indices.filter { !used[it] }.toMutableList()
            // remove "no calendário", "na agenda", "no google agenda" no fim
            fun dropTrailingCalendar() {
                if (rest.isEmpty()) return
                val last = toks[rest.last()].norm
                if (last in setOf("calendario", "agenda", "calendar")) {
                    val before = rest.getOrNull(rest.size - 2)?.let { toks[it].norm }
                    if (before in setOf("no", "na", "minha", "meu", "google", "ao", "a")) {
                        rest.removeAt(rest.size - 1)
                        while (rest.isNotEmpty() && toks[rest.last()].norm in setOf("no", "na", "minha", "meu", "google", "ao", "a")) rest.removeAt(rest.size - 1)
                    }
                }
            }
            dropTrailingCalendar()
            while (rest.isNotEmpty() && toks[rest.first()].norm in LEADING_FILLER) rest.removeAt(0)
            while (rest.isNotEmpty() && toks[rest.last()].norm in TRAILING_DANGLING) rest.removeAt(rest.size - 1)
            dropTrailingCalendar()
            val title = rest.joinToString(" ") { toks[it].text }.trim()
            if (title.isEmpty()) return "Evento"
            return title.replaceFirstChar { it.uppercase() }
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun tokenize(s: String): List<Tok> =
        Regex("[^\\s,;!?]+").findAll(s).mapNotNull { m ->
            var start = m.range.first
            var end = m.range.last + 1
            while (end > start && s[end - 1] in ".:\"')") end--
            while (start < end && s[start] in "\"'(") start++
            if (start >= end) null else {
                val text = s.substring(start, end)
                Tok(text, normalize(text).let { if (it.endsWith("-feira")) it.removeSuffix("-feira") else it }, start, end)
            }
        }.toList()

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun unitMinutes(u: String): Int? = when (u) {
        "min", "mins", "minuto", "minutos" -> 1
        "h", "hs", "hr", "hrs", "hora", "horas" -> 60
        "dia", "dias" -> 1440
        "semana", "semanas" -> 10080
        else -> null
    }

    private fun weekday(w: String): DayOfWeek? = when (w) {
        "domingo" -> DayOfWeek.SUNDAY
        "segunda" -> DayOfWeek.MONDAY
        "terca" -> DayOfWeek.TUESDAY
        "quarta" -> DayOfWeek.WEDNESDAY
        "quinta" -> DayOfWeek.THURSDAY
        "sexta" -> DayOfWeek.FRIDAY
        "sabado" -> DayOfWeek.SATURDAY
        else -> null
    }

    private val NUMBERS = mapOf(
        "um" to 1, "uma" to 1, "dois" to 2, "duas" to 2, "tres" to 3, "quatro" to 4, "cinco" to 5,
        "seis" to 6, "sete" to 7, "oito" to 8, "nove" to 9, "dez" to 10, "onze" to 11, "doze" to 12,
        "treze" to 13, "catorze" to 14, "quatorze" to 14, "quinze" to 15, "dezesseis" to 16,
        "dezessete" to 17, "dezoito" to 18, "dezenove" to 19, "vinte" to 20, "trinta" to 30,
        "quarenta" to 40, "quarenta e cinco" to 45, "cinquenta" to 50,
    )

    private val MONTHS = mapOf(
        "janeiro" to 1, "fevereiro" to 2, "marco" to 3, "abril" to 4, "maio" to 5, "junho" to 6,
        "julho" to 7, "agosto" to 8, "setembro" to 9, "outubro" to 10, "novembro" to 11, "dezembro" to 12,
    )

    private val PERIODS = setOf("manha", "tarde", "noite", "madrugada")
    private val DATE_PREFIX = setOf("para", "pra", "ate", "no", "na", "em", "de")
    private val WEEKDAY_PREFIX = setOf("na", "no", "nesta", "neste", "nessa", "nesse", "esta", "este", "essa", "esse",
        "proxima", "proximo", "para", "pra", "a", "o", "ate")
    private val TIME_PREFIX = setOf("as", "a", "pelas", "pras", "das", "ate", "para", "pra", "por", "volta", "de", "ao")
    private val LEADING_FILLER = setOf(
        "adicionar", "adiciona", "adicione", "agendar", "agende", "marcar", "marca", "marque", "criar", "cria", "crie",
        "colocar", "coloca", "coloque", "anotar", "anota", "anote", "lembrar", "lembra", "lembre", "lembre-me", "me",
        "novo", "nova", "evento", "tarefa", "compromisso", "lembrete", "de", "do", "da", "um", "uma", "o", "a", "os", "as",
        "que", "eu", "tenho", "tem", "preciso", "para", "pra", "por", "favor", "ok", "ei", "oi",
    )
    private val TRAILING_DANGLING = setOf("de", "da", "do", "para", "pra", "na", "no", "em", "as", "a", "e", "o", "com", "ate", "que", "por", "favor")
}
