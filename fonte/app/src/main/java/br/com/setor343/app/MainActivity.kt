package br.com.setor343.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val host = "appassets.androidplatform.net"
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var pendingPerm: PermissionRequest? = null
    private var pendingCap = false
    private var camUri: Uri? = null
    private val reqImage = 7
    private val reqCam = 8

    companion object {
        @Volatile var visible = false
        @Volatile var avisosAbertos = false
    }

    private val page: ByteArray by lazy {
        val sb = StringBuilder()
        for (name in (assets.list("parts") ?: emptyArray()).sorted()) {
            sb.append(assets.open("parts/" + name).bufferedReader(Charsets.UTF_8).use { it.readText() })
            sb.append('\n')
        }
        sb.toString().toByteArray(Charsets.UTF_8)
    }

    private val UPD_JSON = "https://raw.githubusercontent.com/victorwlm176-cyber/setor-az/main/versao.json"
    private val SITE_URL = "https://victorwlm176-cyber.github.io/setor-az/"
    private val UPD_APK = "https://raw.githubusercontent.com/victorwlm176-cyber/setor-az/apk/MeuSetor.apk"

    private fun blocked() = WebResourceResponse(
        "text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0))
    )

    private val ocrRec by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private fun sendOcr(id: String, ok: Boolean, text: String) {
        runOnUiThread {
            web.evaluateJavascript("window.__ocrDone&&window.__ocrDone(" + JSONObject.quote(id) + "," + ok + "," + JSONObject.quote(text) + ")", null)
        }
    }

    private fun sendScan(ok: Boolean, text: String) {
        runOnUiThread {
            web.evaluateJavascript("window.__scanDone(" + ok + "," + JSONObject.quote(text) + ")", null)
        }
    }

    private fun isLeader(role: String) = role == "Supervisor" || role.startsWith("L")

    private fun iniciaServico() {
        try { startForegroundService(Intent(this, NotifService::class.java)) } catch (e: Exception) { }
    }

    private fun notifOk(): Boolean =
        (Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED) &&
            getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()

    private fun abreAjustesNotif() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (e: Exception) { }
    }

    // Inicia (Supervisor/Lider) ou para o servico de avisos. Nao depende de dialogo.
    private fun applyNotif() {
        val p = getSharedPreferences("s343", MODE_PRIVATE)
        val role = p.getString("role", "") ?: ""
        if (!isLeader(role)) {
            stopService(Intent(this, NotifService::class.java))
            if (role == "") web.postDelayed({ askCardIfNeeded() }, 600)
            return
        }
        iniciaServico()
        if (isLeader(role)) {
            web.postDelayed({ askCardIfNeeded() }, 600)
        } else if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            // Lider: so a notificacao comum (sem o cartao fixo, que e do Supervisor).
            try { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 9) } catch (e: Exception) { }
        }
    }

    // Primeira abertura (sem depender de login, funcao ou JS) e sempre que as notificacoes estiverem bloqueadas:
    // explica o cartao fixo e pede a permissao. "Agora nao" so adia nesta abertura.
    private fun askCardIfNeeded() {
        val p = getSharedPreferences("s343", MODE_PRIVATE)
        val role = p.getString("role", "") ?: ""
        val lead = role == "Supervisor" || role.startsWith("L")
        // Cartao nunca fica desligado sozinho: se o usuario quer (cardwant) e as notificacoes estao liberadas, religa.
        if (lead && p.getBoolean("cardwant", false) && !p.getBoolean("cardon", false) && notifOk() && p.getInt("cardcrash", 0) < 3) {
            p.edit().putBoolean("cardon", true).apply()
            iniciaServico()
        }
        // Quem nao e lider (ou ainda nao escolheu funcao) so recebe o pedido da permissao de notificacoes, sem cartao.
        val precisa = if (lead) (!p.getBoolean("cardask", false) || !notifOk()) else (role == "" && !notifOk())
        if (!precisa || isFinishing || askedRun || askingCard) return
        askingCard = true
        try {
            val msg = if (lead)
                "O Meu Setor mostra no celular um cartão fixo com os quadros dos setores (bolinha verde = novidade, ícone = falta de material). Ele precisa da permissão de notificações e de manter o serviço de avisos ativo: enquanto o aplicativo estiver ativo, o cartão aparece.\n\nSe você tocar em Agora não, o app continua funcionando e pergunta de novo na próxima abertura."
            else
                "O Meu Setor usa notificações para avisar novidades. Toque em Permitir para liberar. Se tocar em Agora não, o app funciona normalmente e pergunta de novo na próxima abertura."
            android.app.AlertDialog.Builder(this)
                .setTitle(if (lead) "Cartão fixo de avisos" else "Notificações")
                .setMessage(msg)
                .setCancelable(false)
                .setPositiveButton("Permitir") { _, _ ->
                    askingCard = false; askedRun = true
                    val e = p.edit().putBoolean("cardask", true)
                    if (lead) e.putBoolean("cardwant", true).putBoolean("cardon", true).putInt("cardcrash", 0)
                    e.apply()
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 9)
                    } else {
                        if (!notifOk()) {
                            android.widget.Toast.makeText(this, "Ative as notificações do Meu Setor para continuar.", android.widget.Toast.LENGTH_LONG).show()
                            abreAjustesNotif()
                        }
                        applyNotif()
                    }
                }
                .setNegativeButton("Agora não") { _, _ ->
                    // Adia so esta abertura: nao grava recusa permanente nem desliga o que o usuario ja quis.
                    askingCard = false; askedRun = true
                    applyNotif()
                }
                .show()
        } catch (e: Exception) { askingCard = false }
    }

    @Volatile private var askedRun = false
    @Volatile private var askingCard = false

    inner class AppBridge {
        // A pagina avisa quando a guia "Avisos do setor" esta aberta e visivel: so entao os avisos novos contam como vistos.
        @JavascriptInterface
        fun avisosAbertos(open: Boolean) {
            try {
                avisosAbertos = open
                if (open) {
                    val sp = getSharedPreferences("s343", MODE_PRIVATE)
                    if (sp.getInt("newcnt", 0) != 0) {
                        sp.edit().putInt("newcnt", 0).remove("newpor").remove("newset").remove("newfal").remove("newlast").apply()
                        startService(Intent(this@MainActivity, NotifService::class.java))
                    }
                }
            } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun pcKeep(on: Boolean) {
            try {
                getSharedPreferences("s343", MODE_PRIVATE).edit().putBoolean("pckeep", on).apply()
                val role = getSharedPreferences("s343", MODE_PRIVATE).getString("role", "") ?: ""
                if (on) {
                    startForegroundService(Intent(this@MainActivity, NotifService::class.java))
                } else if (!isLeader(role)) {
                    stopService(Intent(this@MainActivity, NotifService::class.java))
                }
            } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun scanj(b64: String) {
            try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp == null) { sendScan(false, ""); return }
                val img = InputImage.fromBitmap(bmp, 0)
                val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                rec.process(img)
                    .addOnSuccessListener { r ->
                        val arr = org.json.JSONArray()
                        for (b in r.textBlocks) for (l in b.lines) {
                            val bb = l.boundingBox ?: continue
                            val o = JSONObject()
                            o.put("t", l.text); o.put("x", bb.left); o.put("y", bb.top); o.put("w", bb.width()); o.put("h", bb.height())
                            arr.put(o)
                        }
                        sendScan(true, arr.toString())
                    }
                    .addOnFailureListener { sendScan(false, "") }
            } catch (e: Exception) {
                sendScan(false, "")
            }
        }

        @JavascriptInterface
        fun scan(b64: String) {
            try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp == null) { sendScan(false, ""); return }
                val img = InputImage.fromBitmap(bmp, 0)
                val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                rec.process(img)
                    .addOnSuccessListener { r -> sendScan(true, r.text) }
                    .addOnFailureListener { sendScan(false, "") }
            } catch (e: Exception) {
                sendScan(false, "")
            }
        }

        @JavascriptInterface
        fun ocr(id: String, b64: String) {
            try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp == null) { sendOcr(id, false, ""); return }
                val img = InputImage.fromBitmap(bmp, 0)
                ocrRec.process(img)
                    .addOnSuccessListener { r -> sendOcr(id, true, r.text) }
                    .addOnFailureListener { sendOcr(id, false, "") }
            } catch (e: Exception) {
                sendOcr(id, false, "")
            }
        }

        @JavascriptInterface
        fun net(id: String, method: String, path: String, body: String) {
            if (!Supa.allowed(path) || (method != "GET" && method != "POST")) {
                done(id, 0, "")
                return
            }
            Thread {
                try {
                    var r = Supa.call(method, path, body)
                    var n = 0
                    while (method == "GET" && (r.first == 0 || r.first >= 500) && n < 2) {
                        n++; Thread.sleep(1000L * n); r = Supa.call(method, path, body)
                    }
                    done(id, r.first, r.second)
                } catch (e: Exception) {
                    done(id, 0, "")
                }
            }.start()
        }

        @JavascriptInterface
        fun checkUpdate() {
            Thread {
                try {
                    val c = java.net.URL(UPD_JSON + "?t=" + System.currentTimeMillis()).openConnection() as java.net.HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false
                    c.setRequestProperty("Cache-Control", "no-cache, no-store"); c.setRequestProperty("Pragma", "no-cache")
                    val txt = if (c.responseCode == 200) c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } else ""
                    c.disconnect()
                    val j = JSONObject(txt)
                    val code = j.optLong("code", 0)
                    val ver = j.optString("version", "")
                    val notas = j.optString("notas", "")
                    runOnUiThread {
                        web.evaluateJavascript(
                            "window.S343updResult&&window.S343updResult(" + code + "," + JSONObject.quote(ver) + "," + JSONObject.quote(notas) + ")", null
                        )
                    }
                } catch (e: Exception) {
                    runOnUiThread { try { web.evaluateJavascript("window.S343updResult&&window.S343updResult(-1,'','')", null) } catch (x: Exception) { } }
                }
            }.start()
        }

        @JavascriptInterface
        fun clearCache() {
            runOnUiThread { try { web.clearCache(true) } catch (e: Exception) { } }
        }

        @JavascriptInterface
        fun openSite() {
            runOnUiThread {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SITE_URL))) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun openUpdate() {
            runOnUiThread {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UPD_APK))) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun appInfo(): String {
            // Cada campo e lido de forma independente: uma falha num deles nunca derruba a leitura inteira.
            val o = JSONObject()
            var notif = false
            try {
                val pi = packageManager.getPackageInfo(packageName, 0)
                val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
                o.put("v", pi.versionName ?: "").put("code", code)
            } catch (e: Throwable) { o.put("v", "").put("code", 0) }
            try { o.put("sdk", Build.VERSION.SDK_INT) } catch (e: Throwable) { }
            try {
                notif = Build.VERSION.SDK_INT < 33 ||
                    checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
            } catch (e: Throwable) { }
            o.put("notif", notif)
            try {
                o.put("bat", (getSystemService(POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName))
            } catch (e: Throwable) { o.put("bat", false) }
            try { o.put("inst", Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) } catch (e: Throwable) { o.put("inst", false) }
            try { o.put("cam", checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) } catch (e: Throwable) { o.put("cam", false) }
            try { o.put("card", notif && getSharedPreferences("s343", MODE_PRIVATE).getBoolean("cardon", false)) } catch (e: Throwable) { o.put("card", false) }
            return o.toString()
        }

        @JavascriptInterface
        fun askNotif() {
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 9)
            }
        }

        @JavascriptInterface
        fun openSettings(kind: String) {
            runOnUiThread {
                try {
                    val u = Uri.parse("package:$packageName")
                    val i = when (kind) {
                        "notif" -> Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                        "battery" -> Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        "install" -> Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, u)
                        else -> Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, u)
                    }
                    startActivity(i)
                } catch (e: Exception) {
                    try { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (e2: Exception) { }
                }
            }
        }

        @JavascriptInterface
        fun setRole(role: String, name: String) {
            val p = getSharedPreferences("s343", MODE_PRIVATE)
            val oldName = p.getString("name", "") ?: ""
            val oldRole = p.getString("role", "") ?: ""
            val ed = p.edit().putString("role", role).putString("name", name)
            // Trocou de pessoa ou de funcao: recomeca a contagem para nao notificar avisos antigos de uma vez.
            if (oldName != name || oldRole != role) ed.remove("last")
            ed.apply()
            runOnUiThread { applyNotif() }
        }

        @JavascriptInterface
        fun askCam() {
            runOnUiThread {
                try {
                    if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 14)
                } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun askCard() {
            getSharedPreferences("s343", MODE_PRIVATE).edit().putBoolean("cardask", false).putBoolean("cardwant", false).apply()
            runOnUiThread { askedRun = false; askCardIfNeeded() }
        }

        @JavascriptInterface
        fun setCard(on: Boolean) {
            val e = getSharedPreferences("s343", MODE_PRIVATE).edit().putBoolean("cardwant", on).putBoolean("cardon", on).putBoolean("cardask", true)
            if (on) e.putInt("cardcrash", 0)
            e.apply()
            runOnUiThread { if (on && !notifOk()) askCard() else iniciaServico() }
        }

        @JavascriptInterface
        fun setSetorInfo(json: String) {
            try {
                val arr = org.json.JSONArray(json)
                val sp = getSharedPreferences("s343", MODE_PRIVATE)
                val old = try { org.json.JSONArray(sp.getString("snames", "[]")) } catch (e: Exception) { org.json.JSONArray() }
                for (k in 0 until arr.length()) {
                    val o = arr.getJSONObject(k)
                    if (!o.has("p")) {
                        var pv = 0
                        for (q in 0 until old.length()) if (old.getJSONObject(q).optString("n") == o.optString("n")) pv = old.getJSONObject(q).optInt("p", 0)
                        o.put("p", pv)
                    }
                }
                val novo = arr.toString()
                if (novo != (sp.getString("snames", "") ?: "")) {
                    sp.edit().putString("snames", novo).putString("snday", java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())).apply()
                    runOnUiThread { applyNotif() }
                }
            } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun setSetores(csv: String) {
            val p = getSharedPreferences("s343", MODE_PRIVATE)
            val novo = csv.split(",").map { it.trim().replace(Regex("[^A-Za-z0-9._-]"), "") }.filter { it.isNotEmpty() }.distinct().sorted().joinToString(",")
            val velho = p.getString("setores", "") ?: ""
            if (novo != velho) p.edit().putString("setores", novo).remove("last").apply()
        }

        @JavascriptInterface
        fun saveFile(name: String, b64: String): String {
            return try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val where: String
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safe)
                        put(MediaStore.Downloads.MIME_TYPE, if (safe.endsWith(".zip")) "application/zip" else if (safe.endsWith(".html")) "text/html" else if (safe.endsWith(".txt")) "text/plain" else if (safe.endsWith(".csv")) "text/csv" else if (safe.endsWith(".docx")) "application/vnd.openxmlformats-officedocument.wordprocessingml.document" else if (safe.endsWith(".xlsx")) "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else if (safe.endsWith(".jpg") || safe.endsWith(".jpeg")) "image/jpeg" else if (safe.endsWith(".png")) "image/png" else if (safe.endsWith(".webp")) "image/webp" else if (safe.endsWith(".pdf")) "application/pdf" else "application/octet-stream")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                    contentResolver.openOutputStream(u)!!.use { it.write(bytes) }
                    where = "pasta Downloads"
                } else {
                    val d = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!
                    File(d, safe).writeBytes(bytes)
                    where = "Android/data/br.com.meusetor.painel/files/Download"
                }
                runOnUiThread { Toast.makeText(this@MainActivity, "Arquivo salvo: $safe", Toast.LENGTH_LONG).show() }
                "Arquivo salvo na $where: $safe"
            } catch (e: Exception) {
                "Não consegui salvar o arquivo."
            }
        }
    }

    private fun done(id: String, status: Int, text: String) {
        runOnUiThread {
            web.evaluateJavascript(
                "window.__netDone(" + JSONObject.quote(id) + "," + status + "," + JSONObject.quote(text) + ")", null
            )
        }
    }

    private fun openGallery(): Boolean {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        return try {
            startActivityForResult(Intent.createChooser(i, "Escolher imagem do projeto"), reqImage)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun openZip(): Boolean {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        return try {
            startActivityForResult(Intent.createChooser(i, "Escolher o backup (.zip)"), reqImage)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun openCamera(): Boolean {
        return try {
            val v = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "projeto_" + System.currentTimeMillis() + ".jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            }
            val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return false
            camUri = u
            val ci = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u)
            startActivityForResult(ci, reqCam)
            true
        } catch (e: Exception) {
            camUri = null
            false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSharedPreferences("s343", MODE_PRIVATE).edit().putBoolean("pckeep", false).apply()
        val azul = Color.parseColor("#1971C2")
        window.statusBarColor = azul
        window.navigationBarColor = azul

        web = WebView(this)
        val root = FrameLayout(this)
        root.setBackgroundColor(azul)
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    ins.systemWindowInsetLeft, ins.systemWindowInsetTop,
                    ins.systemWindowInsetRight, ins.systemWindowInsetBottom
                )
            }
            ins
        }
        root.requestApplyInsets()

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }
        web.addJavascriptInterface(AppBridge(), "AndroidApp")
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                chooser?.onReceiveValue(null)
                chooser = callback
                val zip = params.acceptTypes.any { it.contains("zip", true) }
                if (!zip && params.isCaptureEnabled && Build.VERSION.SDK_INT >= 23 &&
                    checkSelfPermission("android.permission.CAMERA") != PackageManager.PERMISSION_GRANTED) {
                    pendingCap = true
                    requestPermissions(arrayOf("android.permission.CAMERA"), 13)
                    return true
                }
                val ok = if (zip) openZip() else if (params.isCaptureEnabled) (openCamera() || openGallery()) else openGallery()
                if (!ok) chooser = null
                return ok
            }

            override fun onPermissionRequest(req: PermissionRequest) {
                runOnUiThread {
                    if (!req.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) { req.deny(); return@runOnUiThread }
                    if (Build.VERSION.SDK_INT < 23 || checkSelfPermission("android.permission.CAMERA") == PackageManager.PERMISSION_GRANTED) {
                        req.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                    } else {
                        pendingPerm?.deny()
                        pendingPerm = req
                        requestPermissions(arrayOf("android.permission.CAMERA"), 12)
                    }
                }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                dispararHome()
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                val sc = u.scheme ?: ""
                if (sc == "http" || sc == "https") {
                    if (u.host == host) {
                        val p = u.path ?: "/"
                        if (p == "/" || p == "/index.html") {
                            return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(page))
                        }
                        return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                    }
                    return blocked()
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.host != host
        }
        try { web.clearCache(true); web.settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE } catch (e: Exception) {}
        web.loadUrl("https://$host/index.html")
        abrirPor(intent)
    }

    @Volatile private var pendHome = 0L
    @Volatile private var pendSetor = ""

    private fun dispararHome() {
        val tok = pendHome
        if (tok == 0L) return
        web.evaluateJavascript("window.S343openHome&&window.S343openHome(0," + tok + "," + org.json.JSONObject.quote(pendSetor.replace(Regex("[^A-Za-z0-9._-]"), "")) + ")", null)
    }

    private fun abrirPor(i: Intent?) {
        if (i?.getBooleanExtra("home", false) == true) {
            i.removeExtra("home")
            // Pedido persistente: reenviado quando a pagina termina de carregar e em tentativas espacadas;
            // a pagina so executa uma vez por pedido (token) e so quando o usuario ja entrou.
            pendSetor = i.getStringExtra("setor") ?: ""
            i.removeExtra("setor")
            pendHome = System.currentTimeMillis()
            dispararHome()
            for (d in longArrayOf(800, 2500, 6000, 12000, 20000)) web.postDelayed({ dispararHome() }, d)
            return
        }
        val por = i?.getStringExtra("por") ?: return
        i.removeExtra("por")
        val q = org.json.JSONObject.quote(por)
        web.postDelayed({ web.evaluateJavascript("window.S343openFrom&&window.S343openFrom(" + q + ")", null) }, 800)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        abrirPor(intent)
    }

    override fun onResume() {
        super.onResume()
        web.postDelayed({ askCardIfNeeded(); if (notifOk() && isLeader(getSharedPreferences("s343", MODE_PRIVATE).getString("role", "") ?: "")) iniciaServico() }, 900)
        visible = true
    }

    override fun onPause() {
        visible = false
        avisosAbertos = false
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == reqImage) {
            val r = if (resultCode == RESULT_OK && data != null)
                WebChromeClient.FileChooserParams.parseResult(resultCode, data) else null
            chooser?.onReceiveValue(r)
            chooser = null
        } else if (requestCode == reqCam) {
            val u = camUri
            if (resultCode == RESULT_OK && u != null) {
                chooser?.onReceiveValue(arrayOf(u))
            } else {
                if (u != null) { try { contentResolver.delete(u, null, null) } catch (e: Exception) {} }
                chooser?.onReceiveValue(null)
            }
            chooser = null
            camUri = null
        } else {
            @Suppress("DEPRECATION")
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (requestCode == 9) {
            // Recusou a permissao: volta para a notificacao unica comum (cartao desligado), sem quebrar nada.
            if (!ok) {
                getSharedPreferences("s343", MODE_PRIVATE).edit().putBoolean("cardon", false).apply()
                if (isLeader(getSharedPreferences("s343", MODE_PRIVATE).getString("role", "") ?: "")) {
                    android.widget.Toast.makeText(this, "Ative as notificações do Meu Setor para ver o cartão.", android.widget.Toast.LENGTH_LONG).show()
                    abreAjustesNotif()
                }
            }
            iniciaServico()
        } else if (requestCode == 12) {
            val r = pendingPerm; pendingPerm = null
            if (r != null) { if (ok) r.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else r.deny() }
        } else if (requestCode == 13 && pendingCap) {
            pendingCap = false
            val good = if (ok) (openCamera() || openGallery()) else openGallery()
            if (!good) { chooser?.onReceiveValue(null); chooser = null }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("(function(){try{return window.S343back?(window.S343back()?'1':'0'):'0'}catch(e){return '0'}})()") { r ->
            if (r == null || !r.contains("1")) {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }
}
