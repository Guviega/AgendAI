package com.agendai.app.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** "Agora" fixo: terça-feira, 8 de dezembro de 2026, 10:00. */
class EventParserTest {
    private val now = LocalDateTime.of(2026, 12, 8, 10, 0)
    private fun p(s: String) = EventParser.parse(s, now)
    private fun d(day: Int, month: Int = 12, year: Int = 2026) = LocalDate.of(year, month, day)
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)

    @Test fun amanhaAsQuinzeHoras() {
        val r = p("Reunião amanhã às 15h")
        assertEquals("Reunião", r.title)
        assertEquals(d(9), r.date)
        assertEquals(t(15), r.time)
    }

    @Test fun comandoComVerboEHorarioComMinutos() {
        val r = p("marcar dentista na sexta-feira às 9 e meia")
        assertEquals("Dentista", r.title)
        assertEquals(d(11), r.date)
        assertEquals(t(9, 30), r.time)
    }

    @Test fun tardeConverteParaPm() {
        val r = p("ligar para o João hoje às 3 da tarde")
        assertEquals("Ligar para o João", r.title)
        assertEquals(d(8), r.date)
        assertEquals(t(15), r.time)
    }

    @Test fun horarioComDoisPontos() {
        val r = p("call com cliente 14:30")
        assertEquals("Call com cliente", r.title)
        assertNull(r.date)
        assertEquals(t(14, 30), r.time)
    }

    @Test fun formato15h30() {
        assertEquals(t(15, 30), p("treino 15h30").time)
    }

    @Test fun diaDoMesPorExtenso() {
        val r = p("almoço com a Ana dia 20 de dezembro ao meio-dia")
        assertEquals("Almoço com a Ana", r.title)
        assertEquals(d(20), r.date)
        assertEquals(t(12), r.time)
    }

    @Test fun dataNumericaNoAnoSeguinte() {
        val r = p("aniversário da mãe 05/03")
        assertEquals("Aniversário da mãe", r.title)
        assertEquals(d(5, 3, 2027), r.date)
        assertNull(r.time)
    }

    @Test fun diaSemMesPassadoVaiParaProximoMes() {
        assertEquals(d(3, 1, 2027), p("pagar aluguel dia 3").date)
        assertEquals(d(15), p("pagar aluguel dia 15").date)
    }

    @Test fun intervaloDeHorario() {
        val r = p("academia das 18h às 19h30")
        assertEquals("Academia", r.title)
        assertEquals(t(18), r.time)
        assertEquals(t(19, 30), r.endTime)
    }

    @Test fun intervaloSemPeriodoNoFim() {
        val r = p("plantão das 2 às 5 da tarde")
        assertEquals(t(14), r.time)
        assertEquals(t(17), r.endTime)
    }

    @Test fun duracao() {
        val r = p("estudar inglês amanhã às 20h por 2 horas")
        assertEquals("Estudar inglês", r.title)
        assertEquals(120, r.durationMinutes)
        assertEquals(t(20), r.time)
    }

    @Test fun duracaoHoraEMeia() {
        assertEquals(90, p("reunião às 10h por uma hora e meia").durationMinutes)
        assertEquals(30, p("reunião às 10h por meia hora").durationMinutes)
    }

    @Test fun lembrete() {
        val r = p("consulta médica amanhã às 8h e me avise 30 minutos antes")
        assertEquals("Consulta médica", r.title)
        assertEquals(30, r.reminderMinutes)
        assertEquals(t(8), r.time)
    }

    @Test fun lembreteComPalavra() {
        val r = p("prova sexta às 19h com lembrete de 1 hora")
        assertEquals("Prova", r.title)
        assertEquals(60, r.reminderMinutes)
    }

    @Test fun semHorarioViraDiaInteiro() {
        val r = p("lembrar de pagar a conta de luz amanhã")
        assertEquals("Pagar a conta de luz", r.title)
        assertNull(r.time)
        val e = r.toEvent(now, 60)
        assertTrue(e.allDay)
        assertEquals(d(9).atStartOfDay(), e.start)
    }

    @Test fun periodoSemHorario() {
        val r = p("correr amanhã de manhã")
        assertEquals("Correr", r.title)
        assertEquals(t(9), r.time)
        assertEquals(t(20), p("jantar hoje à noite").time)
    }

    @Test fun depoisDeAmanhaEDaquiA() {
        assertEquals(d(10), p("dentista depois de amanhã").date)
        assertEquals(d(11), p("entrega daqui a 3 dias").date)
        assertEquals(d(22), p("viagem em 2 semanas").date)
    }

    @Test fun diaDaSemanaQueVem() {
        assertEquals(d(14), p("reunião segunda que vem às 10h").date)
        assertEquals(d(15), p("reunião na terça às 10h").date)
        assertEquals(d(10), p("médico quinta-feira às 14 horas").date)
    }

    @Test fun ordinalNaoViraDiaDaSemana() {
        val r = p("revisar a segunda versão do contrato amanhã")
        assertEquals("Revisar a segunda versão do contrato", r.title)
        assertEquals(d(9), r.date)
    }

    @Test fun horarioPassadoSemDataVaiParaAmanha() {
        val e = p("tomar remédio às 8h").toEvent(now, 60)
        assertEquals(LocalDateTime.of(2026, 12, 9, 8, 0), e.start)
        assertEquals(LocalDateTime.of(2026, 12, 9, 9, 0), e.end)
    }

    @Test fun numeroPorExtensoNaoViraHorarioSemContexto() {
        val r = p("comprar duas pizzas amanhã")
        assertEquals("Comprar duas pizzas", r.title)
        assertNull(r.time)
    }

    @Test fun removeNoCalendario() {
        assertEquals("Futebol", p("adicionar futebol sábado às 16h no calendário").title)
        assertEquals("Futebol", p("coloca futebol na minha agenda sábado às 16h").title)
    }

    @Test fun respostaDeHorario() {
        assertEquals(EventParser.TimeAnswer.At(t(15), null, null, null), EventParser.parseTimeAnswer("às 3 da tarde", now))
        assertEquals(EventParser.TimeAnswer.At(t(9, 30), null, null, null), EventParser.parseTimeAnswer("9:30", now))
        assertEquals(EventParser.TimeAnswer.AllDay, EventParser.parseTimeAnswer("o dia todo", now))
        assertNull(EventParser.parseTimeAnswer("não sei", now))
    }

    @Test fun respostaDeLembrete() {
        assertEquals(10, EventParser.parseReminderAnswer("10 minutos antes"))
        assertEquals(30, EventParser.parseReminderAnswer("meia hora"))
        assertEquals(60, EventParser.parseReminderAnswer("uma hora antes"))
        assertEquals(1440, EventParser.parseReminderAnswer("um dia antes"))
        assertEquals(15, EventParser.parseReminderAnswer("15"))
        assertEquals(EventParser.NO_REMINDER, EventParser.parseReminderAnswer("não precisa"))
    }
}
