package br.com.tozetto.motoristacontaleitor

import kotlin.math.max

/**
 * "Vale a corrida?" automático: parser do card de oferta (Uber/99) +
 * veredito com a MESMA lógica do MotoristaConta web (PR #18):
 * custo variável + reserva + fixo rateado, metas líquidas editáveis.
 * Sem dependências Android: testável na JVM.
 */
object ValeCorrida {

    data class Config(
        val variavelKm: Double = 0.53,
        val reservaKm: Double = 0.11,
        val fixoMes: Double = 750.0,
        val kmMes: Double = 5000.0,
        val metaHora: Double = 25.0,
        val metaKm: Double = 1.00
    ) {
        val fixoKm: Double get() = if (kmMes > 0) fixoMes / kmMes else 0.0
        val custoKm: Double get() = variavelKm + reservaKm + fixoKm
    }

    data class Oferta(
        val valor: Double,
        val kmAtePassageiro: Double?,
        val kmCorrida: Double?,
        val minutos: Double?,
        val dinamica: Boolean = false
    ) {
        val kmTotal: Double? get() =
            if (kmCorrida == null && kmAtePassageiro == null) null
            else (kmAtePassageiro ?: 0.0) + (kmCorrida ?: 0.0)
    }

    enum class Cor { VERDE, AMARELO, VERMELHO, PARCIAL }

    data class Analise(
        val oferta: Oferta,
        val cor: Cor,
        val lucro: Double?,
        val custoTotal: Double?,
        val porKm: Double?,
        val porHora: Double?,
        val valorMinimo: Double?,
        val faltando: List<String>
    ) {
        val emoji: String get() = when (cor) {
            Cor.VERDE -> "🟢"; Cor.AMARELO -> "🟡"; Cor.VERMELHO -> "🔴"; Cor.PARCIAL -> "⚪"
        }
        val titulo: String get() = when (cor) {
            Cor.VERDE -> "Vale a pena"; Cor.AMARELO -> "No limite"
            Cor.VERMELHO -> "Passa"; Cor.PARCIAL -> "Faltou dado no card"
        }
    }

    private val PALAVRAS_OFERTA = listOf(
        "nova corrida", "corrida disponível", "corrida disponivel", "solicitação de corrida",
        "solicitacao de corrida", "aceite", "aceitar corrida", "corrida próxima", "corrida proxima",
        "viagem disponível", "viagem disponivel", "novo pedido de corrida", "corrida encontrada"
    )
    private val PALAVRAS_CONCLUIDA = listOf(
        "corrida concluída", "corrida concluida", "corrida finalizada", "você ganhou",
        "voce ganhou", "você recebeu", "voce recebeu", "pagamento recebido"
    )

    private fun num(s: String): Double? =
        s.replace(".", "").replace(",", ".").toDoubleOrNull()
            ?: s.replace(",", ".").toDoubleOrNull()

