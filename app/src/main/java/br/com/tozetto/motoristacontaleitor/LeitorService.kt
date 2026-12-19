package br.com.tozetto.motoristacontaleitor

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject

class LeitorService : NotificationListenerService() {

    companion object {
        val PACOTES = mapOf("com.ubercab.driver" to "uber", "com.taxis99.driver" to "99")
        val PALAVRAS_GANHO = listOf(
            "ganhou", "corrida concluída", "corrida concluida", "valor da corrida",
            "você recebeu", "voce recebeu", "ganhos", "pagamento recebido", "corrida finalizada"
        )
        val IGNORAR = listOf("nova corrida", "avaliação", "avaliacao", "promoção", "promocao", "lembrete")
        val REGEX_VALOR = Regex("""R\$\s*([\d.]+,\d{2})""")

        /** Mesmo parser/fila das notificações reais. Teste nunca é enviado. */
        fun processar(context: Context, pacote: String, app: String, completo: String, quando: Long, teste: Boolean = false): JSONObject? {
            val baixo = completo.lowercase()
            val m = REGEX_VALOR.find(completo)
            val valor = m?.groupValues?.get(1)?.replace(".", "")?.replace(",", ".")?.toDoubleOrNull() ?: 0.0
            val pareceGanho = m != null && valor > 0 && valor <= 1000 &&
                PALAVRAS_GANHO.any { baixo.contains(it) } && IGNORAR.none { baixo.contains(it) }
            val observacao = Store.observacao(context)
            if (!teste && !observacao && !pareceGanho) return null
            val registro = JSONObject()
                .put("aplicativo", app)
                .put("valor", if (pareceGanho) valor else 0.0)
                .put("valor_detectado", valor)
                .put("parece_ganho", pareceGanho)
                .put("teste", teste)
                .put("data_hora", Store.iso(quando))
                .put("texto_original", completo)
                .put("hash_deduplicacao", Store.hash(if (teste) "$pacote-teste-$quando" else pacote, completo, quando))
                .put("status", if (teste) "teste" else if (observacao) "observacao" else "fila")
            Store.adicionar(context, registro)
            if (!teste && !observacao) Thread { Store.enviarPendentes(context) }.start()
            return registro
        }

        fun simular(context: Context): JSONObject? = processar(
            context, "com.taxis99.driver", "99",
            "Corrida concluída · Você ganhou R$ 23,50",
            System.currentTimeMillis(), teste = true
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = PACOTES[sbn.packageName] ?: return
        val extras = sbn.notification.extras
        val partes = listOf(
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        ).mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
        if (partes.isEmpty()) return
        processar(this, sbn.packageName, app, partes.joinToString(" · "), sbn.postTime)
    }
}
