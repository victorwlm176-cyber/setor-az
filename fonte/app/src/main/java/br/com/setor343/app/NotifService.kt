package br.com.setor343.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.graphics.Color
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotifService : Service() {
    @Volatile private var run = false
    @Volatile private var gen = 0
    private var th: Thread? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_AV, "Avisos do setor", NotificationManager.IMPORTANCE_HIGH))
        // Cartao fixo: importancia padrao SEM som/vibracao, para ficar na area principal das notificacoes (nao em "Silenciosas") e sem janela flutuante.
        try { nm.deleteNotificationChannel("servico") } catch (e: Exception) { }
        nm.createNotificationChannel(NotificationChannel(CH_SV, "Cartão fixo do Meu Setor", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        })
    }

    private fun pi(home: Boolean = false): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (home) i.putExtra("home", true)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Trava de seguranca: se o processo morreu enquanto o cartao estava sendo publicado, desliga o cartao (volta ao comum).
        try {
            val sp = getSharedPreferences("s343", MODE_PRIVATE)
            if (sp.getBoolean("cardpend", false)) sp.edit().putInt("cardcrash", sp.getInt("cardcrash", 0) + 1).putBoolean("cardon", sp.getInt("cardcrash", 0) + 1 < 3 && sp.getBoolean("cardon", false)).putBoolean("cardpend", false).commit()
        } catch (e: Throwable) { }
        try {
            // Primeiro plano sempre com a notificacao simples (nunca falha); o cartao entra depois, por atualizacao protegida.
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, plainNotif(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(1, plainNotif())
            }
        } catch (e: Throwable) {
            // Sistema nao permitiu servico em primeiro plano agora: nao derruba o app.
            run = false
            stopSelf()
            return START_NOT_STICKY
        }
        atualizaNotif()
        // Uma unica thread por geracao: evita duas threads de consulta apos parar e iniciar de novo.
        if (!run || th?.isAlive != true) {
            val g = ++gen
            run = true
            th = Thread { loop(g) }.also { it.start() }
        }
        return START_STICKY
    }

    private fun loop(g: Int) {
        while (run && g == gen) {
            try {
                if (!poll(g)) break
            } catch (e: Exception) { }
            try { Thread.sleep(15000) } catch (e: InterruptedException) { }
        }
    }

    private fun gname(g: String) = when (g) {
        "esc" -> "ORE 3 Escolar"
        "tor" -> "Torino"
        "tit" -> "Titar"
        "vol" -> "Volare"
        else -> g
    }

    // Devolve false quando o servico deve parar (usuario nao e Lider/Supervisor).
    private fun poll(gn: Int): Boolean {
        val p = getSharedPreferences("s343", MODE_PRIVATE)
        val role = p.getString("role", "") ?: ""
        val keep = p.getBoolean("pckeep", false)
        if (role != "Supervisor" && !role.startsWith("L")) {
            if (keep) return true
            if (gn == gen) {
                run = false
                stopSelf()
            }
            return false
        }
        // Cada aparelho so recebe avisos do(s) proprio(s) setor(es); sem setor cadastrado, nao notifica.
        val setores = (p.getString("setores", "") ?: "").split(",").filter { it.isNotEmpty() }
        if (setores.isEmpty()) return true
        val fSetor = "&setor=in.(" + setores.joinToString(",") + ")"
        val last = p.getLong("last", -1L)
        if (last < 0) {
            val r = Supa.call("GET", "/rest/v1/avisos?select=id$fSetor&order=id.desc&limit=1", "")
            if (r.first != 200) return true
            val a = JSONArray(r.second)
            val base = if (a.length() > 0) a.getJSONObject(0).getLong("id") else 0L
            p.edit().putLong("last", base).apply()
            return true
        }
        val r = Supa.call(
            "GET",
            "/rest/v1/avisos?select=id,tipo,por,dia,g,qtd,mat,cod,ts,setor,obs&id=gt.$last$fSetor&order=id.asc&limit=50",
            ""
        )
        if (r.first != 200) return true
        val a = JSONArray(r.second)
        if (a.length() == 0) return true
        val me = p.getString("name", "") ?: ""
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR"))
        var mx = last
        var novos = 0
        var ultTitulo = ""
        var ultTexto = ""
        val pors = LinkedHashSet<String>(p.getStringSet("newpor", emptySet()) ?: emptySet())
        val sets = LinkedHashSet<String>(p.getStringSet("newset", emptySet()) ?: emptySet())
        val falts = LinkedHashSet<String>(p.getStringSet("newfal", emptySet()) ?: emptySet())
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val id = o.getLong("id")
            if (id > mx) mx = id
            // So conta como visto se o usuario esta com a guia Avisos do setor aberta agora.
            if (MainActivity.visible && MainActivity.avisosAbertos) continue
            val por = o.optString("por")
            if (por == me) continue
            val g = gname(o.optString("g"))
            val quando = fmt.format(Date(o.optLong("ts")))
            // Carro com material pendente nao conta como pronto (mesma regra das telas).
            val incompleto = o.optString("tipo") != "f" && o.optString("obs").contains("Pendentes:")
            val title: String
            val text: String
            if (o.optString("tipo") == "f") {
                val mat = o.optString("mat").ifEmpty { "(sem nome)" }
                val cod = o.optString("cod")
                title = "Falta de material · $por"
                text = mat + (if (cod.isNotEmpty()) " · $cod" else "") + " · $g · $quando"
            } else if (incompleto) {
                title = "Falta material · $por"
                text = o.optString("qtd") + " " + g + " incompleto · dia " + o.optString("dia") + " · " + quando
            } else {
                title = "Carros prontos · $por"
                text = o.optString("qtd") + " " + g + " prontos · dia " + o.optString("dia") + " · " + quando
            }
            novos++
            ultTitulo = title
            ultTexto = text
            if (por.isNotEmpty()) pors.add(por)
            val st = o.optString("setor")
            if (st.isNotEmpty()) {
                sets.add(st)
                if (o.optString("tipo") == "f") falts.add(st) else if (!incompleto) bumpPronto(st, o.optInt("qtd", 0))
            }
        }
        val total = p.getInt("newcnt", 0) + novos
        val ed = p.edit().putLong("last", mx)
        if (novos > 0) ed.putInt("newcnt", total).putStringSet("newpor", pors).putStringSet("newset", sets).putStringSet("newfal", falts).putString("newlast", "Último: $ultTitulo — $ultTexto")
        ed.apply()
        if (novos > 0) atualizaNotif(ultTitulo, ultTexto, total == novos) // so toca/vibra na primeira novidade; as demais atualizam em silencio
        return true
    }

    private val PAL = intArrayOf(0xFFF97316.toInt(), 0xFF3B6FD8.toInt(), 0xFF2F9E44.toInt(), 0xFF8B5CF6.toInt(), 0xFF0E9AA7.toInt(), 0xFFD6336C.toInt(), 0xFF74B816.toInt(), 0xFF5C7CFA.toInt())

    private fun curto(nome: String): String {
        val s = nome.replace(Regex("[0-9]+"), "").replace(Regex("\\s+"), " ").trim()
        if (s.length <= 10) return s
        val w = s.split(" ").filter { it.isNotEmpty() }
        if (w.size == 1) return s.take(9) + "."
        val a = w[0]
        val b = w[1].take(4) + "."
        return if (a.length <= 3) "$a-$b" else "$a ${w[1].take(3)}."
    }

    private fun infos(): JSONArray = try { JSONArray(getSharedPreferences("s343", MODE_PRIVATE).getString("snames", "[]")) } catch (e: Exception) { JSONArray() }

    private fun bumpPronto(setor: String, q: Int) {
        try {
            val p = getSharedPreferences("s343", MODE_PRIVATE)
            val hoje = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            val arr = infos()
            if ((p.getString("snday", "") ?: "") != hoje) {
                for (k in 0 until arr.length()) arr.getJSONObject(k).put("p", 0)
                p.edit().putString("snday", hoje).apply()
            }
            for (k in 0 until arr.length()) {
                val o = arr.getJSONObject(k)
                if (o.optString("n") == setor) o.put("p", o.optInt("p", 0) + q)
            }
            p.edit().putString("snames", arr.toString()).apply()
        } catch (e: Exception) { }
    }

    private fun pis(setor: String, rc: Int): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("home", true).putExtra("setor", setor)
        return PendingIntent.getActivity(this, 100 + rc, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    // A unica notificacao do app (mesma do servico, ID fixo = 1): um cartao compacto com um quadro por setor,
    // lado a lado. Setor com novidade ganha bolinha verde; com falta nova, o icone de falta abaixo. Sem nomes de montadores
    // nem lista de avisos. Sem novidade fica discreta (canal silencioso); com novidade usa o canal de alerta, atualizada no lugar.
    private fun plainNotif(): Notification =
        Notification.Builder(this, CH_SV)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Meu Setor")
            .setContentText("Recebendo avisos do setor")
            .setContentIntent(pi())
            .setOngoing(true)
            .build()

    private fun montaNotif(ultTitulo: String = "", ultTexto: String = "", alertar: Boolean = false): Notification =
        try { montaCard(ultTitulo, ultTexto, alertar) } catch (e: Throwable) { plainNotif() }

    private fun montaCard(ultTitulo: String, ultTexto: String, alertar: Boolean): Notification {
        val p = getSharedPreferences("s343", MODE_PRIVATE)
        val total = p.getInt("newcnt", 0)
        val setores = (p.getString("setores", "") ?: "").split(",").filter { it.isNotEmpty() }
        val sets = p.getStringSet("newset", emptySet()) ?: emptySet()
        val falts = p.getStringSet("newfal", emptySet()) ?: emptySet()
        val novidade = total > 0
        val role0 = p.getString("role", "") ?: ""
        val cartao = (role0 == "Supervisor" || role0.startsWith("L")) && p.getBoolean("cardon", false) && getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        if (setores.isEmpty() || !cartao) {
            if (setores.isNotEmpty() && novidade) {
                // Notificacao unica comum (cartao nao permitido): so indica que ha novidade.
                return Notification.Builder(this, CH_AV)
                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setColor(0xFF22C55E.toInt())
                    .setContentTitle("Meu Setor · novidade nos setores")
                    .setContentText("Toque para ver quais setores têm novidade")
                    .setOnlyAlertOnce(!alertar)
                    .setContentIntent(pi(true))
                    .setOngoing(true)
                    .build()
            }
            return Notification.Builder(this, CH_SV)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Meu Setor")
                .setContentText(if (p.getBoolean("pckeep", false)) "Conectado ao computador" else "Recebendo avisos do setor")
                .setContentIntent(pi())
                .setOngoing(true)
                .build()
        }
        val rv = RemoteViews(packageName, R.layout.notif_card)
        rv.setTextViewText(R.id.nc_sub, if (novidade) "novidade nos setores · toque para abrir" else "setores · toque para abrir")
        rv.setTextColor(R.id.nc_sub, Color.parseColor("#51607a"))
        val inf = infos()
        val mostra = setores.take(6)
        for ((ix, s) in mostra.withIndex()) {
            var nome = ""
            var pr = 0
            for (k in 0 until inf.length()) {
                val o = inf.getJSONObject(k)
                if (o.optString("n") == s) { nome = o.optString("nome"); pr = o.optInt("p", 0) }
            }
            val t = RemoteViews(packageName, R.layout.notif_tile)
            t.setTextViewText(R.id.nt_num, s)
            t.setTextViewText(R.id.nt_nome, curto(nome))
            t.setTextViewText(R.id.nt_pr, "$pr " + (if (pr == 1) "pronto" else "prontos"))
            t.setTextColor(R.id.nt_pr, Color.parseColor(if (pr > 0) "#15803d" else "#8a94a6"))
            t.setInt(R.id.nt_bar, "setBackgroundColor", PAL[ix % PAL.size])
            t.setViewVisibility(R.id.nt_dot, if (sets.contains(s)) android.view.View.VISIBLE else android.view.View.GONE)
            t.setViewVisibility(R.id.nt_fal, if (falts.contains(s)) android.view.View.VISIBLE else android.view.View.GONE)
            t.setOnClickPendingIntent(R.id.nt_root, pis(s, ix))
            rv.addView(R.id.nc_tiles, t)
        }
        return Notification.Builder(this, if (novidade) CH_AV else CH_SV)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setColor(0xFF22C55E.toInt())
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(rv)
            .setCustomBigContentView(rv)
            .setContentTitle("Meu Setor")
            .setContentText("novidade nos setores · toque para abrir")
            .setOnlyAlertOnce(!alertar)
            .setContentIntent(pi(novidade))
            .setOngoing(true)
            .build()
    }

    private fun atualizaNotif(ultTitulo: String = "", ultTexto: String = "", alertar: Boolean = false) {
        try {
            val sp = getSharedPreferences("s343", MODE_PRIVATE)
            val card = sp.getBoolean("cardon", false)
            if (card) sp.edit().putBoolean("cardpend", true).commit()
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, montaNotif(ultTitulo, ultTexto, alertar))
            // Publicou sem derrubar o processo: limpa a marca na hora e zera o contador de falhas.
            if (card) sp.edit().putBoolean("cardpend", false).putInt("cardcrash", 0).commit()
        } catch (e: Throwable) {
            try { val s2 = getSharedPreferences("s343", MODE_PRIVATE); val n = s2.getInt("cardcrash", 0) + 1; s2.edit().putInt("cardcrash", n).putBoolean("cardon", n < 3 && s2.getBoolean("cardon", false)).putBoolean("cardpend", false).apply() } catch (x: Throwable) { }
        }
    }

    override fun onDestroy() {
        run = false
        th?.interrupt()
        super.onDestroy()
    }

    companion object {
        const val CH_AV = "avisos"
        const val CH_SV = "cartao_fixo"
        const val NOTIF_ID = 1
    }
}
