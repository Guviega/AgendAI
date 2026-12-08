package com.agendai.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.agendai.app.R
import com.agendai.app.VoiceCaptureActivity
import com.agendai.app.data.EventFormatter
import com.agendai.app.data.HistoryItem
import com.agendai.app.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Widget da tela inicial: um toque abre o reconhecimento de voz e o evento vai direto
 * para o Google Agenda. No tamanho maior mostra também o último evento adicionado.
 */
class AgendAIWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val last = Settings(context).history().firstOrNull()
        provideContent {
            GlanceTheme { WidgetContent(last) }
        }
    }

    companion object {
        private val SMALL = DpSize(48.dp, 48.dp)
        private val WIDE = DpSize(180.dp, 48.dp)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun refresh(context: Context) {
            val app = context.applicationContext
            scope.launch { AgendAIWidget().updateAll(app) }
        }
    }
}

@Composable
private fun WidgetContent(last: HistoryItem?) {
    val context = LocalContext.current
    val wide = LocalSize.current.width >= 180.dp
    val open = actionStartActivity(VoiceCaptureActivity.intent(context))

    Box(
        GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(24.dp)
            .clickable(open)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxSize()) {
            Image(
                provider = ImageProvider(R.drawable.ic_mic),
                contentDescription = context.getString(R.string.widget_action),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
                modifier = GlanceModifier
                    .size(44.dp)
                    .background(GlanceTheme.colors.primary)
                    .cornerRadius(22.dp)
                    .padding(10.dp)
                    .clickable(open),
            )
            if (wide) {
                Spacer(GlanceModifier.width(12.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Text(
                        text = context.getString(R.string.widget_action),
                        style = TextStyle(color = GlanceTheme.colors.onSurface, fontWeight = FontWeight.Medium, fontSize = 15.sp),
                        maxLines = 1,
                    )
                    val subtitle = last?.let {
                        "${it.title} · ${EventFormatter.whenText(it.startMillis, it.allDay)}"
                    } ?: context.getString(R.string.widget_hint)
                    Text(
                        text = subtitle,
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

class AgendAIWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AgendAIWidget()
}