    /** Extrai a oferta do texto da notificação. Null se não parece card de corrida nova. */
    fun parse(texto: String): Oferta? {
        val baixo = texto.lowercase()
        if (PALAVRAS_CONCLUIDA.any { baixo.contains(it) }) return null
        val valorM = Regex("""R\$\s*([\d.]+,\d{2})""").find(texto) ?: return null
        val valor = num(valorM.groupValues[1]) ?: return null
        if (valor <= 0 || valor > 1000) return null

        // Distâncias: "2,3 km", "800 m". Guarda posição para rotular.
        data class Dist(val km: Double, val ini: Int, val fim: Int)
        val dists = mutableListOf<Dist>()
        Regex("""([\d]+(?:[.,]\d+)?)\s*km\b""").findAll(baixo).forEach { m ->
            num(m.groupValues[1])?.let { dists += Dist(it, m.range.first, m.range.last) }
        }
        Regex("""([\d]+(?:[.,]\d+)?)\s*m\b""").findAll(baixo).forEach { m ->
            // evita casar o "m" de "km"/"min"
            val antes = baixo.getOrNull(m.range.first - 1)
            if (antes != 'k') num(m.groupValues[1])?.let {
                if (it >= 50) dists += Dist(it / 1000.0, m.range.first, m.range.last)
            }
        }
        dists.sortBy { it.ini }

        // Tempos: "5 min", "1 h 05 min", "1h20"
        val tempos = mutableListOf<Pair<Double, Int>>()
        Regex("""(\d+)\s*h\s*(\d{1,2})?\s*(?:min)?\b""").findAll(baixo).forEach { m ->
            val h = m.groupValues[1].toDoubleOrNull() ?: return@forEach
            val min = m.groupValues[2].toDoubleOrNull() ?: 0.0
            if (h in 1.0..5.0) tempos += (h * 60 + min) to m.range.first
        }
        Regex("""(\d+)\s*min\b""").findAll(baixo).forEach { m ->
            val v = m.groupValues[1].toDoubleOrNull() ?: return@forEach
            // ignora o "min" já consumido por "1 h 05 min"
            if (tempos.none { kotlin.math.abs(it.second - m.range.first) < 8 }) tempos += v to m.range.first
        }
        tempos.sortBy { it.second }

        val ehOferta = PALAVRAS_OFERTA.any { baixo.contains(it) } ||
            (dists.isNotEmpty() && (baixo.contains("corrida") || baixo.contains("viagem") || baixo.contains("passageiro")))
        if (!ehOferta) return null

        // Rótulos explícitos têm prioridade sobre a ordem.
        fun rotulada(palavras: List<String>): Dist? = dists.firstOrNull { d ->
            val antes = baixo.substring(max(0, d.ini - 28), d.ini)
            val depois = baixo.substring(d.fim, minOf(baixo.length, d.fim + 28))
            // "corrida de 7,8 km": rótulo antes. "2,1 km até o passageiro": depois.
            palavras.any { p -> antes.contains(p) || (p.contains("passageiro") && depois.contains(p)) }
        }
        var kmAte = rotulada(listOf("até o passageiro", "ate o passageiro", "busca", "buscar", "deslocamento", "embarque", "coleta", "distância até", "distancia ate"))
        var kmCorrida = rotulada(listOf("corrida de", "viagem de", "percurso", "destino", "trajeto"))
        if (kmAte == null && kmCorrida == null) {
            when {
                dists.size >= 2 -> { kmAte = dists[0]; kmCorrida = dists[1] }
                dists.size == 1 -> kmCorrida = dists[0]
            }
        } else if (kmCorrida == null) {
            kmCorrida = dists.firstOrNull { it != kmAte }
        } else if (kmAte == null && dists.size >= 2) {
            kmAte = dists.firstOrNull { it != kmCorrida }
        }

        // Tempo total: soma dos trechos quando há dois (busca + corrida).
        val minutos = when {
            tempos.isEmpty() -> null
            tempos.size >= 2 -> tempos[0].first + tempos[1].first
            else -> tempos[0].first
        }
        val dinamica = baixo.contains("dinâmic") || baixo.contains("dinamic") ||
            Regex("""\b[1-9][.,]\d\s*x\b""").containsMatchIn(baixo)
        return Oferta(valor, kmAte?.km, kmCorrida?.km, minutos, dinamica)
    }

    fun analisar(oferta: Oferta, cfg: Config = Config()): Analise {
        val faltando = mutableListOf<String>()
        val km = oferta.kmTotal
        if (km == null || km <= 0) faltando += "distância"
        if (oferta.minutos == null || oferta.minutos <= 0) faltando += "tempo"
        if (km == null || km <= 0) {
            return Analise(oferta, Cor.PARCIAL, null, null, null, null, null, faltando)
        }
        val custo = km * cfg.custoKm
        val lucro = oferta.valor - custo
        val porKm = lucro / km
        val porHora = oferta.minutos?.takeIf { it > 0 }?.let { lucro / (it / 60.0) }
        val minimoKm = custo + cfg.metaKm * km
        val minimoHora = oferta.minutos?.takeIf { it > 0 }?.let { custo + cfg.metaHora * (it / 60.0) }
        val valorMinimo = max(minimoKm, minimoHora ?: 0.0)
        val cor = when {
            lucro <= 0 -> Cor.VERMELHO
            porHora == null -> when { // parcial: decide só pelo km, sinalizando
                porKm >= cfg.metaKm -> Cor.VERDE
                porKm >= cfg.metaKm * 0.6 -> Cor.AMARELO
                else -> Cor.VERMELHO
            }
            porKm >= cfg.metaKm && porHora >= cfg.metaHora -> Cor.VERDE
            porKm >= cfg.metaKm * 0.6 && porHora >= cfg.metaHora * 0.6 -> Cor.AMARELO
            else -> Cor.VERMELHO
        }
        return Analise(oferta, cor, lucro, custo, porKm, porHora, valorMinimo, faltando)
    }

    fun brl(v: Double?): String =
        if (v == null) "—" else "R$ " + String.format(java.util.Locale("pt", "BR"), "%.2f", v)

    /** Linha curta para notificação/overlay. */
    fun resumo(a: Analise): String {
        val sb = StringBuilder()
        sb.append("${a.emoji} ${a.titulo} · ${brl(a.oferta.valor)}")
        a.lucro?.let { sb.append(" · lucro ${brl(it)}") }
        a.porKm?.let { sb.append(" · ${brl(it)}/km") }
        a.porHora?.let { sb.append(" · ${brl(it)}/h") }
        if (a.cor != Cor.VERDE) a.valorMinimo?.let { sb.append(" · mínimo ${brl(it)}") }
        if (a.faltando.isNotEmpty()) sb.append(" · sem ${a.faltando.joinToString(" e ")} no card")
        return sb.toString()
    }
}
