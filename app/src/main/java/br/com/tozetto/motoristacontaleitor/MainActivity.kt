package br.com.tozetto.motoristacontaleitor

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad)
        }
        fun lp() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        root.addView(TextView(this).apply { text = "MotoristaConta — Leitor Uber/99"; textSize = 20f }, lp())
        root.addView(TextView(this).apply {
            text = "Lê só as notificações da Uber Driver e da 99 Motorista e registra os ganhos das corridas."
        }, lp())

        val btnPermissao = Button(this).apply { text = "Abrir permissão de notificações" }
        btnPermissao.setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        root.addView(btnPermissao, lp())

        root.addView(TextView(this).apply { text = "Endpoint do MotoristaConta" }, lp())
        val campoEndpoint = EditText(this).apply { setText(Store.endpoint(this@MainActivity)) }
        root.addView(campoEndpoint, lp())
        root.addView(TextView(this).apply { text = "Token pessoal" }, lp())
        val campoToken = EditText(this).apply { setText(Store.token(this@MainActivity)); hint = "cole seu token" }
        root.addView(campoToken, lp())

        val chkObs = CheckBox(this).apply {
            text = "Modo observação (só registra, não envia)"
            isChecked = Store.observacao(this@MainActivity)
        }
        root.addView(chkObs, lp())

        val status = TextView(this)
        val btnSalvar = Button(this).apply { text = "Salvar configuração" }
        btnSalvar.setOnClickListener {
            Store.salvarConfig(this, campoEndpoint.text.toString().trim(), campoToken.text.toString().trim(), chkObs.isChecked)
            status.text = "Configuração salva."
            atualizarLista(root, status)
        }
        root.addView(btnSalvar, lp())

        val btnEnviar = Button(this).apply { text = "Enviar pendentes agora" }
        btnEnviar.setOnClickListener {
            Thread {
                val n = Store.enviarPendentes(this)
                runOnUiThread { status.text = "Enviados: $n"; atualizarLista(root, status) }
            }.start()
        }
        root.addView(btnEnviar, lp())

        val btnCompartilhar = Button(this).apply { text = "Compartilhar registros (amostras)" }
        btnCompartilhar.setOnClickListener {
            val arr = Store.registros(this)
            if (arr.length() == 0) {
                status.text = "Nenhum registro ainda."
            } else {
                val sb = StringBuilder("MotoristaConta Leitor — registros (${arr.length()}):\n")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    sb.append("${o.optString("data_hora")} | ${o.optString("aplicativo")} | ganho=${o.optBoolean("parece_ganho")} | R$ ${"%.2f".format(o.optDouble("valor_detectado"))} | ${o.optString("texto_original")}\n")
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Registros MotoristaConta Leitor")
                    putExtra(Intent.EXTRA_TEXT, sb.toString())
                }
                startActivity(Intent.createChooser(intent, "Enviar registros"))
            }
        }
        root.addView(btnCompartilhar, lp())

        val btnSimular = Button(this).apply { text = "Simular corrida (teste)" }
        btnSimular.setOnClickListener {
            val r = LeitorService.simular(this)
            status.text = if (r != null && r.optBoolean("parece_ganho"))
                "Simulação registrada: 99 · R$ 23,50 [teste, não enviado]"
            else "Simulação não reconhecida pelo parser."
            atualizarLista(root, status)
        }
        root.addView(btnSimular, lp())

        val btnAtualizar = Button(this).apply { text = "Verificar atualização" }
        btnAtualizar.setOnClickListener {
            Atualizador.verificar(this, manual = true) { msg -> status.text = msg }
        }
        root.addView(btnAtualizar, lp())
        root.addView(TextView(this).apply { text = "Versão 1.2" }, lp())
        root.addView(status, lp())

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
        atualizarLista(root, status)
        Atualizador.verificar(this, manual = false) { msg -> status.text = msg }
    }

    private var listaView: TextView? = null
    private fun atualizarLista(root: LinearLayout, status: TextView) {
        val arr = Store.registros(this)
        val sb = StringBuilder("\nÚltimos registros (${arr.length()}):\n")
        for (i in 0 until minOf(arr.length(), 30)) {
            val o = arr.getJSONObject(i)
            val marca = if (o.optBoolean("teste")) "teste" else if (o.optBoolean("parece_ganho")) "ganho" else "amostra"
            sb.append("• ${o.optString("data_hora")} ${o.optString("aplicativo")} R$ ${"%.2f".format(o.optDouble("valor_detectado"))} [$marca/${o.optString("status")}]\n  ${o.optString("texto_original")}\n")
        }
        if (listaView == null) {
            listaView = TextView(this)
            root.addView(listaView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        listaView?.text = sb.toString()
    }
}
