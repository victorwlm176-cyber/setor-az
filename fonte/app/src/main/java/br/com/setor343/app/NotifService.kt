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
import org.json.JSONArray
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
        nm.createNotificationChannel(NotificationChannel(CH_SV, "Recebendo avisos", NotificationManager.IMPORTANCE_MIN))
    }

    private fun pi(home: Boolean = false): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (home) i.putExtra("home", true)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = montaNotif()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(1, n)
            }
        } catch (e: Exception) {
            // Sistema nao permitiu servico em primeiro plano agora: nao derruba o app.
            run = false
            stopSelf()
            return START_NOT_STICKY
        }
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
            "/rest/v1/avisos?select=id,tipo,por,dia,g,qtd,mat,cod,ts,setor&id=gt.$last$fSetor&order=id.asc&limit=50",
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
            val title: String
            val text: String
            if (o.optString("tipo") == "f") {
                val mat = o.optString("mat").ifEmpty { "(sem nome)" }
                val cod = o.optString("cod")
                title = "Falta de material · $por"
                text = mat + (if (cod.isNotEmpty()) " · $cod" else "") + " · $g · $quando"
            } else {
                title = "Carros prontos · $por"
                text = o.optString("qtd") + " " + g + " prontos · dia " + o.optString("dia") + " · " + quando
            }
            novos++
            ultTitulo = title
            ultTexto = text
            if (por.isNotEmpty()) pors.add(por)
            val st = o.optString("setor")
            if (st.isNotEmpty()) sets.add(st)
        }
        val total = p.getInt("newcnt", 0) + novos
        val ed = p.edit().putLong("last", mx)
        if (novos > 0) ed.putInt("newcnt", total).putStringSet("newpor", pors).putStringSet("newset", sets).putString("newlast", "Último: $ultTitulo — $ultTexto")
        ed.apply()
        if (novos > 0) atualizaNotif(ultTitulo, ultTexto, true)
        return true
    }

    // A unica notificacao do app (a mesma do servico, ID fixo = 1): sem avisos novos fica discreta
    // (canal silencioso); com avisos novos vira a janela verde com a quantidade, atualizada no lugar.
    private fun montaNotif(ultTitulo: String = "", ultTexto: String = "", alertar: Boolean = false): Notification {
        val p = getSharedPreferences("s343", MODE_PRIVATE)
        val total = p.getInt("newcnt", 0)
        if (total <= 0) {
            return Notification.Builder(this, CH_SV)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Meu Setor")
                .setContentText(if (p.getBoolean("pckeep", false)) "Conectado ao computador" else "Recebendo avisos do setor")
                .setContentIntent(pi())
                .setOngoing(true)
                .build()
        }
        val pors = p.getStringSet("newpor", emptySet()) ?: emptySet()
        val sets = p.getStringSet("newset", emptySet()) ?: emptySet()
        val onde = if (sets.isEmpty()) "" else if (sets.size == 1) " · Setor " + sets.first() else " · Setores " + sets.joinToString(", ")
        val titulo = (if (total == 1) "1 aviso novo" else "$total avisos novos") + onde
        val ult = p.getString("newlast", "") ?: ""
        val resumo = if (ultTitulo.isNotEmpty()) "Último: $ultTitulo — $ultTexto" else ult
        val quem = if (pors.isEmpty()) "" else "De: " + pors.joinToString(", ") + "\n"
        return Notification.Builder(this, CH_AV)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setColor(0xFF22C55E.toInt())
            .setContentTitle(titulo)
            .setContentText(resumo)
            .setStyle(Notification.BigTextStyle().bigText(quem + resumo))
            .setNumber(total)
            // Alerta de novo quando a quantidade sobe (mesma notificacao, sem empilhar); reconstruir sem aviso novo fica quieto.
            .setOnlyAlertOnce(!alertar)
            .setContentIntent(pi(true))
            .setOngoing(true)
            .build()
    }

    private fun atualizaNotif(ultTitulo: String = "", ultTexto: String = "", alertar: Boolean = false) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, montaNotif(ultTitulo, ultTexto, alertar))
        } catch (e: Exception) { }
    }

    override fun onDestroy() {
        run = false
        th?.interrupt()
        super.onDestroy()
    }

    companion object {
        const val CH_AV = "avisos"
        const val CH_SV = "servico"
        const val NOTIF_ID = 1
    }
}
