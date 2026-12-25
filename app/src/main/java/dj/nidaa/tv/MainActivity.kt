package dj.nidaa.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Activité unique : l'écran web Nidaa (PWA) dans un WebView plein écran, en mode kiosque.
 *
 * Raison d'être de l'enveloppe native : autoriser la lecture audio sans geste utilisateur
 * (son de l'adhan), garder l'écran allumé, démarrer au boot et verrouiller la télécommande.
 */
class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var webContainer: FrameLayout
    private lateinit var fallback: View
    private lateinit var fallbackUrl: TextView
    private var webView: WebView? = null
    private val settingsDialog by lazy { SettingsDialog(this) }
    private val assetLoader by lazy { LocalSite.loader(this) }

    /** Vrai tant que le dernier chargement de la page principale a échoué. */
    private var pageFailed = false

    /** Erreur vue pendant le chargement en cours (remise à zéro à chaque onPageStarted). */
    private var loadError = false

    private val backPresses = ArrayDeque<Long>()
    private var okLongPressFired = false

    private val retryRunnable = Runnable { if (pageFailed) loadScreen() }
    private val okLongPressRunnable = Runnable {
        okLongPressFired = true
        openSettings()
    }
    private val unlockAudioRunnable = object : Runnable {
        override fun run() {
            webView?.evaluateJavascript(UNLOCK_AUDIO_JS, null)
            handler.postDelayed(this, UNLOCK_AUDIO_PERIOD_MS)
        }
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var usbReceiver: BroadcastReceiver? = null
    private var autoScanned = false

    // ------------------------------------------------------------------ cycle de vie

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        setContentView(R.layout.activity_main)
        webContainer = findViewById(R.id.web_container)
        fallback = findViewById(R.id.fallback)
        fallbackUrl = findViewById(R.id.fallback_url)

        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)

        applyImmersive()
        registerNetworkCallback()
        registerUsbReceiver()
        loadScreen()
        handler.postDelayed({ checkWebViewVersion() }, 4000)
        handler.postDelayed({ runDiagnostic() }, 15000)
    }

    private fun webViewVersionName(): String {
        return try {
            if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.let { it.packageName + " " + it.versionName } ?: "inconnu"
            else {
                var v = "inconnu"
                for (pkg in listOf("com.google.android.webview", "com.android.webview", "com.android.chrome")) {
                    try { v = pkg + " " + packageManager.getPackageInfo(pkg, 0).versionName; break } catch (e: Exception) { }
                }
                v
            }
        } catch (e: Exception) { "inconnu" }
    }

    /** 15 s après l'ouverture : si l'écran est resté vide, on essaie le rendu simple, puis on affiche un diagnostic à photographier. */
    private fun runDiagnostic() {
        val v = webView ?: return
        val js = "(function(){try{var r=document.getElementById('root');var ok=r&&r.children.length>0&&(document.body.innerText||'').length>20;return (ok?'OK':'VIDE')+' | '+((window.__errs||[]).slice(0,3).join(' ; ')||'aucune erreur')+' | '+navigator.userAgent}catch(e){return 'VIDE | '+e}})()"
        try {
            v.evaluateJavascript(js) { res ->
                val r = (res ?: "").trim('"')
                if (r.startsWith("OK")) return@evaluateJavascript
                val prefs = getSharedPreferences("nidaa_box", MODE_PRIVATE)
                if (!prefs.getBoolean("soft", false)) {
                    prefs.edit().putBoolean("soft", true).apply()
                    destroyWebView()
                    loadScreen()
                    handler.postDelayed({ runDiagnostic() }, 15000)
                } else {
                    showDiagnostic(r)
                }
            }
        } catch (e: Throwable) { showDiagnostic("VIDE | " + e) }
    }

    /** Le moteur réellement utilisé est dans l'user-agent (« Chrome/NN ») ; sous 61, l'écran ne peut pas s'afficher. */
    private fun conseilMoteur(r: String): String {
        val m = Regex("Chrome/(\\d+)").find(r) ?: return ""
        val v = m.groupValues[1].toIntOrNull() ?: return ""
        if (v >= 61) return ""
        return "\n\nLe moteur web réellement utilisé est trop ancien (Chrome " + v + ").\nSolution : Paramètres › Applications › Chrome › Désactiver (ou Options pour les développeurs › Implémentation WebView › Android System WebView), puis relancez Nidaa Box."
    }

    private fun showDiagnostic(r: String) {
        try {
            val root = findViewById<FrameLayout>(R.id.root)
            val t = TextView(this)
            t.setTextColor(Color.WHITE)
            t.setBackgroundColor(Color.parseColor("#E6070b16"))
            t.textSize = 18f
            t.setPadding(48, 36, 48, 36)
            t.text = "Nidaa Box — diagnostic (photographiez cet écran)\n\n" +
                "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · " + Build.MANUFACTURER + " " + Build.MODEL + "\n" +
                "Moteur web : " + webViewVersionName() + "\n" +
                "App : " + BuildConfig.VERSION_NAME + " · rendu simple essayé\n\n" +
                r.replace("\\n", " ").take(900) + conseilMoteur(r)
            root.addView(t, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } catch (e: Throwable) { }
    }

    /** Box anciennes : l'écran demande un moteur web (Android System WebView) version 61 ou plus. */
    private fun checkWebViewVersion() {
        try {
            val name: String? = if (Build.VERSION.SDK_INT >= 26) {
                WebView.getCurrentWebViewPackage()?.versionName
            } else {
                var v: String? = null
                for (pkg in listOf("com.google.android.webview", "com.android.webview", "com.android.chrome")) {
                    try { v = packageManager.getPackageInfo(pkg, 0).versionName; break } catch (e: Exception) { }
                }
                v
            }
            val major = name?.substringBefore('.')?.toIntOrNull() ?: return
            if (major >= 61) return
            AlertDialog.Builder(this)
                .setTitle("Mise à jour nécessaire")
                .setMessage("Le moteur web de cette box est trop ancien (version " + major + ").\n\nMettez à jour « Android System WebView » (ou Google Chrome) depuis le Play Store de la box, puis relancez Nidaa.")
                .setPositiveButton("OK", null)
                .show()
        } catch (e: Exception) { }
    }

    override fun onResume() {
        super.onResume()
        if (waitingPermissionReturn) {
            waitingPermissionReturn = false
            if (canReadUsbDirectly()) handler.postDelayed({ importFromUsb(interactive = true) }, 800)
        }
        applyImmersive()
        webView?.onResume()
        webView?.resumeTimers()
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        settingsDialog.dismiss()
        unregisterNetworkCallback()
        unregisterUsbReceiver()
        destroyWebView()
        super.onDestroy()
    }

    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // ------------------------------------------------------------------ WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(this)
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        view.setBackgroundColor(Color.parseColor("#070b16"))
        // Nidaa Box : rendu « simple » (logiciel) si le rendu matériel a laissé un écran vide (box à GPU faible)
        if (getSharedPreferences("nidaa_box", MODE_PRIVATE).getBoolean("soft", false)) view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.overScrollMode = View.OVER_SCROLL_NEVER
        view.isLongClickable = false
        view.isHapticFeedbackEnabled = false
        view.setOnLongClickListener { true } // pas de menu de sélection de texte

        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            // Indispensable : le son de l'adhan doit partir sans clic ni télécommande.
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            textZoom = 100
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            userAgentString = userAgentString + " NidaaTV/" + BuildConfig.VERSION_NAME
        }
        CookieManager.getInstance().setAcceptCookie(true)

        view.addJavascriptInterface(
            NidaaBridge(onReload = { runOnUiThread { loadScreen() } }),
            NidaaBridge.NAME,
        )
        view.webViewClient = ScreenWebViewClient()
        view.webChromeClient = ScreenChromeClient()
        return view
    }

    private fun ensureWebView(): WebView? {
        webView?.let { return it }
        return try {
            createWebView().also {
                webContainer.addView(it)
                webView = it
                it.requestFocus()
            }
        } catch (e: Throwable) {
            // WebView système absent ou en cours de mise à jour : on réessaiera.
            Log.e(TAG, "Impossible de créer le WebView", e)
            null
        }
    }

    private fun destroyWebView() {
        val view = webView ?: return
        webView = null
        try {
            webContainer.removeView(view)
            view.stopLoading()
            view.removeJavascriptInterface(NidaaBridge.NAME)
            view.webChromeClient = null
            view.destroy()
        } catch (e: Throwable) {
            Log.w(TAG, "Erreur à la destruction du WebView", e)
        }
    }

    /** (Re)charge l'URL configurée. Appelée au démarrage, au réessai, depuis les réglages et le pont JS. */
    fun loadScreen() {
        handler.removeCallbacks(retryRunnable)
        val url = Prefs.screenUrl(this)
        fallbackUrl.text = url
        val view = ensureWebView()
        if (view == null) {
            showFallback()
            return
        }
        Log.i(TAG, "Chargement de $url")
        view.loadUrl(url)
    }

    private fun showFallback() {
        pageFailed = true
        handler.removeCallbacks(unlockAudioRunnable)
        webView?.visibility = View.INVISIBLE
        fallback.visibility = View.VISIBLE
        handler.removeCallbacks(retryRunnable)
        handler.postDelayed(retryRunnable, RETRY_DELAY_MS)
    }

    private fun showWeb() {
        pageFailed = false
        handler.removeCallbacks(retryRunnable)
        fallback.visibility = View.GONE
        webView?.let {
            it.visibility = View.VISIBLE
            if (!settingsDialog.isShowing) it.requestFocus()
        }
        handler.removeCallbacks(unlockAudioRunnable)
        handler.post(unlockAudioRunnable)
    }

    /** « Vider le cache et dissocier » : efface toutes les données web (jeton d'appairage compris). */
    fun clearDataAndReload() {
        try {
            webView?.apply {
                stopLoading()
                clearCache(true)
                clearHistory()
                clearFormData()
            }
            WebStorage.getInstance().deleteAllData() // localStorage, IndexedDB, Cache Storage, service workers
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (e: Throwable) {
            Log.w(TAG, "Erreur pendant l'effacement des données", e)
        }
        // WebView neuf : aucune donnée en mémoire ne survit à l'effacement.
        destroyWebView()
        Toast.makeText(this, R.string.clear_done, Toast.LENGTH_SHORT).show()
        loadScreen()
    }

    fun quit() {
        finishAndRemoveTask()
    }

    fun onSettingsClosed() {
        applyImmersive()
        if (!pageFailed) webView?.requestFocus()
    }

    private fun isSameOrigin(target: Uri): Boolean {
        val base = Uri.parse(Prefs.screenUrl(this))
        fun port(u: Uri) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
        return target.scheme.equals(base.scheme, ignoreCase = true) &&
            target.host.equals(base.host, ignoreCase = true) &&
            port(target) == port(base)
    }

    private inner class ScreenWebViewClient : WebViewClient() {

        /**
         * Version autonome : l'écran est servi depuis l'APK ; tout accès à internet est refusé
         * (les horaires et contenus n'arrivent que par la clé USB).
         */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            if (LocalSite.isLocal(url)) return assetLoader.shouldInterceptRequest(url)
            val scheme = url.scheme?.lowercase()
            if (scheme == "data" || scheme == "blob") return null
            return LocalSite.blocked()
        }

        /** Kiosque : la page principale ne quitte jamais l'origine de l'écran. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            return blockIfForeign(request.url)
        }

        @Deprecated("Variante utilisée avant Android 7")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            blockIfForeign(Uri.parse(url))

        private fun blockIfForeign(target: Uri): Boolean {
            if (isSameOrigin(target)) return false
            Log.w(TAG, "Navigation hors origine bloquée : $target")
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            // La page d'erreur interne de Chromium ne doit pas effacer l'échec en cours.
            if (url == null || !url.startsWith("chrome-error://")) loadError = false
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (view !== webView) return
            if (loadError) showFallback() else {
                showWeb()
                pushLocalLook()
                if (!autoScanned) {
                    autoScanned = true
                    handler.postDelayed({ importFromUsb(interactive = false) }, AUTO_SCAN_MS)
                }
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame || view !== webView) return
            Log.w(TAG, "Échec du chargement (${error.errorCode} ${error.description}) : ${request.url}")
            loadError = true
            showFallback()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            if (!request.isForMainFrame || view !== webView) return
            Log.w(TAG, "Erreur HTTP ${errorResponse.statusCode} : ${request.url}")
            loadError = true
            showFallback()
        }

        /** Processus de rendu tué (mémoire) ou planté : on recrée le WebView au lieu de laisser l'appli mourir. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            val crashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) detail.didCrash() else false
            Log.e(TAG, "Processus de rendu perdu (crash=$crashed) : recréation du WebView")
            if (view === webView) {
                destroyWebView()
                handler.post { loadScreen() }
            } else {
                try {
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.destroy()
                } catch (e: Throwable) {
                    Log.w(TAG, "Erreur à la destruction d'un ancien WebView", e)
                }
            }
            return true
        }
    }

    private inner class ScreenChromeClient : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            val text = "${message.message()} (${message.sourceId()}:${message.lineNumber()})"
            when (message.messageLevel()) {
                ConsoleMessage.MessageLevel.ERROR -> Log.e(TAG, text)
                ConsoleMessage.MessageLevel.WARNING -> Log.w(TAG, text)
                ConsoleMessage.MessageLevel.DEBUG -> Log.d(TAG, text)
                else -> Log.i(TAG, text)
            }
            return true
        }
    }


    // ------------------------------------------------------------------ clé USB (mode autonome)

    private fun registerUsbReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val path = intent.data?.path ?: return
                Log.i(TAG, "Clé USB montée : $path")
                handler.postDelayed({ importFromVolume(path) }, USB_SETTLE_MS)
            }
        }
        try {
            val filter = IntentFilter(Intent.ACTION_MEDIA_MOUNTED).apply { addDataScheme("file") }
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            usbReceiver = receiver
        } catch (e: Exception) {
            Log.w(TAG, "Détection des clés USB indisponible", e)
        }
    }

    private fun unregisterUsbReceiver() {
        val receiver = usbReceiver ?: return
        usbReceiver = null
        try { unregisterReceiver(receiver) } catch (e: Exception) { }
    }

    /** Lecture directe de la clé possible ? (permission « stockage » accordée, ou « accès à tous les fichiers »). */
    fun canReadUsbDirectly(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager())

    private var pendingInteractive = false
    private var askedOnce = false
    private var usbDialog: AlertDialog? = null

    /** Clé branchée pendant que l'appli tourne : on importe le fichier le plus récent. */
    private fun importFromVolume(@Suppress("UNUSED_PARAMETER") path: String) = importFromUsb(interactive = false, force = true)

    /**
     * Cherche les fichiers .nidaa sur toutes les clés USB (et dans Download de la box), SANS sélecteur système.
     * interactive = demandé par l'utilisateur (messages + liste de choix) ; force = importer même un fichier déjà importé.
     */
    fun importFromUsb(interactive: Boolean, force: Boolean = interactive) {
        if (!canReadUsbDirectly()) {
            if (!interactive && askedOnce) return
            askedOnce = true
            pendingInteractive = interactive
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        Thread {
            val files = try { UsbImport.findAll(UsbImport.volumeRoots(this)) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                when {
                    files.isEmpty() -> { if (interactive) Toast.makeText(this, R.string.usb_no_file, Toast.LENGTH_LONG).show() else Unit }
                    files.size == 1 || !interactive -> {
                        val f = files[0]
                        val prefs = getSharedPreferences("nidaa_usb", Context.MODE_PRIVATE)
                        val stamp = f.lastModified().toString() + ":" + f.length()
                        if (force || prefs.getString("last", null) != stamp) {
                            prefs.edit().putString("last", stamp).apply()
                            importFile(f)
                        }
                    }
                    else -> chooseFile(files)
                }
            }
        }.start()
    }

    private fun importFile(f: File) {
        Thread {
            try { deliverImport(UsbImport.readFile(f)) } catch (e: Exception) {
                Log.w(TAG, "Lecture de la clé impossible", e)
                runOnUiThread { Toast.makeText(this, R.string.usb_bad_file, Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    /** Plusieurs fichiers : petite liste navigable à la télécommande (le plus récent en premier). */
    private fun chooseFile(files: List<File>) {
        val fmt = java.text.SimpleDateFormat("d MMM yyyy HH:mm", java.util.Locale.FRANCE)
        val labels = files.map { it.name + "   ·   " + fmt.format(java.util.Date(it.lastModified())) + "   ·   " + (it.parentFile?.name ?: "") }.toTypedArray()
        usbDialog?.dismiss()
        usbDialog = AlertDialog.Builder(this)
            .setTitle(R.string.usb_choose_title)
            .setItems(labels) { d, which ->
                d.dismiss()
                val f = files[which]
                getSharedPreferences("nidaa_usb", Context.MODE_PRIVATE).edit().putString("last", f.lastModified().toString() + ":" + f.length()).apply()
                importFile(f)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ thème / mise en page choisis sur la box

    fun localLook(key: String): String? = getSharedPreferences("nidaa_look", Context.MODE_PRIVATE).getString(key, null)

    /** Enregistre le choix (null = revenir au réglage du back-office) et l'applique tout de suite à l'écran. */
    fun setLocalLook(key: String, value: String?) {
        val prefs = getSharedPreferences("nidaa_look", Context.MODE_PRIVATE).edit()
        if (value == null) prefs.remove(key) else prefs.putString(key, value)
        prefs.apply()
        handler.postDelayed({ pushLocalLook() }, 50)
    }

    /** Recopie le choix de la box dans la page (localStorage « nidaa.local »), lu par l'écran à chaque seconde. */
    fun pushLocalLook() {
        val theme = localLook("theme")
        val layout = localLook("layout")
        val json = org.json.JSONObject().apply {
            if (theme != null) put("theme", theme)
            if (layout != null) put("layout", layout)
        }.toString()
        val js = if (theme == null && layout == null) "try{localStorage.removeItem('nidaa.local')}catch(e){}"
        else "try{localStorage.setItem('nidaa.local'," + org.json.JSONObject.quote(json) + ")}catch(e){}"
        webView?.evaluateJavascript(js, null)
    }

    /** Permission refusée (ou bloquée par Android) : on explique et on ouvre directement la page des autorisations de l'appli. */
    private fun explainStoragePermission() {
        AlertDialog.Builder(this, R.style.Theme_Nidaa_Dialog)
            .setTitle("Autoriser la lecture de la clé USB")
            .setMessage("Android bloque l'accès aux fichiers pour Nidaa Box.\n\nDans la page qui va s'ouvrir : Autorisations → Fichiers et contenus multimédias (ou Stockage) → Autoriser.\nRevenez ensuite (touche Retour) : la clé sera lue automatiquement.")
            .setPositiveButton("Ouvrir les autorisations") { _, _ -> openAppPermissions() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private var waitingPermissionReturn = false

    private fun openAppPermissions() {
        try {
            waitingPermissionReturn = true
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            waitingPermissionReturn = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) openAllFilesAccess()
            else Toast.makeText(this, "Ouvrez Paramètres → Applications → Nidaa Box → Autorisations → Stockage", Toast.LENGTH_LONG).show()
        }
    }

    /** Sélecteur de fichier système (fonctionne sans aucune permission, navigable à la télécommande). */
    fun pickImportFile() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQ_PICK)
        } catch (e: Exception) {
            explainStoragePermission()
        }
    }

    /** Ouvre le réglage Android « Accès à tous les fichiers » (Android 11+) pour l'import automatique. */
    fun openAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            pendingInteractive = true
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (e2: Exception) {
                Toast.makeText(this, R.string.usb_access_missing, Toast.LENGTH_LONG).show()
            }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            try {
                deliverImport(UsbImport.readUri(this, uri))
            } catch (e: Exception) {
                Log.w(TAG, "Fichier illisible", e)
                runOnUiThread { Toast.makeText(this, R.string.usb_bad_file, Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_STORAGE) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            importFromUsb(interactive = pendingInteractive, force = true)
        } else if (pendingInteractive) {
            explainStoragePermission()
        }
    }

    // ------------------------------------------------------------------ mise à jour par internet (à la demande)

    private var netDialog: AlertDialog? = null

    /** Box branchée quelques minutes sur un partage de connexion : horaires + nouvelle version de l'écran. */
    fun updateFromInternet() {
        val msg = TextView(this).apply {
            setPadding(56, 36, 56, 24)
            textSize = 20f
            setLineSpacing(0f, 1.25f)
            text = "Connexion à internet…"
        }
        netDialog?.dismiss()
        val dlg = AlertDialog.Builder(this, R.style.Theme_Nidaa_Dialog)
            .setTitle("Mise à jour par internet")
            .setView(msg)
            .setCancelable(false)
            .setPositiveButton("OK", null)
            .create()
        netDialog = dlg
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
        Thread {
            val lines = mutableListOf<String>()
            var data: OnlineUpdate.Data? = null
            if (OnlineUpdate.hasKey(this)) {
                runOnUiThread { msg.text = "Téléchargement des horaires et des annonces…" }
                try {
                    data = OnlineUpdate.fetchData(this)
                    lines.add("✓ Horaires, annonces et réglages à jour")
                } catch (e: Exception) {
                    Log.w(TAG, "Mise à jour des données impossible", e)
                    lines.add("✗ Horaires : " + explainNet(e))
                }
            } else {
                lines.add("• Horaires : préparez une fois une nouvelle clé USB dans le back-office (elle contient la clé de mise à jour), branchez-la, puis réessayez")
            }
            runOnUiThread { msg.text = lines.joinToString("\n") + "\n\nMise à jour de l'écran…" }
            var screenNew = false
            try {
                screenNew = OnlineUpdate.updateScreen(this)
                lines.add(if (screenNew) "✓ Nouvelle version de l'écran installée" else "✓ L'écran est déjà à la dernière version")
            } catch (e: Exception) {
                Log.w(TAG, "Mise à jour de l'écran impossible", e)
                lines.add("✗ Écran : " + explainNet(e))
            }
            runOnUiThread {
                val d = data
                if (d != null) {
                    if (d.serverTimeMs > 0) webView?.evaluateJavascript("try{window.__NCLK&&window.__NCLK.set(" + d.serverTimeMs + ",'server')}catch(e){}", null)
                    deliverImport(d.nidaaJson)
                }
                val ok = d != null || screenNew || lines.any { it.startsWith("✓") }
                msg.text = lines.joinToString("\n") + if (ok) "\n\nVous pouvez couper internet : l'écran reste à jour." else ""
                dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
                dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
                if (screenNew) handler.postDelayed({ loadScreen() }, if (d != null) 10_000L else 500L)
            }
        }.start()
    }

    private fun explainNet(e: Exception): String = when {
        e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException ->
            "pas d'internet sur la box (vérifiez le Wi-Fi / le partage de connexion)"
        e.message == "no_key" -> "clé de mise à jour absente"
        e.message == "no_function" -> "le serveur n'est pas encore prêt (script SQL à installer)"
        e.message == "bad_screen" || e.message == "bad_index" -> "version de l'écran introuvable"
        else -> e.message ?: "erreur inconnue"
    }

    /** Revient à l'écran intégré à l'APK (annule les versions téléchargées). */
    fun resetDownloadedScreen() {
        OnlineUpdate.resetScreen(this)
        loadScreen()
    }

    /** Transmet le fichier à la page de l'écran, qui l'enregistre et affiche « Mise à jour terminée ». */
    private fun deliverImport(json: String) {
        if (!UsbImport.looksValid(json)) {
            runOnUiThread { Toast.makeText(this, R.string.usb_bad_file, Toast.LENGTH_LONG).show() }
            return
        }
        OnlineUpdate.rememberFrom(this, json)
        NidaaBridge.pendingImport = json
        runOnUiThread {
            val view = webView
            if (view == null || pageFailed) {
                Toast.makeText(this, R.string.usb_screen_not_ready, Toast.LENGTH_LONG).show()
                return@runOnUiThread
            }
            view.evaluateJavascript(PULL_IMPORT_JS) { result ->
                if (result != "true") {
                    Log.w(TAG, "La page n'a pas pris l'import : $result")
                    Toast.makeText(this, R.string.usb_screen_old, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ------------------------------------------------------------------ réseau

    private fun registerNetworkCallback() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Ne recharge QUE si la page avait échoué : une page qui fonctionne n'est jamais rechargée.
                handler.post {
                    if (pageFailed && !isFinishing) {
                        Log.i(TAG, "Réseau de retour : nouvelle tentative")
                        loadScreen()
                    }
                }
            }
        }
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            manager.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Suivi du réseau indisponible", e)
        }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        try {
            (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
                ?.unregisterNetworkCallback(callback)
        } catch (e: Exception) {
            Log.w(TAG, "Désinscription du suivi réseau impossible", e)
        }
    }

    // ------------------------------------------------------------------ télécommande

    /**
     * Kiosque : BACK seul ne fait rien. Le menu de réglages s'ouvre par
     * MENU, par un appui long (2 s) sur OK, ou par 5 appuis sur BACK en moins de 3 s.
     * (Quand le menu est ouvert, c'est sa propre fenêtre qui reçoit les touches.)
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP) onBackPressedOnce()
                return true
            }

            KeyEvent.KEYCODE_MENU -> {
                if (event.action == KeyEvent.ACTION_UP) openSettings()
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) {
                        okLongPressFired = false
                        handler.removeCallbacks(okLongPressRunnable)
                        handler.postDelayed(okLongPressRunnable, OK_LONG_PRESS_MS)
                    } else {
                        // OK maintenu : les répétitions ne vont pas à la page (sinon « 3 appuis sur OK » ouvre le réglage de l'heure)
                        return true
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(okLongPressRunnable)
                    if (okLongPressFired) {
                        okLongPressFired = false
                        return true
                    }
                    // Nidaa Box : certaines box ne transmettent pas OK à la page ; on valide aussi le réglage de l'heure d'ici.
                    try { webView?.evaluateJavascript("window.__nidaaOkNative&&window.__nidaaOkNative()", null) } catch (e: Throwable) { }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun onBackPressedOnce() {
        val now = SystemClock.uptimeMillis()
        backPresses.addLast(now)
        while (backPresses.isNotEmpty() && now - backPresses.first() > BACK_WINDOW_MS) backPresses.removeFirst()
        if (backPresses.size >= BACK_COUNT) {
            backPresses.clear()
            openSettings()
        }
    }

    private fun openSettings() {
        handler.removeCallbacks(okLongPressRunnable)
        backPresses.clear()
        settingsDialog.show()
    }

    companion object {
        const val TAG = "NidaaTV"
        private const val RETRY_DELAY_MS = 30_000L
        private const val OK_LONG_PRESS_MS = 2_000L
        private const val BACK_COUNT = 5
        private const val BACK_WINDOW_MS = 3_000L
        private const val UNLOCK_AUDIO_PERIOD_MS = 15_000L
        private const val USB_SETTLE_MS = 1_500L
        private const val AUTO_SCAN_MS = 2_500L
        private const val REQ_PICK = 4101
        private const val REQ_STORAGE = 4102
        private const val PULL_IMPORT_JS =
            "(function(){try{return !!(window.__NIDAA_IMPORT_PULL&&window.__NIDAA_IMPORT_PULL());}catch(e){return false;}})()"

        /**
         * L'écran web ne « déverrouille » son AudioContext qu'après un événement pointerdown/keydown
         * (contrainte des navigateurs). Ici la lecture sans geste est autorisée par le WebView :
         * on émet donc un pointerdown synthétique pour que la page active le son d'elle-même.
         * Répété périodiquement car l'écouteur n'est posé qu'une fois l'écran appairé et affiché ;
         * sans effet une fois le son déverrouillé (la page retire alors son écouteur).
         */
        private const val UNLOCK_AUDIO_JS =
            "(function(){try{window.dispatchEvent(new Event('pointerdown'));}catch(e){}})();"
    }
}
