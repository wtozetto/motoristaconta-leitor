package br.com.tozetto.motoristacontaleitor

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.webkit.WebView
import android.widget.Toast
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sincronização com o Drive sem popup de login no WebView.
 *
 * O site usa GIS initTokenClient (drive.file + userinfo) e guarda o token em
 * sessionStorage['motoristaconta.driveToken.<googleId>'] = {accessToken, expiresAt}.
 * Aqui obtemos o token nativamente via AuthorizationClient (conta Google do
 * aparelho), injetamos no sessionStorage e disparamos o clique de sincronizar
 * do próprio site (com bypass do interceptador).
 *
 * v1.9: botão nunca morto — clique explícito sempre dá retorno na tela;
 * com token em cache, injeta E dispara o sync do site (antes só injetava e
 * retornava, sem nada acontecer); qualquer falha mostra o erro e cai para o
 * fluxo do site (popup GIS no WebView) em vez de engolir o clique.
 */
object DriveGoogle {
    const val REQUEST_CODE = 7101
    private const val PREFS = "drive_google"
    private var tentando = false
    private var tentandoDesde = 0L
    private var falhouNestaSessao = false
    @Volatile private var permitirPopupAte = 0L

    private val ESCOPOS = listOf(
        Scope("https://www.googleapis.com/auth/drive.file"),
        Scope("https://www.googleapis.com/auth/userinfo.email"),
        Scope("https://www.googleapis.com/auth/userinfo.profile")
    )

    fun popupPermitido(): Boolean = System.currentTimeMillis() < permitirPopupAte

    private fun avisar(activity: Activity, msg: String, longo: Boolean = true) {
        try {
            activity.runOnUiThread {
                try {
                    Toast.makeText(activity, msg,
                        if (longo) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
                } catch (e: Throwable) {}
            }
        } catch (e: Throwable) {}
    }

    private fun detalhe(e: Throwable?): String {
        if (e == null) return "erro desconhecido"
        val codigo = (e as? ApiException)?.statusCode
        val base = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        return if (codigo != null) "$base (código $codigo)" else base
    }

    /** Token em cache ainda válido? Injeta direto, sem UI. */
    fun injetarCacheSeValido(activity: Activity, web: WebView): Boolean {
        return try {
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val token = prefs.getString("accessToken", null) ?: return false
            val expiresAt = prefs.getLong("expiresAt", 0)
            if (expiresAt <= System.currentTimeMillis() + 60_000) return false
            injetar(activity, web, token, expiresAt)
            true
        } catch (e: Throwable) { false }
    }

    /**
     * [forcar] = clique explícito (Sincronizar/Reconectar): sempre feedback,
     * sempre dispara o sync do site ou o fallback. Sem forcar (automático),
     * só injeta cache — nunca abre UI sozinho (lição da v1.7).
     */
    fun autorizar(activity: Activity, web: WebView, forcar: Boolean = false) {
        try {
            if (activity.isFinishing || activity.isDestroyed) return
            if (!forcar) { injetarCacheSeValido(activity, web); return }

            avisar(activity, "Conectando ao Drive…", longo = false)

            if (tentando && System.currentTimeMillis() - tentandoDesde < 90_000) {
                avisar(activity, "Já estou conectando ao Drive, aguarda um instante.")
                return
            }
            tentando = false // destrava tentativa anterior abandonada

            if (injetarCacheSeValido(activity, web)) {
                avisar(activity, "Drive conectado. Sincronizando…", longo = false)
                dispararSyncDoSite(activity, web)
                return
            }
            pedirAutorizacao(activity, web, comConta = true)
        } catch (e: Throwable) {
            tentando = false
            falhouNestaSessao = true
            avisar(activity, "Falha no Drive: ${detalhe(e)}. Abrindo o fluxo do site…")
            fallbackSite(activity, web)
        }
    }

    private fun pedirAutorizacao(activity: Activity, web: WebView, comConta: Boolean) {
        tentando = true
        tentandoDesde = System.currentTimeMillis()
        val builder = AuthorizationRequest.builder().setRequestedScopes(ESCOPOS)
        if (comConta) {
            val email = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("email", null)
            if (!email.isNullOrBlank()) {
                try { builder.setAccount(Account(email, "com.google")) } catch (e: Throwable) {}
            }
        }
        try {
            Identity.getAuthorizationClient(activity).authorize(builder.build())
                .addOnSuccessListener { resultado ->
                    try { tratar(activity, web, resultado) }
                    catch (e: Throwable) { falhar(activity, web, e) }
                }
                .addOnFailureListener { e ->
                    // Conta fixada pode ser o problema: tenta uma vez sem fixar.
                    if (comConta) {
                        tentando = false
                        pedirAutorizacao(activity, web, comConta = false)
                    } else falhar(activity, web, e)
                }
        } catch (e: Throwable) {
            if (comConta) { tentando = false; pedirAutorizacao(activity, web, comConta = false) }
            else falhar(activity, web, e)
        }
    }

    private fun falhar(activity: Activity, web: WebView, e: Throwable?) {
        tentando = false
        falhouNestaSessao = true
        avisar(activity, "Não conectou ao Drive pelo app: ${detalhe(e)}. Tentando pelo site…")
        fallbackSite(activity, web)
    }

    private fun tratar(activity: Activity, web: WebView, resultado: AuthorizationResult) {
        if (resultado.hasResolution()) {
            val pending = resultado.pendingIntent
            if (pending != null) {
                tentandoDesde = System.currentTimeMillis()
                activity.startIntentSenderForResult(
                    pending.intentSender, REQUEST_CODE, null, 0, 0, 0)
                return // tentando continua até onActivityResult
            }
            falhar(activity, web, RuntimeException("autorização sem tela de consentimento"))
            return
        }
        tentando = false
        val token = resultado.accessToken
        if (token.isNullOrBlank()) {
            falhar(activity, web, RuntimeException("Google não devolveu o token do Drive"))
            return
        }
        guardarEInjetar(activity, web, token)
    }

    /** Chamado pelo MainActivity.onActivityResult. */
    fun tratarResultado(activity: Activity, web: WebView, resultCode: Int, data: Intent?) {
        tentando = false
        if (resultCode != Activity.RESULT_OK) {
            falhouNestaSessao = true
            avisar(activity, "Conexão com o Drive cancelada. Toque em sincronizar para tentar de novo.")
            return
        }
        if (data == null) {
            falhar(activity, web, RuntimeException("retorno vazio da autorização"))
            return
        }
        try {
            val resultado = Identity.getAuthorizationClient(activity)
                .getAuthorizationResultFromIntent(data)
            val token = resultado.accessToken
            if (token.isNullOrBlank()) {
                falhar(activity, web, RuntimeException("Google não devolveu o token do Drive"))
                return
            }
            guardarEInjetar(activity, web, token)
        } catch (e: Throwable) {
            falhar(activity, web, e)
        }
    }

    private fun guardarEInjetar(activity: Activity, web: WebView, token: String) {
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
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("accessToken", token)
                .putLong("expiresAt", expiresAt)
                .apply {
                    if (sub != null) putString("googleId", sub)
                    if (email != null) putString("email", email)
                }
                .apply()
            falhouNestaSessao = false
            activity.runOnUiThread {
                try {
                    injetar(activity, web, token, expiresAt, googleId = sub)
                    avisar(activity, "Drive conectado. Sincronizando…", longo = false)
                    dispararSyncDoSite(activity, web)
                } catch (e: Throwable) {
                    avisar(activity, "Drive conectado, mas não disparei o sync: ${detalhe(e)}")
                }
            }
        }.start()
    }

