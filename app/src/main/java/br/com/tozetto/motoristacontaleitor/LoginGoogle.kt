package br.com.tozetto.motoristacontaleitor

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.webkit.WebView
import android.widget.Toast
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.Executors

/**
 * Login Google nativo: Credential Manager mostra a conta Google do aparelho,
 * o ID token é trocado por sessão no Supabase (signInWithIdToken) e a sessão
 * é injetada no localStorage do site no WebView (formato supabase-js +
 * motoristaconta.session). Se o nativo falhar (ex.: client Android ainda não
 * cadastrado no Google Cloud), cai para o OAuth no navegador do sistema,
 * que também reconhece a conta do aparelho, com retorno por deep link.
 */
object LoginGoogle {
    const val WEB_CLIENT_ID = "875691985968-6fikh4a4u8r8ktgeb7tvrkrkrn8cnkg9.apps.googleusercontent.com"
    const val SUPABASE_URL = "https://gpfzwakuzigwfylqipqb.supabase.co"
    const val SUPABASE_ANON = "sb_publishable_hudaxbvL54igsac6CTJ1Kg_LgtkwPdr"
    const val REDIRECT = "br.com.tozetto.motoristacontaleitor://auth"
    private const val SITE = "https://motoristacont.vercel.app"

    fun entrar(activity: Activity, web: WebView) {
        try {
            val opcao = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(WEB_CLIENT_ID)
                .build()
            val pedido = GetCredentialRequest.Builder().addCredentialOption(opcao).build()
            CredentialManager.create(activity).getCredentialAsync(
                activity, pedido, CancellationSignal(), Executors.newSingleThreadExecutor(),
                object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                    override fun onResult(result: GetCredentialResponse) {
                        try {
                            val cred = GoogleIdTokenCredential.createFrom(result.credential.data)
                            trocarToken(activity, web, cred.idToken)
                        } catch (e: Exception) {
                            activity.runOnUiThread { abrirNavegador(activity) }
                        }
                    }
                    override fun onError(e: GetCredentialException) {
                        activity.runOnUiThread { abrirNavegador(activity) }
                    }
                }
            )
        } catch (e: Exception) {
            abrirNavegador(activity)
        }
    }

    /** OAuth no navegador do sistema (reconhece a conta Google do aparelho). */
    fun abrirNavegador(activity: Activity) {
        val url = "$SUPABASE_URL/auth/v1/authorize?provider=google&redirect_to=" +
            Uri.encode(REDIRECT)
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            Toast.makeText(activity, "Escolha sua conta Google para entrar.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(activity, "Não foi possível abrir o login Google.", Toast.LENGTH_LONG).show()
        }
    }

    private fun trocarToken(activity: Activity, web: WebView, idToken: String) {
        Thread {
            try {
                val corpo = JSONObject().put("provider", "google").put("id_token", idToken)
                val sessao = postJson("$SUPABASE_URL/auth/v1/token?grant_type=id_token", corpo, null)
                injetarSessao(activity, web, sessao)
            } catch (e: Exception) {
                activity.runOnUiThread { abrirNavegador(activity) }
            }
        }.start()
    }

    /** Retorno do OAuth por deep link: fragmento com access_token/refresh_token. */
    fun tratarDeepLink(activity: Activity, web: WebView, uri: Uri?): Boolean {
        if (uri == null || uri.scheme != "br.com.tozetto.motoristacontaleitor") return false
        val frag = uri.fragment ?: return false
        val params = frag.split("&").mapNotNull {
            val p = it.split("=", limit = 2)
            if (p.size == 2) p[0] to Uri.decode(p[1]) else null
        }.toMap()
        val access = params["access_token"] ?: return false
        val refresh = params["refresh_token"] ?: ""
        val expiresIn = params["expires_in"]?.toLongOrNull() ?: 3600
        Thread {
            try {
                val user = getJson("$SUPABASE_URL/auth/v1/user", access)
                val sessao = JSONObject()
                    .put("access_token", access)
                    .put("refresh_token", refresh)
                    .put("expires_in", expiresIn)
                    .put("expires_at", Instant.now().epochSecond + expiresIn)
                    .put("token_type", "bearer")
                    .put("user", user)
                injetarSessao(activity, web, sessao)
            } catch (e: Exception) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "Falha ao concluir o login. Tente de novo.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
        return true
    }

    private fun injetarSessao(activity: Activity, web: WebView, sessao: JSONObject) {
        val user = sessao.optJSONObject("user") ?: JSONObject()
        val meta = user.optJSONObject("user_metadata") ?: JSONObject()
        var sub = user.optString("id")
        val identities = user.optJSONArray("identities")
        if (identities != null) for (i in 0 until identities.length()) {
            val idn = identities.optJSONObject(i) ?: continue
            if (idn.optString("provider") == "google") {
                sub = idn.optJSONObject("identity_data")?.optString("sub") ?: sub
            }
        }
        var role = "driver"; var blocked = false
        try {
            val perfil = getJsonArray(
                "$SUPABASE_URL/rest/v1/profiles?select=role,access_blocked&id=eq.${user.optString("id")}",
                sessao.optString("access_token")
            )
            if (perfil.length() > 0) {
                role = perfil.getJSONObject(0).optString("role", "driver")
                blocked = perfil.getJSONObject(0).optBoolean("access_blocked", false)
            }
        } catch (e: Exception) { /* mantém driver */ }
        val sessaoSite = JSONObject()
            .put("googleId", sub)
            .put("name", meta.optString("full_name", meta.optString("name", "")))
            .put("email", user.optString("email"))
            .put("lastAccessAt", Instant.now().toString())
            .put("supabaseUserId", user.optString("id"))
            .put("role", role)
            .put("accessBlocked", blocked)
        val js = "localStorage.setItem('sb-gpfzwakuzigwfylqipqb-auth-token'," +
            JSONObject.quote(sessao.toString()) + ");" +
            "localStorage.setItem('motoristaconta.session'," +
            JSONObject.quote(sessaoSite.toString()) + ");"
        activity.runOnUiThread {
            web.evaluateJavascript(js) { web.loadUrl(SITE) }
            Toast.makeText(activity, "Login feito. Bem-vindo!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun abrir(url: String, metodo: String, bearer: String?): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = metodo
        c.setRequestProperty("apikey", SUPABASE_ANON)
        c.setRequestProperty("Content-Type", "application/json")
        if (bearer != null) c.setRequestProperty("Authorization", "Bearer $bearer")
        c.connectTimeout = 15000; c.readTimeout = 15000
        return c
    }

    private fun ler(c: HttpURLConnection): String {
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        val texto = stream?.bufferedReader()?.readText() ?: ""
        if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}: $texto")
        return texto
    }

    private fun postJson(url: String, corpo: JSONObject, bearer: String?): JSONObject {
        val c = abrir(url, "POST", bearer)
        c.doOutput = true
        c.outputStream.use { it.write(corpo.toString().toByteArray()) }
        return JSONObject(ler(c))
    }

    private fun getJson(url: String, bearer: String): JSONObject =
        JSONObject(ler(abrir(url, "GET", bearer)))

    private fun getJsonArray(url: String, bearer: String): org.json.JSONArray =
        org.json.JSONArray(ler(abrir(url, "GET", bearer)))
}
