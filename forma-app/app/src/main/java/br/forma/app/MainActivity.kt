package br.forma.app

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Casca nativa do FORMA: a interface (HTML) roda localmente em um WebView isolado e fala
 * com o Android por uma ponte mínima (passos, bloqueio, backup, vibração).
 */
class MainActivity : FragmentActivity() {
    private lateinit var web: WebView
    private lateinit var overlay: View
    private val prefs by lazy { getSharedPreferences("forma_native", MODE_PRIVATE) }
    private val repo by lazy { StepsRepository(this) }
    private val auths = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
    private var unlocked = false
    private var prompting = false
    private var lastStop = 0L
    private var pendingExport: String? = null
    private var fileCb: ValueCallback<Array<Uri>>? = null

    private val permLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { refreshSteps() }
    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { writeExport(it) } }
    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { readImport(it) } }
    private val pickLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        fileCb?.onReceiveValue(uri?.let { arrayOf(it) })
        fileCb = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val root = FrameLayout(this).apply { setBackgroundColor(BG) }
        web = WebView(this).apply { setBackgroundColor(BG) }
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay = buildOverlay()
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val s = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(s.left, s.top, s.right, s.bottom)
            insets
        }
        setupWebView()
        applySecureFlag()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("(window.fBack&&window.fBack())?'1':'0'") { r ->
                    if (r?.contains("1") != true) finish()
                }
            }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { refreshSteps(); delay(30_000) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (lockEnabled() && (!unlocked || System.currentTimeMillis() - lastStop > 30_000)) {
            unlocked = false
            showLock()
        }
    }

    override fun onStop() {
        super.onStop()
        lastStop = System.currentTimeMillis()
    }

    // ---------- WebView ----------
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        WebView.setWebContentsDebuggingEnabled(false)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportZoom(false)
            textZoom = 100
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host == "appassets.androidplatform.net") return loader.shouldInterceptRequest(u)
                if (u.scheme == "https" && u.host == "world.openfoodfacts.org") return null
                return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }

            // Nenhuma navegação para fora do app é permitida.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                w: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                pickLauncher.launch("image/*")
                return true
            }
        }
        web.addJavascriptInterface(Bridge(), "FormaNative")
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    private fun js(code: String) = web.post { web.evaluateJavascript(code, null) }

    inner class Bridge {
        @JavascriptInterface fun ready() { runOnUiThread { refreshSteps() } }

        @JavascriptInterface fun requestPermissions() {
            runOnUiThread {
                try { permLauncher.launch(setOf(READ_STEPS)) }
                catch (e: Exception) { js("toast('Não foi possível abrir o Health Connect')") }
            }
        }

        @JavascriptInterface fun setLock(on: Boolean) {
            runOnUiThread {
                if (on && !canAuth()) {
                    js("toast('Configure biometria ou PIN nas configurações do Android primeiro')")
                } else {
                    prefs.edit().putBoolean("lock", on).apply()
                    if (on) unlocked = true
                    applySecureFlag()
                }
                refreshSteps()
            }
        }

        @JavascriptInterface fun exportData(name: String, json: String) {
            runOnUiThread { pendingExport = json; exportLauncher.launch(name) }
        }

        @JavascriptInterface fun importData() {
            runOnUiThread { importLauncher.launch(arrayOf("application/json", "text/plain")) }
        }

        @JavascriptInterface fun vibrate(ms: Int) {
            runOnUiThread {
                val v = getSystemService(Vibrator::class.java)
                v?.vibrate(VibrationEffect.createOneShot(ms.toLong().coerceIn(20, 1000), VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    // ---------- Passos (Health Connect) ----------
    private fun refreshSteps() {
        lifecycleScope.launch {
            val o = JSONObject()
            o.put("lock", lockEnabled())
            o.put("t", System.currentTimeMillis())
            val sdk = HealthConnectClient.getSdkStatus(this@MainActivity)
            o.put("sdk", sdk)
            if (sdk == HealthConnectClient.SDK_AVAILABLE) {
                try {
                    val has = READ_STEPS in repo.granted()
                    o.put("perm", has)
                    if (has) {
                        val z = ZoneId.systemDefault()
                        val start = LocalDate.now(z).atStartOfDay(z).toInstant()
                        val now = Instant.now()
                        o.put("total", repo.total(start, now))
                        val src = JSONArray()
                        repo.sources(start, now).forEach { src.put(JSONObject().put("n", it.name).put("s", it.steps)) }
                        o.put("sources", src)
                        val wk = JSONArray()
                        repo.week().forEach { wk.put(JSONObject().put("d", it.first.toString()).put("n", it.second)) }
                        o.put("week", wk)
                    }
                } catch (e: Exception) {
                    o.put("err", e.javaClass.simpleName + ": " + (e.message ?: ""))
                }
            }
            js("window.onNative&&window.onNative($o)")
        }
    }

    // ---------- Bloqueio (biometria / PIN do aparelho) ----------
    private fun lockEnabled() = prefs.getBoolean("lock", false)
    private fun canAuth() = BiometricManager.from(this).canAuthenticate(auths) == BiometricManager.BIOMETRIC_SUCCESS

    private fun applySecureFlag() {
        if (lockEnabled()) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun showLock() {
        if (!canAuth()) {
            prefs.edit().putBoolean("lock", false).apply()
            applySecureFlag()
            overlay.visibility = View.GONE
            unlocked = true
            return
        }
        overlay.visibility = View.VISIBLE
        if (prompting) return
        prompting = true
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("FORMA")
            .setSubtitle("Confirme que é você")
            .setAllowedAuthenticators(auths)
            .build()
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false; unlocked = true; overlay.visibility = View.GONE
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false }
        }).authenticate(info)
    }

    private fun buildOverlay(): View {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(BG)
            visibility = View.GONE
            isClickable = true
        }
        l.addView(TextView(this).apply {
            text = "FORMA"; setTextColor(0xFFC5F36B.toInt()); textSize = 32f
            typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.15f
        })
        l.addView(TextView(this).apply {
            text = "App bloqueado"; setTextColor(0xFF9AA596.toInt()); setPadding(0, 16, 0, 32)
        })
        l.addView(Button(this).apply { text = "Desbloquear"; setOnClickListener { showLock() } })
        return l
    }

    // ---------- Backup (arquivo escolhido pelo usuário) ----------
    private fun writeExport(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri)?.use { it.write((pendingExport ?: "").toByteArray()) }
            js("toast('Backup salvo')")
        } catch (e: Exception) { js("toast('Não foi possível salvar o arquivo')") }
        pendingExport = null
    }

    private fun readImport(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || bytes.size > 20_000_000) js("toast('Arquivo inválido ou grande demais')")
            else js("window.onImport(${JSONObject.quote(String(bytes))})")
        } catch (e: Exception) { js("toast('Não foi possível ler o arquivo')") }
    }

    companion object { const val BG = 0xFF10130F.toInt() }
}
