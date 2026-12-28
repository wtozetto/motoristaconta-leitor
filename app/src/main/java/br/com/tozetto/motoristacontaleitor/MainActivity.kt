package br.com.tozetto.motoristacontaleitor

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import android.net.Uri
import android.view.View
import android.webkit.*

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad)
        }
        fun lp() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        val btnVoltar = Button(this).apply { text = "← Voltar ao MotoristaConta" }
        btnVoltar.setOnClickListener { mostrarConfig(false) }
        root.addView(btnVoltar, lp())
        root.addView(TextView(this).apply { text = "Configurações do leitor Uber/99"; textSize = 18f }, lp())
        root.addView(TextView(this).apply {
            text = "Lê só as notificações da Uber Driver e da 99 Motorista e registra os ganhos das corridas."
        }, lp())

        val btnPermissao = Button(this).apply { text = "Abrir permissão de notificações" }
        btnPermissao.setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        root.addView(btnPermissao, lp())

        // --- Vale a corrida? automático (lê o card Uber/99, sem digitar) ---
        root.addView(TextView(this).apply { text = "Vale a corrida? automático 🚦"; textSize = 18f }, lp())
        root.addView(TextView(this).apply {
            text = "Quando chegar corrida nova da Uber/99, o app lê valor, km e tempo do card e mostra na hora: 🟢 vale a pena, 🟡 no limite, 🔴 passa — já abatendo custo variável, reserva e custo fixo. Nada sai do aparelho."
        }, lp())
        val cfgVale = Store.valeConfig(this)
        fun campoVale(rotulo: String, valor: Double): EditText {
            root.addView(TextView(this).apply { text = rotulo }, lp())
            val campo = EditText(this).apply {
                setText(valor.toString().replace(".", ","))
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
            root.addView(campo, lp())
            return campo
        }
        val campoVariavel = campoVale("Custo variável (R$/km)", cfgVale.variavelKm)
        val campoReserva = campoVale("Reserva manutenção/pneus/óleo (R$/km)", cfgVale.reservaKm)
        val campoFixoMes = campoVale("Custo fixo mensal (R$/mês: seguro, IPVA, DAS...)", cfgVale.fixoMes)
        val campoKmMes = campoVale("Km rodados por mês (rateio do fixo)", cfgVale.kmMes)
        val campoMetaHora = campoVale("Meta mínima líquida (R$/hora)", cfgVale.metaHora)
        val campoMetaKm = campoVale("Meta mínima líquida (R$/km)", cfgVale.metaKm)
        val chkValeAtivo = CheckBox(this).apply {
            text = "Analisar corridas automaticamente"; isChecked = Store.valeAtivo(this@MainActivity)
        }
        root.addView(chkValeAtivo, lp())
        val chkValeOverlay = CheckBox(this).apply {
            text = "Mostrar faixa colorida sobre a Uber/99 (opcional)"
            isChecked = Store.valeOverlay(this@MainActivity)
        }
        root.addView(chkValeOverlay, lp())
        val statusVale = TextView(this)
        val btnSalvarVale = Button(this).apply { text = "Salvar metas e custos" }
        btnSalvarVale.setOnClickListener {
            fun ler(c: EditText, padrao: Double) =
                c.text.toString().replace(".", "").replace(",", ".").toDoubleOrNull()
                    ?: c.text.toString().replace(",", ".").toDoubleOrNull() ?: padrao
            val nova = ValeCorrida.Config(
                variavelKm = ler(campoVariavel, cfgVale.variavelKm),
                reservaKm = ler(campoReserva, cfgVale.reservaKm),
                fixoMes = ler(campoFixoMes, cfgVale.fixoMes),
                kmMes = ler(campoKmMes, cfgVale.kmMes),
                metaHora = ler(campoMetaHora, cfgVale.metaHora),
                metaKm = ler(campoMetaKm, cfgVale.metaKm)
            )
            Store.salvarValeConfig(this, nova)
            Store.salvarValeOpcoes(this, chkValeAtivo.isChecked, chkValeOverlay.isChecked)
            statusVale.text = "Salvo. Custo total: R$ ${"%.2f".format(nova.custoKm)}/km."
        }
        root.addView(btnSalvarVale, lp())
        val btnPermNotif = Button(this).apply { text = "Permitir notificações do veredito" }
        btnPermNotif.setOnClickListener {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
            } else statusVale.text = "Neste Android não precisa dessa permissão."
        }
        root.addView(btnPermNotif, lp())
        val btnPermOverlay = Button(this).apply { text = "Permitir faixa sobre outros apps (opcional)" }
        btnPermOverlay.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Throwable) { statusVale.text = "Não consegui abrir essa tela; sem a faixa, o veredito chega por notificação." }
        }
        root.addView(btnPermOverlay, lp())
        val btnSimUber = Button(this).apply { text = "Simular card Uber (teste)" }
        btnSimUber.setOnClickListener {
            val a = LeitorService.simularOferta(this, "uber")
            statusVale.text = if (a != null) "Simulação Uber: ${ValeCorrida.resumo(a)}" else "Parser não reconheceu a simulação."
            atualizarLista(root, statusVale)
        }
        root.addView(btnSimUber, lp())
        val btnSim99 = Button(this).apply { text = "Simular card 99 (teste)" }
        btnSim99.setOnClickListener {
            val a = LeitorService.simularOferta(this, "99")
            statusVale.text = if (a != null) "Simulação 99: ${ValeCorrida.resumo(a)}" else "Parser não reconheceu a simulação."
            atualizarLista(root, statusVale)
        }
        root.addView(btnSim99, lp())
        root.addView(statusVale, lp())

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
        // Versão sempre derivada do pacote instalado, nunca digitada na tela.
        val versaoPacote = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (e: Throwable) { "?" }
        root.addView(TextView(this).apply { text = "Versão $versaoPacote" }, lp())
        root.addView(status, lp())

        val scroll = ScrollView(this)
        scroll.addView(root)

        // --- Aba MotoristaConta (site completo, sem painel administrativo) ---
        val web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            // Site tem meta viewport (width=device-width): viewport larga
            // ligada e overview desligado = escala 1:1 com a largura da tela.
            loadWithOverviewMode = false
            useWideViewPort = true
            textZoom = 100
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            // Remove a marca de WebView do user-agent (ajuda o login Google)
            userAgentString = userAgentString.replace("; wv", "")
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = criarClienteWeb()
        web.webChromeClient = criarChromeClient()
        web.addJavascriptInterface(PonteLogin(), "MotoristaContaNativo")
        web.loadUrl("https://motoristacont.vercel.app")

        // Sem menu/título: o app abre direto no MotoristaConta em tela cheia.
        // O leitor roda escondido em segundo plano; as configurações dele
        // ficam atrás da engrenagem discreta no canto superior direito
        // e do atalho do ícone do app.
        val conteudo = FrameLayout(this)
        conteudoView = conteudo
        conteudo.addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        scroll.setBackgroundColor(android.graphics.Color.WHITE)
        conteudo.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        scroll.visibility = View.GONE
        configView = scroll

        val densidade = resources.displayMetrics.density
        fun dp(v: Int) = (v * densidade).toInt()
        // Engrenagem pequena e translúcida no canto SUPERIOR direito:
        // embaixo ela sobrepunha campos do site (ex.: senha no login).
        val engrenagem = TextView(this).apply {
            text = "⚙"
            textSize = 15f
            gravity = android.view.Gravity.CENTER
            contentDescription = "Configurações do leitor Uber/99"
            setTextColor(android.graphics.Color.rgb(60, 60, 60))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.argb(140, 255, 255, 255))
            }
            isClickable = true
            isFocusable = true
        }
        engrenagem.setOnClickListener { mostrarConfig(true) }
        val lpEngrenagem = FrameLayout.LayoutParams(dp(36), dp(36)).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.END
            rightMargin = dp(10); topMargin = dp(10)
        }
        engrenagemView = engrenagem

        // Banner fino se o acesso a notificações estiver desligado:
        // sem ele o leitor para em silêncio, então avisa com botão direto.
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(android.graphics.Color.rgb(255, 243, 205))
            setPadding(dp(12), dp(6), dp(6), dp(6))
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        banner.addView(TextView(this).apply {
            text = "Leitor pausado: ative o acesso a notificações."
            textSize = 13f
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val btnAtivar = Button(this).apply { text = "Ativar" }
        btnAtivar.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        banner.addView(btnAtivar, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        banner.visibility = View.GONE
        conteudo.addView(banner, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            gravity = android.view.Gravity.TOP
        })
        bannerView = banner
        // Engrenagem por último: fica acima do banner, sempre tocável.
        conteudo.addView(engrenagem, lpEngrenagem)

        setContentView(conteudo)
        if (intent?.action == ACAO_CONFIG) mostrarConfig(true)
        atualizarBanner()
        webView = web
        atualizarLista(root, status)
        try { LoginGoogle.tratarDeepLink(this, web, intent?.data) } catch (e: Throwable) {}
        try { Atualizador.verificar(this, manual = false) { msg -> try { status.text = msg } catch (e: Throwable) {} } } catch (e: Throwable) {}
    }

    companion object {
        const val ACAO_CONFIG = "br.com.tozetto.motoristacontaleitor.CONFIG"
    }

    private var listaView: TextView? = null
    private var webView: WebView? = null
    private var conteudoView: FrameLayout? = null
    private var configView: View? = null
    private var engrenagemView: View? = null
    private var bannerView: View? = null

    private fun mostrarConfig(mostrar: Boolean) {
        configView?.visibility = if (mostrar) View.VISIBLE else View.GONE
        engrenagemView?.visibility = if (mostrar) View.GONE else View.VISIBLE
        if (mostrar) atualizarBanner()
    }

    private fun acessoNotificacoesAtivo(): Boolean {
        return try {
            val habilitados = Settings.Secure.getString(
                contentResolver, "enabled_notification_listeners"
            ) ?: ""
            habilitados.split(":").any { it.startsWith(packageName) }
        } catch (e: Throwable) { true }
    }

    private fun atualizarBanner() {
        bannerView?.visibility =
            if (acessoNotificacoesAtivo()) View.GONE else View.VISIBLE
    }
    private var popupView: View? = null
    private var popupWebView: WebView? = null

    inner class PonteLogin {
        @JavascriptInterface
        fun entrarGoogle() {
            try { runOnUiThread { try { webView?.let { LoginGoogle.entrar(this@MainActivity, it) } } catch (e: Throwable) {} } } catch (e: Throwable) {}
        }
        @JavascriptInterface
        fun sincronizarDrive() {
            runOnUiThread { try { val w = webView; if (w != null) DriveGoogle.autorizar(this@MainActivity, w, forcar = true) else Toast.makeText(this@MainActivity, "Abra a aba MotoristaConta para sincronizar.", Toast.LENGTH_LONG).show() } catch (e: Throwable) { Toast.makeText(this@MainActivity, "Falha ao sincronizar: " + (e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show() } }
        }
        @JavascriptInterface
        fun sessaoAusente() {
            runOnUiThread { sessaoConhecida = false }
        }
        @JavascriptInterface
        fun sincronizarDriveAuto(googleId: String, email: String) {
            try { runOnUiThread {
                try {
                DriveGoogle.registrarSessao(this@MainActivity, googleId, email)
                sessaoConhecida = true
                webView?.let { DriveGoogle.autorizar(this@MainActivity, it, forcar = false) }
                } catch (e: Throwable) {}
            } } catch (e: Throwable) {}
        }
    }

    private var sessaoConhecida = false

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DriveGoogle.REQUEST_CODE) {
            try { webView?.let { DriveGoogle.tratarResultado(this, it, resultCode, data) } } catch (e: Throwable) {}
        }
    }

    private fun injetarInterceptadorLogin(view: WebView) {
        val js = """
        (function(){
          if (window.__mcLoginNativo) { if (window.__mcAplicar) window.__mcAplicar(); return; }
          window.__mcLoginNativo = true;
          function texto(el){ return ((el.innerText||el.textContent||'')+' '+(el.getAttribute&&((el.getAttribute('aria-label')||'')+' '+(el.getAttribute('title')||''))||'')+' '+(el.id||'')+' '+(typeof el.className==='string'?el.className:'')).toLowerCase(); }
          function ehLoginGoogle(el){
            if(!el || el===document.body) return false;
            var t = texto(el);
            if (t.indexOf('google') < 0) return false;
            if (t.length > 220) return false;
            return /(entrar|login|continuar|fazer|acessar|sign)/.test(t) || t.trim() === 'google';
          }
          function ehDrive(el){
            if(!el || el===document.body) return false;
            var t = texto(el);
            if (t.length > 160) return false;
            return /(reconectar drive|sincronizar|sincronizacao|conectar.*drive|drive.*conectar)/.test(t);
          }
          document.addEventListener('click', function(ev){
            var el = ev.target;
            for (var j=0;j<6 && el;j++){
              if (ehDrive(el) && !(window.__mcDriveBypassAte && Date.now() < window.__mcDriveBypassAte)) {
                ev.preventDefault(); ev.stopPropagation(); ev.stopImmediatePropagation();
                if (window.MotoristaContaNativo) window.MotoristaContaNativo.sincronizarDrive();
                return false;
              }
              el = el.parentElement;
            }
            el = ev.target;
            for (var i=0;i<6 && el;i++){
              if (ehLoginGoogle(el)) {
                ev.preventDefault(); ev.stopPropagation(); ev.stopImmediatePropagation();
                if (window.MotoristaContaNativo) window.MotoristaContaNativo.entrarGoogle();
                return false;
              }
              el = el.parentElement;
            }
          }, true);
          function aplicar(){
            try {
              var frames = document.querySelectorAll('iframe[src*="accounts.google.com"], .g_id_signin, [id*="google" i][class*="signin" i]');
              frames.forEach(function(f){
                var alvo = f;
                if (f.tagName !== 'IFRAME') { var inner=f.querySelector('iframe'); if(inner) alvo=f; }
                if (alvo.__mcOverlay) return;
                var pai = alvo.parentElement; if(!pai) return;
                if (getComputedStyle(pai).position === 'static') pai.style.position='relative';
                var ov=document.createElement('div');
                ov.setAttribute('data-mc-login-overlay','1');
                ov.style.cssText='position:absolute;inset:0;z-index:2147483647;cursor:pointer;background:transparent;';
                ov.addEventListener('click',function(ev){ev.preventDefault();ev.stopPropagation();if(window.MotoristaContaNativo)window.MotoristaContaNativo.entrarGoogle();},true);
                pai.appendChild(ov); alvo.__mcOverlay=true;
              });
            } catch(e){}
          }
          window.__mcAplicar = aplicar;
          aplicar();
          // Sessão ativa sem token do Drive válido: pede o token nativo
          // (sem popup de login) para o sync inicial funcionar.
          function checarDrive(){
            try {
              var sess = JSON.parse(localStorage.getItem('motoristaconta.session') || 'null');
              if (!window.MotoristaContaNativo) return;
              if (!sess || !sess.googleId) { window.MotoristaContaNativo.sessaoAusente(); return; }
              var raw = sessionStorage.getItem('motoristaconta.driveToken.' + sess.googleId);
              var ok = false;
              if (raw) { var tk = JSON.parse(raw); ok = tk && tk.accessToken && tk.expiresAt > Date.now() + 60000; }
              if (!ok) window.MotoristaContaNativo.sincronizarDriveAuto(sess.googleId, sess.email || '');
            } catch(e) {}
          }
          checarDrive();
          setInterval(checarDrive, 15000);
          try { new MutationObserver(function(){ aplicar(); }).observe(document.documentElement,{childList:true,subtree:true}); } catch(e){}
        })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    // Correção de largura (v1.12): na tela de login do site, o card é um
    // grid cujo item tem min-width:auto e o botão do Google é renderizado
    // com 320px fixos; num celular de 360dp o conteúdo útil do card é
    // ~280px, a coluna estoura e o overflow-hidden do card corta a
    // direita (print do Maih em 2026-12-21). O CSS abaixo impede o
    // estouro dentro do app sem mudar o site.
    private fun injetarCorrecaoLargura(view: WebView) {
        val js = """
        (function(){
          if (document.getElementById('mc-app-largura')) return;
          var s = document.createElement('style');
          s.id = 'mc-app-largura';
          s.textContent =
            '@media (max-width:1023px){' +
            'html,body{overflow-x:hidden!important;max-width:100vw!important}' +
            '.login-card{grid-template-columns:minmax(0,1fr)!important}' +
            '.login-card>*{min-width:0!important}' +
            '.login-card iframe{max-width:100%!important;width:100%!important}' +
            '}';
          (document.head || document.documentElement).appendChild(s);
        })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    private fun criarClienteWeb(): WebViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            val host = try { Uri.parse(url).host ?: "" } catch (e: Throwable) { "" }
            if (host.endsWith("motoristacont.vercel.app") || host.endsWith("vercel.app")) {
                injetarCorrecaoLargura(view)
                injetarInterceptadorLogin(view)
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            // Popup do GIS (Drive) com sessão já ativa: em vez da tela
            // "Faça login" no WebView, autoriza nativamente.
            if (sessaoConhecida && url.contains("accounts.google.com") && !DriveGoogle.popupPermitido()) {
                fecharPopup()
                webView?.let { DriveGoogle.autorizar(this@MainActivity, it, forcar = true) }
                return true
            }
            if (url.contains("admin", ignoreCase = true)) {
                Toast.makeText(this@MainActivity, "Área administrativa não disponível no app.", Toast.LENGTH_SHORT).show()
                if (view.canGoBack()) view.goBack() else view.loadUrl("https://motoristacont.vercel.app")
                return true
            }
            val host = request.url.host ?: ""
            val interno = host.endsWith("motoristacont.vercel.app") ||
                host.endsWith("accounts.google.com") || host.endsWith("google.com") ||
                host.contains("supabase.co") || host.endsWith("vercel.app")
            if (!interno && (url.startsWith("http://") || url.startsWith("https://") ||
                    url.startsWith("mailto:") || url.startsWith("tel:") || url.startsWith("whatsapp:"))) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Throwable) {}
                return true
            }
            return false
        }
    }

    private fun criarChromeClient(): WebChromeClient = object : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
            return try {
                fecharPopup()
                // WebView FILHA temporária para o popup (ex.: login Google).
                // Nunca reusar o WebView pai: isso causa
                // "Parent WebView cannot host its own popup window".
                val filha = WebView(this@MainActivity)
                filha.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    loadWithOverviewMode = false
                    useWideViewPort = true
                    textZoom = 100
                    setSupportMultipleWindows(true)
                    javaScriptCanOpenWindowsAutomatically = true
                    mediaPlaybackRequiresUserGesture = false
                    userAgentString = userAgentString.replace("; wv", "")
                }
                CookieManager.getInstance().setAcceptThirdPartyCookies(filha, true)
                filha.webViewClient = criarClienteWeb()
                filha.webChromeClient = criarChromeClient()
                val btnFechar = Button(this@MainActivity).apply { text = "Fechar janela" }
                btnFechar.setOnClickListener { fecharPopup() }
                val caixa = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(android.graphics.Color.WHITE)
                }
                caixa.addView(btnFechar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                caixa.addView(filha, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                conteudoView?.addView(caixa, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                popupView = caixa
                popupWebView = filha
                val transport = resultMsg.obj as WebView.WebViewTransport
                transport.webView = filha
                resultMsg.sendToTarget()
                true
            } catch (e: Throwable) {
                fecharPopup()
                false
            }
        }

        override fun onCloseWindow(window: WebView) {
            if (window === popupWebView) fecharPopup()
        }
    }

    private fun fecharPopup() {
        val caixa = popupView
        val filha = popupWebView
        popupView = null
        popupWebView = null
        if (caixa != null) conteudoView?.removeView(caixa)
        if (filha != null) {
            try { filha.stopLoading() } catch (e: Throwable) {}
            try { filha.destroy() } catch (e: Throwable) {}
        }
    }


    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACAO_CONFIG) mostrarConfig(true)
        try { webView?.let { LoginGoogle.tratarDeepLink(this, it, intent.data) } } catch (e: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        atualizarBanner()
        // Checa atualização toda vez que o app é aberto/retomado (silencioso se atualizado)
        try { Atualizador.verificar(this, manual = false) { } } catch (e: Throwable) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (popupView != null) { fecharPopup(); return }
        if (configView?.visibility == View.VISIBLE) { mostrarConfig(false); return }
        val w = webView
        if (w != null && w.visibility == View.VISIBLE && w.canGoBack()) w.goBack()
        else super.onBackPressed()
    }
    private fun atualizarLista(root: LinearLayout, status: TextView) {
        val analises = Store.analises(this)
        val sb = StringBuilder("\nAnálises automáticas — Vale a corrida? (${analises.length()}):\n")
        for (i in 0 until minOf(analises.length(), 30)) {
            val o = analises.getJSONObject(i)
            val emoji = when (o.optString("veredito")) {
                "VERDE" -> "🟢"; "AMARELO" -> "🟡"; "VERMELHO" -> "🔴"; else -> "⚪"
            }
            sb.append("• $emoji ${o.optString("data_hora")} ${o.optString("aplicativo")} R$ ${"%.2f".format(o.optDouble("valor"))}")
            if (!o.isNull("km_corrida")) sb.append(" · ${o.optDouble("km_corrida")} km")
            if (!o.isNull("minutos")) sb.append(" · ${o.optDouble("minutos").toInt()} min")
            if (!o.isNull("lucro")) sb.append(" · lucro R$ ${"%.2f".format(o.optDouble("lucro"))}")
            if (o.optBoolean("teste")) sb.append(" [teste]")
            sb.append("\n  texto bruto: ${o.optString("texto_original")}\n")
        }
        val arr = Store.registros(this)
        sb.append("\nÚltimos registros (${arr.length()}):\n")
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
