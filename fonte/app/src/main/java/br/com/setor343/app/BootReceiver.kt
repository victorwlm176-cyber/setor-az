package br.com.setor343.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// Reinicia o servico de avisos (cartao fixo) depois de reiniciar o celular ou atualizar o app, se for Supervisor/Lider.
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        try {
            val p = c.getSharedPreferences("s343", Context.MODE_PRIVATE)
            val role = p.getString("role", "") ?: ""
            if (role == "Supervisor" || role.startsWith("L")) c.startForegroundService(Intent(c, NotifService::class.java))
        } catch (e: Throwable) { }
    }
}