    private fun injetar(
        activity: Activity, web: WebView, token: String, expiresAt: Long,
        googleId: String? = null
    ) {
        val gid = googleId ?: activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("googleId", null)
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
            return gid ? 'ok' : 'sem-sessao';
          } catch(e) { return 'erro'; }
        })();
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    /**
     * Clica no botão de sincronizar do próprio site, com bypass do
     * interceptador, para o handler do site rodar (com o token já injetado,
     * ele sincroniza sem popup; sem token, abre o fluxo GIS do site).
     */
    fun dispararSyncDoSite(activity: Activity, web: WebView) {
        val js = """
        (function(){
          try {
            window.__mcDriveBypassAte = Date.now() + 8000;
            var els = document.querySelectorAll('button, a, [role="button"]');
            var melhor = null;
            for (var i = 0; i < els.length; i++) {
              var t = ((els[i].innerText || els[i].textContent || '') + ' ' +
                       (els[i].getAttribute && (els[i].getAttribute('aria-label') || '') || ''))
                      .toLowerCase().trim();
              if (t.length > 80) continue;
              if (/(reconectar drive|sincronizar|sincronizacao|conectar.*drive|drive.*conectar)/.test(t)) {
                if (!melhor || t.length < melhor.t.length) melhor = {el: els[i], t: t};
              }
            }
            if (melhor) { melhor.el.click(); return 'clicado'; }
            return 'nao-achou';
          } catch(e) { return 'erro'; }
        })();
        """.trimIndent()
        try {
            web.evaluateJavascript(js) { resultado ->
                if (resultado == null || !resultado.contains("clicado")) {
                    // Botão não está nesta tela: recarrega para o sync inicial
                    // do site usar o token injetado.
                    try { web.reload() } catch (e: Throwable) {}
                }
            }
        } catch (e: Throwable) {
            avisar(activity, "Não consegui disparar a sincronização: ${detalhe(e)}")
        }
    }

    /** Fluxo do site (popup GIS) como alternativa — nunca botão morto. */
    private fun fallbackSite(activity: Activity, web: WebView) {
        permitirPopupAte = System.currentTimeMillis() + 180_000
        activity.runOnUiThread {
            try { dispararSyncDoSite(activity, web) } catch (e: Throwable) {
                avisar(activity, "Sincronização indisponível agora: ${detalhe(e)}")
            }
        }
    }

    /** Registra a sessão do site (googleId/e-mail) para mirar a conta certa. */
    fun registrarSessao(activity: Activity, googleId: String?, email: String?) {
        try {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
                if (!googleId.isNullOrBlank()) putString("googleId", googleId)
                if (!email.isNullOrBlank()) putString("email", email)
            }.apply()
        } catch (e: Throwable) {}
    }
}
