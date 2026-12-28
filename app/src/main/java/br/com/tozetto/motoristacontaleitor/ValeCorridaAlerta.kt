package br.com.tozetto.motoristacontaleitor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

/** Exibição imediata do veredito: notificação própria + overlay opcional. */
object ValeCorridaAlerta {
    private const val CANAL = "vale-corrida"
    private var overlayView: TextView? = null
    private val handler = Handler(Looper.getMainLooper())

    fun corFundo(cor: ValeCorrida.Cor): Int = when (cor) {
        ValeCorrida.Cor.VERDE -> Color.rgb(22, 163, 74)
        ValeCorrida.Cor.AMARELO -> Color.rgb(202, 138, 4)
        ValeCorrida.Cor.VERMELHO -> Color.rgb(220, 38, 38)
        ValeCorrida.Cor.PARCIAL -> Color.rgb(75, 85, 99)
    }

    /** Analisa, grava no histórico local e exibe. Retorna a análise ou null (duplicada). */
    fun processarOferta(
        context: Context, app: String, texto: String,
        oferta: ValeCorrida.Oferta, quando: Long, teste: Boolean = false
    ): ValeCorrida.Analise? {
        val analise = ValeCorrida.analisar(oferta, Store.valeConfig(context))
        val registro = JSONObject()
            .put("aplicativo", app)
            .put("valor", oferta.valor)
            .put("km_ate_passageiro", oferta.kmAtePassageiro ?: JSONObject.NULL)
            .put("km_corrida", oferta.kmCorrida ?: JSONObject.NULL)
            .put("minutos", oferta.minutos ?: JSONObject.NULL)
            .put("dinamica", oferta.dinamica)
            .put("veredito", analise.cor.name)
            .put("lucro", analise.lucro ?: JSONObject.NULL)
            .put("por_km", analise.porKm ?: JSONObject.NULL)
            .put("por_hora", analise.porHora ?: JSONObject.NULL)
            .put("valor_minimo", analise.valorMinimo ?: JSONObject.NULL)
            .put("faltando", analise.faltando.joinToString(","))
            .put("teste", teste)
            .put("data_hora", Store.iso(quando))
            .put("texto_original", texto)
            .put("hash_deduplicacao", Store.hash("vale-$app", texto, quando))
        if (!teste && !Store.adicionarAnalise(context, registro)) return null
        if (teste) Store.adicionarAnalise(context, registro)
        notificar(context, app, analise)
        if (Store.valeOverlay(context)) mostrarOverlay(context, analise)
        return analise
    }

    private fun notificar(context: Context, app: String, a: ValeCorrida.Analise) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = context.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(CANAL) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(CANAL, "Vale a corrida?", NotificationManager.IMPORTANCE_HIGH).apply {
                            description = "Veredito automático das corridas Uber/99"
                        }
                    )
                }
            }
            val abrir = PendingIntent.getActivity(
                context, 7,
                Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACAO_CONFIG
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val detalhe = buildString {
                append(ValeCorrida.resumo(a))
                a.oferta.kmTotal?.let { append("\n${"%.1f".format(it)} km no total") }
                a.oferta.minutos?.let { append(" · ${it.toInt()} min") }
                a.custoTotal?.let { append(" · custo ${ValeCorrida.brl(it)} (variável+reserva+fixo)") }
                if (a.oferta.dinamica) append(" · dinâmica")
            }
            val n = NotificationCompat.Builder(context, CANAL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("${a.emoji} ${a.titulo} — ${if (app == "uber") "Uber" else "99"} ${ValeCorrida.brl(a.oferta.valor)}")
                .setContentText(ValeCorrida.resumo(a))
                .setStyle(NotificationCompat.BigTextStyle().bigText(detalhe))
                .setColor(corFundo(a.cor))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setAutoCancel(true)
                .setTimeoutAfter(60_000)
                .setContentIntent(abrir)
                .build()
            NotificationManagerCompat.from(context).notify(7100, n)
        } catch (e: Throwable) { /* sem permissão de notificação: overlay/histórico seguem */ }
    }

    /** Faixa flutuante no topo por 12s, sem bloquear a tela da Uber/99. Toque dispensa. */
    private fun mostrarOverlay(context: Context, a: ValeCorrida.Analise) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) return
        handler.post {
            try {
                removerOverlay(context)
                val wm = context.getSystemService(WindowManager::class.java)
                val densidade = context.resources.displayMetrics.density
                val tv = TextView(context).apply {
                    text = ValeCorrida.resumo(a)
                    textSize = 17f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(corFundo(a.cor))
                    setPadding((14 * densidade).toInt(), (10 * densidade).toInt(), (14 * densidade).toInt(), (10 * densidade).toInt())
                    gravity = Gravity.CENTER
                    setOnClickListener { removerOverlay(context) }
                }
                val tipo = if (Build.VERSION.SDK_INT >= 26)
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    tipo,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply { gravity = Gravity.TOP }
                wm.addView(tv, lp)
                overlayView = tv
                handler.postDelayed({ removerOverlay(context) }, 12_000)
            } catch (e: Throwable) { /* overlay é opcional */ }
        }
    }

    private fun removerOverlay(context: Context) {
        val v = overlayView ?: return
        overlayView = null
        try { context.getSystemService(WindowManager::class.java).removeView(v) } catch (e: Throwable) {}
    }
}
