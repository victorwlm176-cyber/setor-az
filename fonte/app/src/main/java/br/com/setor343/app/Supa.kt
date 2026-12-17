package br.com.setor343.app

import java.net.HttpURLConnection
import java.net.URL

object Supa {
    private const val BASE = "https://dwqhhhrsfnjnpbzlzabk.supabase.co"
    // Chave publica anon do projeto; nunca usar service_role no aplicativo.
    private const val KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImR3cWhoaHJzZm5qbnBiemx6YWJrIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTY0MTU4NjMsImV4cCI6MjExMTk5MTg2M30.t3F7yt97GbkI8_3cZTF-d8Zl71vVu8aSpaMytGgOjYg"

    // Somente os caminhos que a interface usa; recusa "..", barras invertidas e fragmentos.
    fun allowed(path: String): Boolean {
        if (path.contains("..") || path.contains('\\') || path.contains('#')) return false
        return path == "/rest/v1/avisos" ||
            path.startsWith("/rest/v1/avisos?") ||
            path == "/rest/v1/projetos" ||
            path.startsWith("/rest/v1/projetos?") ||
            path == "/rest/v1/materiais" ||
            path.startsWith("/rest/v1/materiais?") ||
            path == "/rest/v1/materiais_setor" ||
            path.startsWith("/rest/v1/materiais_setor?") ||
            path == "/rest/v1/conjuntos_setor" ||
            path.startsWith("/rest/v1/conjuntos_setor?") ||
            path == "/rest/v1/carros_setor" ||
            path.startsWith("/rest/v1/carros_setor?") ||
            path == "/rest/v1/rpc/carro_salvar" ||
            path == "/rest/v1/rpc/carro_remover" ||
            path == "/rest/v1/rpc/conj_salvar" ||
            path == "/rest/v1/rpc/conj_remover" ||
            path == "/rest/v1/pc_envios" ||
            path.startsWith("/rest/v1/pc_envios?") ||
            path == "/rest/v1/rpc/conta_criar" ||
            path == "/rest/v1/rpc/conta_entrar" ||
            path == "/rest/v1/rpc/conta_redefinir" ||
            path == "/rest/v1/rpc/conta_trocar_senha" ||
            path == "/rest/v1/rpc/set_imp_pc" ||
            path == "/rest/v1/rpc/del_pc" ||
            path == "/rest/v1/rpc/del_projeto" ||
            path == "/rest/v1/rpc/ren_projeto" ||
            path == "/rest/v1/rpc/edit_projeto" ||
            path == "/rest/v1/rpc/reg_membro" ||
            path == "/rest/v1/rpc/list_lideres" ||
            path == "/rest/v1/rpc/edit_material_id" ||
            path == "/rest/v1/rpc/del_material_id" ||
            path == "/rest/v1/rpc/upd_material_setor" ||
            path == "/rest/v1/rpc/list_membros" ||
            path == "/rest/v1/rpc/pc_status" ||
            path == "/rest/v1/rpc/pc_pedir" ||
            path == "/rest/v1/rpc/pc_sessao" ||
            path == "/rest/v1/rpc/pc_encerrar" ||
            path == "/rest/v1/rpc/pc_texto_enviar" ||
            path == "/rest/v1/rpc/set_rem_ms" ||
            path == "/rest/v1/rpc/set_rem" ||
            path == "/rest/v1/rpc/upd_aviso" ||
            path == "/rest/v1/rpc/setor_listar" ||
            path == "/rest/v1/rpc/setor_salvar" ||
            path == "/rest/v1/rpc/ia_analisar" ||
            path == "/rest/v1/rpc/ia_confirmar" ||
            path == "/rest/v1/rpc/ia_decidir" ||
            path == "/rest/v1/rpc/ia_regra_ativar" ||
            path == "/rest/v1/rpc/ia_regra_salvar" ||
            path == "/rest/v1/rpc/ia_sync" ||
            path == "/rest/v1/rpc/set_ok"
    }

    fun call(method: String, path: String, body: String): Pair<Int, String> {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10000
            c.readTimeout = 12000
            c.setRequestProperty("apikey", KEY)
            c.setRequestProperty("Authorization", "Bearer " + KEY)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Prefer", "return=minimal")
            if (method != "GET" && body.isNotEmpty()) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val st = c.responseCode
            val stream = if (st < 400) c.inputStream else c.errorStream
            val tx = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Pair(st, tx)
        } finally {
            c.disconnect()
        }
    }
}
