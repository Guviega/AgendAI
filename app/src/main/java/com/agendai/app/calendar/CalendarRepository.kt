package com.agendai.app.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.agendai.app.parser.EventDraft
import java.time.ZoneId
import java.time.ZoneOffset

data class CalendarInfo(
    val id: Long,
    val name: String,
    val account: String,
    val isGoogle: Boolean,
    val isPrimary: Boolean,
)

/**
 * Grava eventos no provedor de calendário do Android (CalendarContract).
 *
 * Os calendários da conta Google do aparelho são sincronizados automaticamente com o
 * Google Agenda pelo próprio sistema, então não é preciso login nem chave de API.
 */
class CalendarRepository(private val context: Context) {

    fun hasPermission(): Boolean = PERMISSIONS.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun calendars(): List<CalendarInfo> {
        if (!hasPermission()) return emptyList()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${CalendarContract.Calendars.VISIBLE} = 1"
        val args = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        val result = mutableListOf<CalendarInfo>()
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, projection, selection, args, null)?.use { c ->
            while (c.moveToNext()) {
                result += CalendarInfo(
                    id = c.getLong(0),
                    name = c.getString(1) ?: "",
                    account = c.getString(2) ?: "",
                    isGoogle = c.getString(3) == GOOGLE_ACCOUNT_TYPE,
                    isPrimary = c.getInt(4) == 1,
                )
            }
        }
        // Google principal primeiro, depois demais Google, depois o resto.
        return result.sortedWith(compareByDescending<CalendarInfo> { it.isGoogle && it.isPrimary }.thenByDescending { it.isGoogle }.thenBy { it.name })
    }

    /** Calendário escolhido, ou o principal da conta Google. */
    fun resolveCalendarId(preferred: Long?): Long? {
        val all = calendars()
        return all.firstOrNull { it.id == preferred }?.id ?: all.firstOrNull()?.id
    }

    fun insert(draft: EventDraft, calendarId: Long): Long {
        val zone = ZoneId.systemDefault()
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, draft.title)
            if (draft.allDay) {
                // Eventos de dia inteiro precisam estar em UTC, à meia-noite.
                put(CalendarContract.Events.DTSTART, draft.start.toInstant(ZoneOffset.UTC).toEpochMilli())
                put(CalendarContract.Events.DTEND, draft.end.toInstant(ZoneOffset.UTC).toEpochMilli())
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                put(CalendarContract.Events.DTSTART, draft.start.atZone(zone).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND, draft.end.atZone(zone).toInstant().toEpochMilli())
                put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
            }
            put(CalendarContract.Events.HAS_ALARM, if (draft.reminderMinutes != null && draft.reminderMinutes >= 0) 1 else 0)
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: error("O calendário recusou o evento")
        val eventId = ContentUris.parseId(uri)
        draft.reminderMinutes?.takeIf { it >= 0 }?.let { minutes ->
            context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, minutes)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            })
        }
        return eventId
    }

    fun delete(eventId: Long): Boolean =
        context.contentResolver.delete(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), null, null,
        ) > 0

    companion object {
        const val GOOGLE_ACCOUNT_TYPE = "com.google"
        val PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    }
}
