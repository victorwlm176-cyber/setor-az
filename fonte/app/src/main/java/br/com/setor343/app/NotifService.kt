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

    private fun pi(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun piPor(id: Int, por: String): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("por", por)
        return PendingIntent.getActivity(this, 100 + id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = Notification.Builder(this, CH_SV)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Setor AZ")
            .setContentText(if (getSharedPreferences("s343", MODE_PRIVATE).getBoolean("pckeep", false)) "Conectado ao computador" else "Recebendo avisos do setor")
            .setContentIntent(pi())
            .setOngoing(true)
            .build()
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
            "/rest/v1/avisos?select=id,tipo,por,dia,g,qtd,mat,cod,ts&id=gt.$last$fSetor&order=id.asc&limit=50",
            ""
        )
        if (r.first != 200) return true
        val a = JSONArray(r.second)
        if (a.length() == 0) return true
        val me = p.getString("name", "") ?: ""
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR"))
        var mx = last
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val id = o.getLong("id")
            if (id > mx) mx = id
            if (MainActivity.visible) continue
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
            notifyAviso(id.toInt(), title, text, por)
        }
        p.edit().putLong("last", mx).apply()
        return true
    }

    private fun notifyAviso(id: Int, title: String, text: String, por: String) {
        val n = Notification.Builder(this, CH_AV)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(piPor(id, por))
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(1000 + id, n)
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
    }
}
