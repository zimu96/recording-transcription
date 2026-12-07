package it.zimu96.recordingtranscription

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Widget della schermata iniziale: tre tasti.
 *  - al centro «Registra» (un file, come la scorciatoia);
 *  - a destra «Riunione» (registrazione a parti, per congressi e riunioni);
 *  - a sinistra «Testi» (apre la scheda con le trascrizioni).
 * La registrazione parte con lo stesso percorso delle scorciatoie (AvviaActivity): il widget non registra da sé.
 */
class RegistratoreWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_registratore)
            views.setOnClickPendingIntent(R.id.widget_testi, avvia(context, Intent(context, MainActivity::class.java)
                .setAction(MainActivity.AZIONE_TESTI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), 1))
            views.setOnClickPendingIntent(R.id.widget_registra, avvia(context, Intent(context, AvviaActivity::class.java)
                .setAction("it.zimu96.recordingtranscription.REGISTRA"), 2))
            views.setOnClickPendingIntent(R.id.widget_riunione, avvia(context, Intent(context, AvviaActivity::class.java)
                .setAction(AvviaActivity.REGISTRA_PARTI), 3))
            manager.updateAppWidget(id, views)
        }
    }

    private fun avvia(context: Context, i: Intent, codice: Int): PendingIntent =
        PendingIntent.getActivity(context, codice, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
