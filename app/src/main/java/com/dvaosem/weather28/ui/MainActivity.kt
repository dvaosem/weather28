package com.dvaosem.weather28.ui

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.webkit.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.dvaosem.weather28.R
import com.dvaosem.weather28.widget.WidgetConfigActivity
import com.dvaosem.weather28.widget.AlertPrefs
import com.dvaosem.weather28.widget.AlertScheduler
import android.webkit.JavascriptInterface

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var curtain: android.view.View
    private var curtainRun = 0
    private var lastBackAt = 0L
    @Volatile private var pendingUpdateUrl: String? = null

    private fun jsCall(fn: String, arg: String) {
        runOnUiThread {
            if (::webView.isInitialized) webView.evaluateJavascript("window.$fn&&window.$fn($arg)", null)
        }
    }
    private val locationPermissionRequest = 1001

    inner class AndroidBridge {
        /** Background of the theme used in the app, so that start and return have the same colour. */
        @JavascriptInterface
        fun setBackground(hex: String) {
            val c = try { android.graphics.Color.parseColor(hex) } catch (e: IllegalArgumentException) { return }
            getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("bg", c).apply()
            runOnUiThread {
                curtain.setBackgroundColor(c)
                window.decorView.setBackgroundColor(c)
                (webView.parent as? android.view.View)?.setBackgroundColor(c)
                webView.setBackgroundColor(c)
            }
        }

        @JavascriptInterface
        fun refreshAllWidgets() {
            val manager = android.appwidget.AppWidgetManager.getInstance(this@MainActivity)
            val ids = manager.getAppWidgetIds(
                android.content.ComponentName(this@MainActivity, com.dvaosem.weather28.widget.WeatherWidget::class.java)
            )
            runOnUiThread {
                for (id in ids) com.dvaosem.weather28.widget.WeatherWidget.updateWidget(this@MainActivity, manager, id)
            }
        }

        @JavascriptInterface
        fun openWidgetSettings() {
            val manager = AppWidgetManager.getInstance(this@MainActivity)
            val ids = manager.getAppWidgetIds(
                ComponentName(this@MainActivity, com.dvaosem.weather28.widget.WeatherWidget::class.java)
            )
            val widgetId = if (ids.isNotEmpty()) ids[0] else AppWidgetManager.INVALID_APPWIDGET_ID
            val intent = Intent(this@MainActivity, WidgetConfigActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                putExtra("from_app", true)
            }
            runOnUiThread { startActivity(intent) }
        }

        @JavascriptInterface
        fun hasWidget(): Boolean {
            val manager = AppWidgetManager.getInstance(this@MainActivity)
            val ids = manager.getAppWidgetIds(
                ComponentName(this@MainActivity, com.dvaosem.weather28.widget.WeatherWidget::class.java)
            )
            return ids.isNotEmpty()
        }

        @JavascriptInterface
        fun getAlertSettings(): String {
            val m = AlertPrefs.morningEnabled(this@MainActivity)
            val s = AlertPrefs.stormEnabled(this@MainActivity)
            val h = AlertPrefs.morningHour(this@MainActivity)
            return "{\"morning\":$m,\"storm\":$s,\"hour\":$h}"
        }

        @JavascriptInterface
        fun setAlerts(morning: Boolean, storm: Boolean, hour: Int, lat: Double, lon: Double, city: String) {
            AlertPrefs.setMorning(this@MainActivity, morning)
            AlertPrefs.setStorm(this@MainActivity, storm)
            AlertPrefs.setMorningHour(this@MainActivity, hour)
            if (lat != 0.0 && lon != 0.0) AlertPrefs.setLocation(this@MainActivity, lat, lon, city)
            // request notification permission on Android 13+
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this@MainActivity,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1002)
                }
            }
            AlertScheduler.reschedule(this@MainActivity)
        }

        @JavascriptInterface
        fun shareImage(base64: String) {
            // JS bridge beží mimo UI vlákna -> startActivity musí na UI vlákno
            runOnUiThread {
                try {
                    val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                    val dir = java.io.File(cacheDir, "shared").apply { mkdirs() }
                    val file = java.io.File(dir, "weather28.png")
                    java.io.FileOutputStream(file).use { it.write(bytes) }
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@MainActivity, "$packageName.fileprovider", file
                    )
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, com.dvaosem.weather28.widget.WidgetPrefs.localized(this@MainActivity).getString(R.string.share_title)))
                } catch (e: Exception) { e.printStackTrace() }
            }
        }

        @JavascriptInterface
        fun shareFile(name: String, mime: String, text: String) {
            runOnUiThread {
                try {
                    val dir = java.io.File(cacheDir, "shared").apply { mkdirs() }
                    val file = java.io.File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                    file.writeText(text, Charsets.UTF_8)
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@MainActivity, "$packageName.fileprovider", file
                    )
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, name))
                } catch (e: Exception) { e.printStackTrace() }
            }
        }

        @JavascriptInterface
        fun shareFileB64(name: String, mime: String, b64: String) {
            runOnUiThread {
                try {
                    val dir = java.io.File(cacheDir, "shared").apply { mkdirs() }
                    val file = java.io.File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                    file.writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@MainActivity, "$packageName.fileprovider", file
                    )
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, name))
                } catch (e: Exception) { e.printStackTrace() }
            }
        }

        private fun maybeAskNotifPerm() {
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this@MainActivity,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1002)
            }
        }

        @JavascriptInterface
        fun setMorningAlert(on: Boolean, h: Int, m: Int) {
            AlertPrefs.setMorning(this@MainActivity, on)
            AlertPrefs.setMorningHour(this@MainActivity, h)
            if (on) runOnUiThread { maybeAskNotifPerm() }
            AlertScheduler.reschedule(this@MainActivity)
        }

        @JavascriptInterface
        fun setSmartAlerts(on: Boolean, hour: Int, minute: Int, mask: Int) {
            AlertPrefs.setSmart(this@MainActivity, on, hour, minute, mask)
            if (on) runOnUiThread { maybeAskNotifPerm() }
            AlertScheduler.reschedule(this@MainActivity)
        }

        @JavascriptInterface
        fun testSmartAlert() {
            runOnUiThread { maybeAskNotifPerm() }
            val work = androidx.work.OneTimeWorkRequestBuilder<com.dvaosem.weather28.widget.WeatherAlertWorker>()
                .setInputData(androidx.work.workDataOf("type" to "smart", "force" to true)).build()
            androidx.work.WorkManager.getInstance(this@MainActivity).enqueue(work)
        }

        @JavascriptInterface
        fun setStormAlert(on: Boolean) {
            AlertPrefs.setStorm(this@MainActivity, on)
            if (on) runOnUiThread { maybeAskNotifPerm() }
            AlertScheduler.reschedule(this@MainActivity)
        }

        /** Data source chosen in the app — the widget uses the same one. order = accuracy ranking "0,2,1". */
        @JavascriptInterface
        fun setSource(src: String, order: String) {
            val changed = com.dvaosem.weather28.widget.WidgetPrefs.saveSource(this@MainActivity, src, order)
            if (changed) refreshAllWidgets()
        }

        /** App language (sk/en) for widget texts, widget settings and notifications. */
        @JavascriptInterface
        fun setLang(lang: String) {
            if (com.dvaosem.weather28.widget.WidgetPrefs.saveLang(this@MainActivity, lang)) refreshAllWidgets()
        }

        /** The author's own station is optional, the widget follows the switch in the app. */
        @JavascriptInterface
        fun setStation(on: Boolean) {
            if (com.dvaosem.weather28.widget.WidgetPrefs.saveStation(this@MainActivity, on)) refreshAllWidgets()
        }

        @JavascriptInterface
        fun setClock12(v: Boolean) {
            if (com.dvaosem.weather28.widget.WidgetPrefs.saveClock12(this@MainActivity, v)) refreshAllWidgets()
        }

        @JavascriptInterface
        fun getAppBuild(): Int = UpdateManager.currentBuild(this@MainActivity)

        /** Checks GitHub Releases; answers via window.w28OnUpdate({current, latest, notes, manual, error}). */
        @JavascriptInterface
        fun checkUpdate(manual: Boolean) {
            Thread {
                val cur = UpdateManager.currentBuild(this@MainActivity)
                val rel = UpdateManager.latest()
                pendingUpdateUrl = rel?.apkUrl
                val json = org.json.JSONObject().apply {
                    put("current", cur); put("latest", rel?.build ?: 0)
                    put("notes", rel?.notes ?: ""); put("manual", manual); put("error", rel == null)
                }
                jsCall("w28OnUpdate", json.toString())
            }.start()
        }

        /** Downloads the newest APK and opens the system installer. Progress via window.w28OnUpdateProgress(p):
         *  0..100 download, 101 = installer opened, -1 = failed, -2 = needs "install unknown apps" permission. */
        @JavascriptInterface
        fun installUpdate() {
            val url = pendingUpdateUrl ?: return jsCall("w28OnUpdateProgress", "-1")
            if (!UpdateManager.canInstall(this@MainActivity)) {
                runOnUiThread { UpdateManager.openInstallPermissionSettings(this@MainActivity) }
                return jsCall("w28OnUpdateProgress", "-2")
            }
            Thread {
                val apk = UpdateManager.download(this@MainActivity, url) { p -> jsCall("w28OnUpdateProgress", p.toString()) }
                if (apk == null) { jsCall("w28OnUpdateProgress", "-1"); return@Thread }
                runOnUiThread { UpdateManager.installSession(this@MainActivity, apk) }
                jsCall("w28OnUpdateProgress", "101")
            }.start()
        }

        /** Share plain text (e.g. the APK download link) via the system share sheet. */
        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                startActivity(Intent.createChooser(send, "Weather28"))
            }
        }

        /** Fallback: open the latest release page in the browser to download the APK manually. */
        @JavascriptInterface
        fun openUpdatePage() {
            runOnUiThread {
                startActivity(Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/dvaosem/weather28/releases/latest")))
            }
        }

        @JavascriptInterface
        fun setAlertLocation(lat: Double, lon: Double, city: String) {
            if (lat != 0.0 && lon != 0.0)
                AlertPrefs.setLocation(this@MainActivity, lat, lon, city)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        webView = findViewById(R.id.webview)
        // no white/brown flash before the page paints: start with the colour of the auto theme
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val bg = getSharedPreferences("ui", MODE_PRIVATE).getInt("bg", if (night) 0xFF000000.toInt() else 0xFFF4F1EA.toInt())
        window.decorView.setBackgroundColor(bg)
        (webView.parent as? android.view.View)?.setBackgroundColor(bg)
        webView.setBackgroundColor(bg)
        // plain curtain over the page while the app is in the background, see onStop / onResume
        curtain = android.view.View(this).apply { setBackgroundColor(bg); visibility = android.view.View.GONE; isClickable = true }
        addContentView(curtain, android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        // Android shows its last picture of the app while reopening it, and that one would have the old values
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        // Keep content below the status bar and above the nav bar instead of drawing under them
        ViewCompat.setOnApplyWindowInsetsListener(webView) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setupWebView()
        checkLocationPermission()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // safety: if the WebView ever navigated away from the app page, go back there first
                if (webView.canGoBack()) { webView.goBack(); return }
                // 1) let the page close its top-most overlay (settings, day detail, info, radar)
                webView.evaluateJavascript("(window.w28Back&&window.w28Back())?'1':'0'") { r ->
                    if (r != null && r.contains("1")) return@evaluateJavascript
                    // 2) on the main screen: press twice to exit
                    val now = System.currentTimeMillis()
                    if (now - lastBackAt < 2000) {
                        finish()
                    } else {
                        lastBackAt = now
                        val sk = java.util.Locale.getDefault().language == "sk"
                        android.widget.Toast.makeText(
                            this@MainActivity,
                            if (sk) "Stlač znova pre ukončenie" else "Press back again to exit",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            userAgentString = "$userAgentString Weather28/1.0 (+https://dvaosem.com)" // Nominatim and others ask apps to identify themselves
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
            displayZoomControls = false
            builtInZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, true, false)
            }
            override fun onConsoleMessage(msg: ConsoleMessage) = true
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {}
            // links (webcams, Ski28, ...) open in the system browser, so Back returns to the app
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val u = request.url
                if (u.scheme == "http" || u.scheme == "https") {
                    try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { e.printStackTrace() }
                    return true
                }
                return false
            }
        }

        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")
        webView.loadUrl("file:///android_asset/weather28.html")
    }

    private fun checkLocationPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                locationPermissionRequest
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == locationPermissionRequest) webView.reload()
    }

    override fun onStop() {
        super.onStop()
        curtainRun++
        curtain.visibility = android.view.View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        if (curtain.visibility != android.view.View.VISIBLE) return
        // The page first decides whether its values are too old and covers them, the curtain goes up after that is drawn.
        val run = ++curtainRun
        val up = Runnable { if (run == curtainRun) curtain.visibility = android.view.View.GONE }
        webView.evaluateJavascript("window.w28Return&&w28Return()") {
            webView.postVisualStateCallback(run.toLong(), object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { up.run() }
            })
        }
        webView.postDelayed(up, 1000)
    }

    override fun onPause() { super.onPause(); webView.onPause() }
}
