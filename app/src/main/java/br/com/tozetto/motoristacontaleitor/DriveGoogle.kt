package br.com.tozetto.motoristacontaleitor

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.webkit.WebView
import android.widget.Toast
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sincronização com o Drive sem popup de login no WebView.
 *
 * O site (motoristacont.vercel.app) usa GIS initTokenClient com os escopos
 * openid + userinfo.email/profile + drive.file e guarda o token em
 * sessionStorage['motoristaconta.driveToken.<googleId>'] = {accessToken, expiresAt}.
 * Dentro do WebView esse popup pede e-mail/senha de novo.
 *
 * Aqui obtemos o MESMO tipo de access token nativamente via
 * AuthorizationClient (conta Google do aparelho, consentimento uma única vez)
 * e injetamos no sessionStorage no formato exato que o site lê; ao recarregar,
 * o sync inicial usa o token guardado e não abre popup.
 */
object DriveGoogle {
    const val REQUEST_CODE = 7101
    private const val PREFS = "drive_google"
    private var tentando = false
    private var falhouNestaSessao = false

    private val ESCOPOS = listOf(
        Scope("https://www.googleapis.com/auth/drive.file"),
        Scope("https://www.googleapis.com/auth/userinfo.email"),
        Scope("https://www.googleapis.com/auth/userinfo.profile"),
        Scope("openid")
    )

    /** Token em cache ainda válido? Injeta direto, sem UI. */
    fun injetarCacheSeValido(activity: Activity, web: WebView): Boolean {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val token = prefs.getString("accessToken", null) ?: return false
        val expiresAt = prefs.getLong("expiresAt", 0)
        if (expiresAt <= System.currentTimeMillis() + 60_000) return false
        injetar(activity, web, token, expiresAt, recarregar = false)
        return true
    }

    /**
     * Autoriza o Drive nativamente. [forcar] = clique explícito do usuário
     * (Reconectar/Sincronizar): ignora a trava de falha da sessão.
     */
    fun autorizar(activity: Activity, web: WebView, forcar: Boolean = false) {
        try {
        if (activity.isFinishing || activity.isDestroyed) return
        if (tentando) return
        if (falhouNestaSessao && !forcar) return
        if (injetarCacheSeValido(activity, web)) return
        // v1.8: autorização nativa só em ação explícita do usuário.
        // Na abertura apenas injetamos cache; nunca derrubar/abrir UI sozinho.
        if (!forcar) return
        tentando = true
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val email = prefs.getString("email", null)
        val builder = AuthorizationRequest.builder().setRequestedScopes(ESCOPOS)
        if (!email.isNullOrBlank()) {
            try { builder.setAccount(Account(email, "com.google")) } catch (e: Throwable) {}
        }
        try {
            Identity.getAuthorizationClient(activity).authorize(builder.build())
                .addOnSuccessListener { resultado -> try { tratar(activity, web, resultado) } catch (e: Throwable) { tentando=false; falhouNestaSessao=true } }
                .addOnFailureListener {
                  try {
                    tentando = false
                    falhouNestaSessao = true
                    if (forcar) Toast.makeText(
                        activity,
                        "Não foi possível conectar ao Drive. Tente de novo.",
                        Toast.LENGTH_LONG
                    ).show()
                  } catch (e: Throwable) { tentando=false; falhouNestaSessao=true }
                }
        } catch (e: Throwable) {
            tentando = false
            falhouNestaSessao = true
        }
        } catch (e: Throwable) { tentando = false; falhouNestaSessao = true }
    }

