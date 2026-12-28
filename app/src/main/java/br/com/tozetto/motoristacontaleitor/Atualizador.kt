package br.com.tozetto.motoristacontaleitor

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Atualizador {
    const val MANIFESTO_URL =
        "https://raw.githubusercontent.com/wtozetto/motoristaconta-leitor/main/version.json"

    private fun versaoAtual(a: Activity): Long {
        val info = a.packageManager.getPackageInfo(a.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    @Volatile private var verificando = false
    @Volatile private var dialogoAberto = false

    /** manual=true mostra retorno mesmo sem atualização/erro. Chamado em toda abertura (onCreate/onResume), sem throttle. */
    
    fun verificar(a: Activity, manual: Boolean, status: (String) -> Unit) {
        if (verificando || dialogoAberto) return
        verificando = true
        if (manual) status("Verificando atualização…")
        Thread {
            try {
                // Cache-buster: o CDN do raw.githubusercontent serve max-age=300 e
                // ignora o no-cache do cliente; sem o parâmetro único, uma versão
                // recém-publicada pode ficar invisível por até 5 minutos.
                val conn = URL("$MANIFESTO_URL?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 10000
                conn.useCaches = false
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.setRequestProperty("Pragma", "no-cache")
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val codigo = json.optLong("versionCode", 0)
                val nome = json.optString("versionName", "")
                val apkUrl = json.optString("apkUrl", "")
                val notas = json.optString("notas", "")
                verificando = false
                a.runOnUiThread { try {
                    if (a.isFinishing || a.isDestroyed) { dialogoAberto=false; return@runOnUiThread }
                    if (codigo > versaoAtual(a) && apkUrl.isNotBlank()) {
                        dialogoAberto = true
                        AlertDialog.Builder(a)
                            .setTitle("Atualização disponível: v$nome")
                            .setMessage(if (notas.isBlank()) "Uma nova versão do MotoristaConta Leitor está disponível." else notas)
                            .setPositiveButton("Atualizar") { _, _ -> baixarEInstalar(a, apkUrl, status) }
                            .setNegativeButton("Depois") { _, _ -> dialogoAberto = false }
                            .setOnDismissListener { dialogoAberto = false }
                            .show()
                    } else if (manual) {
                        status("Você já está na versão mais recente.")
                    }
                    } catch (e: Throwable) { dialogoAberto=false }
                }
            } catch (e: Throwable) {
                verificando = false
                if (manual) a.runOnUiThread {
                    status("Não foi possível verificar atualização (${e.message}). O canal de atualização pode ainda não estar publicado.")
                }
            }
        }.start()
    }

    private fun baixarEInstalar(a: Activity, apkUrl: String, status: (String) -> Unit) {
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(a)
                .setTitle("Permitir instalação")
                .setMessage("Para atualizar, permita que o MotoristaConta Leitor instale apps desconhecidos. Depois volte e toque em Atualizar de novo.")
                .setPositiveButton("Abrir permissão") { _, _ ->
                    a.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}"))
                    )
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        status("Baixando atualização… 0%")
        Thread {
            try {
                val destino = File(a.cacheDir, "motoristaconta-leitor-update.apk")
                val conn = URL(apkUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15000; conn.readTimeout = 30000
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                var baixado = 0L
                conn.inputStream.use { entrada ->
                    destino.outputStream().use { saida ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = entrada.read(buffer)
                            if (n < 0) break
                            saida.write(buffer, 0, n)
                            baixado += n
                            if (total > 0) {
                                val pct = (baixado * 100 / total).toInt()
                                a.runOnUiThread { status("Baixando atualização… $pct%") }
                            }
                        }
                    }
                }
                a.runOnUiThread {
                    status("Download concluído. Abrindo instalador…")
                    val uri = Uri.parse("content://${a.packageName}.fileprovider/${destino.name}")
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    a.startActivity(intent)
                }
            } catch (e: Throwable) {
                a.runOnUiThread { status("Falha ao baixar atualização: ${e.message}") }
            }
        }.start()
    }
}
