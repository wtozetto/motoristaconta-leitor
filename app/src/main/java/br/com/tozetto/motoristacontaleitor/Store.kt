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