    private fun tratar(activity: Activity, web: WebView, resultado: AuthorizationResult) {
        try {
            if (resultado.hasResolution()) {
                val pending = resultado.pendingIntent
                if (pending != null) {
                    // Tela nativa de consentimento/escolha de conta (uma vez)
                    activity.startIntentSenderForResult(
                        pending.intentSender, REQUEST_CODE, null, 0, 0, 0
                    )
                    return // tentando continua true até onActivityResult
                }
                tentando = false
                falhouNestaSessao = true
                return
            }
            val token = resultado.accessToken
            tentando = false
            if (token.isNullOrBlank()) {
                falhouNestaSessao = true
                return
            }
            guardarEInjetar(activity, web, token)
        } catch (e: IntentSender.SendIntentException) {
            tentando = false
            falhouNestaSessao = true
        } catch (e: Throwable) {
            tentando = false
            falhouNestaSessao = true
        }
    }

    /** Chamado pelo MainActivity.onActivityResult. */
    fun tratarResultado(activity: Activity, web: WebView, data: Intent?) {
        tentando = false
        if (data == null) { falhouNestaSessao = true; return }
        try {
            val resultado = Identity.getAuthorizationClient(activity)
                .getAuthorizationResultFromIntent(data)
            val token = resultado.accessToken
            if (token.isNullOrBlank()) {
                falhouNestaSessao = true
                Toast.makeText(activity, "Conexão com o Drive não concluída.", Toast.LENGTH_LONG).show()
                return
            }
            guardarEInjetar(activity, web, token)
        } catch (e: Throwable) {
            falhouNestaSessao = true
            Toast.makeText(activity, "Conexão com o Drive não concluída.", Toast.LENGTH_LONG).show()
        }
    }

    private fun guardarEInjetar(activity: Activity, web: WebView, token: String) {
        // Valida o token e descobre googleId/e-mail (mesmo userinfo do site)
        Thread {
            var sub: String? = null
            var email: String? = null
            try {
                val c = URL("https://www.googleapis.com/oauth2/v3/userinfo")
                    .openConnection() as HttpURLConnection
                c.setRequestProperty("Authorization", "Bearer $token")
                c.connectTimeout = 15000; c.readTimeout = 15000
                if (c.responseCode in 200..299) {
                    val json = JSONObject(c.inputStream.bufferedReader().readText())
                    sub = json.optString("sub").ifBlank { null }
                    email = json.optString("email").ifBlank { null }
                }
            } catch (e: Throwable) { /* segue sem sub; JS usa a sessão do site */ }
            val expiresAt = System.currentTimeMillis() + 55 * 60 * 1000L
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit()
                .putString("accessToken", token)
                .putLong("expiresAt", expiresAt)
                .apply {
                    if (sub != null) putString("googleId", sub)
                    if (email != null) putString("email", email)
                }
                .apply()
            falhouNestaSessao = false
            activity.runOnUiThread {
                injetar(activity, web, token, expiresAt, recarregar = true, googleId = sub)
                Toast.makeText(activity, "Drive conectado. Sincronizando…", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun injetar(
        activity: Activity, web: WebView, token: String, expiresAt: Long,
        recarregar: Boolean, googleId: String? = null
    ) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val gid = googleId ?: prefs.getString("googleId", null)
        val valor = JSONObject().put("accessToken", token).put("expiresAt", expiresAt).toString()
        val js = """
        (function(){
          try {
            var gid = ${if (gid != null) JSONObject.quote(gid) else "null"};
            if (!gid) {
              var s = JSON.parse(localStorage.getItem('motoristaconta.session') || 'null');
              if (s && s.googleId) gid = s.googleId;
            }
            if (gid) sessionStorage.setItem('motoristaconta.driveToken.' + gid, ${JSONObject.quote(valor)});
          } catch(e) {}
        })();
        """.trimIndent()
        web.evaluateJavascript(js) {
            if (recarregar) web.reload()
        }
    }

    /** Registra a sessão do site (googleId/e-mail) para mirar a conta certa. */
    fun registrarSessao(activity: Activity, googleId: String?, email: String?) {
      try {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().apply {
            if (!googleId.isNullOrBlank()) putString("googleId", googleId)
            if (!email.isNullOrBlank()) putString("email", email)
        }.apply()
      } catch (e: Throwable) {}
    }
}
