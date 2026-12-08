package com.agendai.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class HistoryItem(
    val eventId: Long,
    val title: String,
    val startMillis: Long,
    val allDay: Boolean,
    val whenText: String,
)

/** Preferências simples do app (SharedPreferences). */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("agendai", Context.MODE_PRIVATE)

    var calendarId: Long?
        get() = prefs.getLong(KEY_CALENDAR, -1L).takeIf { it >= 0 }
        set(v) = prefs.edit().putLong(KEY_CALENDAR, v ?: -1L).apply()

    /** Duração padrão em minutos, quando a frase não diz. */
    var defaultDuration: Int
        get() = prefs.getInt(KEY_DURATION, 60)
        set(v) = prefs.edit().putInt(KEY_DURATION, v).apply()

    /** Lembrete padrão em minutos antes; -1 = sem lembrete. */
    var defaultReminder: Int
        get() = prefs.getInt(KEY_REMINDER, 10)
        set(v) = prefs.edit().putInt(KEY_REMINDER, v).apply()

    /** Perguntar o horário quando a frase não traz um (senão vira evento de dia inteiro). */
    var askTime: Boolean
        get() = prefs.getBoolean(KEY_ASK_TIME, true)
        set(v) = prefs.edit().putBoolean(KEY_ASK_TIME, v).apply()

    /** Perguntar quanto tempo antes avisar, quando a frase não diz. */
    var askReminder: Boolean
        get() = prefs.getBoolean(KEY_ASK_REMINDER, false)
        set(v) = prefs.edit().putBoolean(KEY_ASK_REMINDER, v).apply()

    /** Falar as perguntas e a confirmação em voz alta. */
    var speak: Boolean
        get() = prefs.getBoolean(KEY_SPEAK, true)
        set(v) = prefs.edit().putBoolean(KEY_SPEAK, v).apply()

    fun history(): List<HistoryItem> {
        val arr = JSONArray(prefs.getString(KEY_HISTORY, "[]"))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            HistoryItem(o.getLong("id"), o.getString("title"), o.getLong("start"), o.getBoolean("allDay"), o.optString("when"))
        }
    }

    fun addHistory(item: HistoryItem) {
        val list = (listOf(item) + history()).take(MAX_HISTORY)
        saveHistory(list)
    }

    fun removeHistory(eventId: Long) = saveHistory(history().filterNot { it.eventId == eventId })

    private fun saveHistory(list: List<HistoryItem>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.eventId).put("title", it.title).put("start", it.startMillis)
                .put("allDay", it.allDay).put("when", it.whenText))
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    private companion object {
        const val KEY_CALENDAR = "calendar_id"
        const val KEY_DURATION = "default_duration"
        const val KEY_REMINDER = "default_reminder"
        const val KEY_ASK_TIME = "ask_time"
        const val KEY_ASK_REMINDER = "ask_reminder"
        const val KEY_SPEAK = "speak"
        const val KEY_HISTORY = "history"
        const val MAX_HISTORY = 10
    }
}
