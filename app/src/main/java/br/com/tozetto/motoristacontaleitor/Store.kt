package br.com.tozetto.motoristacontaleitor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("leitor", Context.MODE_PRIVATE)

    fun endpoint(c: Context) = prefs(c).getString("endpoint", "https://motoristacont.vercel.app/api/lancamentos/automatico") ?: ""
    fun token(c: Context) = prefs(c).getString("token", "") ?: ""
    fun observacao(c: Context) = prefs(c).getBoolean("observacao", true)
    fun salvarConfig(c: Context, endpoint: String, token: String, observacao: Boolean) {
        prefs(c).edit().putString("endpoint", endpoint).putString("token", token).putBoolean("observacao", observacao).apply()
    }

    // --- Vale a corrida? (config + histórico local, nada sai do aparelho) ---
    fun valeConfig(c: Context): ValeCorrida.Config {
        val p = prefs(c)
        fun d(k: String, padrao: Double) = p.getString(k, null)?.toDoubleOrNull() ?: padrao
        val base = ValeCorrida.Config()
        return ValeCorrida.Config(
            variavelKm = d("vc_variavel_km", base.variavelKm),
            reservaKm = d("vc_reserva_km", base.reservaKm),
            fixoMes = d("vc_fixo_mes", base.fixoMes),
            kmMes = d("vc_km_mes", base.kmMes),
            metaHora = d("vc_meta_hora", base.metaHora),
            metaKm = d("vc_meta_km", base.metaKm)
        )
    }

    fun salvarValeConfig(c: Context, cfg: ValeCorrida.Config) {
        prefs(c).edit()
            .putString("vc_variavel_km", cfg.variavelKm.toString())
            .putString("vc_reserva_km", cfg.reservaKm.toString())
            .putString("vc_fixo_mes", cfg.fixoMes.toString())
            .putString("vc_km_mes", cfg.kmMes.toString())
            .putString("vc_meta_hora", cfg.metaHora.toString())
            .putString("vc_meta_km", cfg.metaKm.toString())
            .apply()
    }

    fun valeAtivo(c: Context) = prefs(c).getBoolean("vc_ativo", true)
    fun valeOverlay(c: Context) = prefs(c).getBoolean("vc_overlay", true)
    fun salvarValeOpcoes(c: Context, ativo: Boolean, overlay: Boolean) {
        prefs(c).edit().putBoolean("vc_ativo", ativo).putBoolean("vc_overlay", overlay).apply()
    }

    fun analises(c: Context): JSONArray =
        try { JSONArray(prefs(c).getString("analises", "[]")) } catch (e: Throwable) { JSONArray() }

    /** Retorna false se já existe análise igual nos últimos 2 minutos (dedupe). */
    fun adicionarAnalise(c: Context, r: JSONObject): Boolean {
        val arr = analises(c)
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).optString("hash_deduplicacao") == r.optString("hash_deduplicacao")) return false
        }
        val novo = JSONArray(); novo.put(r)
        for (i in 0 until minOf(arr.length(), 199)) novo.put(arr.getJSONObject(i))
        prefs(c).edit().putString("analises", novo.toString()).apply()
        return true
    }

    fun registros(c: Context): JSONArray =
        try { JSONArray(prefs(c).getString("registros", "[]")) } catch (e: Throwable) { JSONArray() }

    fun adicionar(c: Context, r: JSONObject) {
        val arr = registros(c)
        // deduplicação local por hash
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).optString("hash_deduplicacao") == r.optString("hash_deduplicacao")) return
        }
        val novo = JSONArray()
        novo.put(r)
        for (i in 0 until minOf(arr.length(), 299)) novo.put(arr.getJSONObject(i))
        prefs(c).edit().putString("registros", novo.toString()).apply()
    }

    fun atualizarStatus(c: Context, hash: String, status: String) {
        val arr = registros(c)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("hash_deduplicacao") == hash) o.put("status", status)
        }
        prefs(c).edit().putString("registros", arr.toString()).apply()
    }

    fun hash(pacote: String, texto: String, quando: Long): String {
        val minuto = quando / 60000
        val bytes = MessageDigest.getInstance("SHA-256").digest("$pacote|$texto|$minuto".toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun iso(quando: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        f.timeZone = TimeZone.getDefault()
        return f.format(Date(quando))
    }

    /** Envia registros pendentes (status=fila). Retorna quantos foram enviados. */
    fun enviarPendentes(c: Context): Int {
        if (observacao(c)) return 0
        val ep = endpoint(c); val tk = token(c)
        if (ep.isBlank() || tk.isBlank()) return 0
        var enviados = 0
        val arr = registros(c)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("status") != "fila") continue
            try {
                val conn = URL(ep).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer $tk")
                conn.doOutput = true
                conn.connectTimeout = 10000; conn.readTimeout = 10000
                val corpo = JSONObject()
                    .put("aplicativo", o.optString("aplicativo"))
                    .put("valor", o.optDouble("valor"))
                    .put("data_hora", o.optString("data_hora"))
                    .put("texto_original", o.optString("texto_original"))
                    .put("hash_deduplicacao", o.optString("hash_deduplicacao"))
                conn.outputStream.use { it.write(corpo.toString().toByteArray()) }
                val code = conn.responseCode
                if (code in 200..299) { atualizarStatus(c, o.optString("hash_deduplicacao"), "enviado"); enviados++ }
            } catch (e: Throwable) { /* fica na fila */ }
        }
        return enviados
    }
}
