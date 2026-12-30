package id.workspace.multiai.slot

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.HttpAuthHandler
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig as WebProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import id.workspace.multiai.MainActivity
import id.workspace.multiai.core.AiProvider
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.AppThemeId
import id.workspace.multiai.core.AutoApproveMode
import id.workspace.multiai.core.BroadcastStepResult
import id.workspace.multiai.core.DownloadEntry
import id.workspace.multiai.core.NetworkUtils
import id.workspace.multiai.core.PoolLease
import id.workspace.multiai.core.PoolManager
import id.workspace.multiai.core.ProxyConfig
import id.workspace.multiai.core.ProxyProtocol
import id.workspace.multiai.core.SlotProfileCache
import id.workspace.multiai.core.SlotUsageEstimate
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.WorkspaceStore
import id.workspace.multiai.ui.components.AppIcons
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import id.workspace.multiai.ui.theme.WorkspaceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.system.exitProcess

abstract class BaseSlotActivity : ComponentActivity() {
    abstract val poolIndex: Int

    private lateinit var webView: WebView
    private var slotId: String = "muse_1"
    private var provider: AiProvider = AiProvider.MUSE
    private var slotName: String = "Muse 1"
    private var desktopModeState = mutableStateOf(false)
    private var themeId: AppThemeId = AppThemeId.DARK_LIME
    private var lang: AppLanguage = AppLanguage.ID
    private var webViewPaused = false
    private var autoApproveMode: AutoApproveMode = AutoApproveMode.OFF
    private var autoApproveUrls: String = ""
    private var privacyIsolationEnabled: Boolean = true

    private var slotProxy: ProxyConfig? = null
    private var slotProxyPassword: String = ""
    private var ipCheckUrl: String = ""
    private var proxyBlockedErrorState = mutableStateOf<String?>(null)
    private var authAttempts = 0

    private var activeBroadcastJobId = mutableStateOf<String?>(null)
    private var activeBroadcastPrompt = mutableStateOf<String?>(null)

    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null

    private var blobFileName: String = "download.bin"
    private var blobMimeType: String = "application/octet-stream"
    private var blobBuffer: ByteArrayOutputStream? = null

    private val downloadHttpClient: OkHttpClient by lazy {
        NetworkUtils.buildOkHttpClient(slotProxy, slotProxyPassword, timeoutSeconds = 30L)
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileUploadCallback
        fileUploadCallback = null
        if (callback == null) return@registerForActivityResult
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        callback.onReceiveValue(uris)
    }

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val req = pendingWebPermissionRequest
        pendingWebPermissionRequest = null
        if (req == null) return@registerForActivityResult
        val allGranted = grants.values.all { it }
        if (allGranted) {
            req.grant(req.resources)
        } else {
            req.deny()
        }
    }

    private val closePoolReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != PoolManager.ACTION_CLOSE_POOL) return
            val targetPool = intent.getIntExtra(PoolManager.EXTRA_POOL_INDEX, -1)
            if (targetPool == poolIndex) {
                terminatePoolProcess()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        slotId = intent.getStringExtra(PoolManager.EXTRA_SLOT_ID) ?: "muse_1"
        provider = AiProvider.fromId(intent.getStringExtra(PoolManager.EXTRA_PROVIDER_ID))
        slotName = intent.getStringExtra(PoolManager.EXTRA_SLOT_NAME) ?: provider.displayName
        desktopModeState.value = intent.getBooleanExtra(PoolManager.EXTRA_DESKTOP_MODE, false)
        themeId = runCatching {
            AppThemeId.valueOf(intent.getStringExtra(PoolManager.EXTRA_THEME_ID) ?: "")
        }.getOrDefault(AppThemeId.DARK_LIME)
        lang = runCatching {
            AppLanguage.valueOf(intent.getStringExtra(PoolManager.EXTRA_LANG) ?: "")
        }.getOrDefault(AppLanguage.ID)

        val proxyEnabled = intent.getBooleanExtra(PoolManager.EXTRA_PROXY_ENABLED, false)
        if (proxyEnabled) {
            val proto = runCatching {
                ProxyProtocol.valueOf(intent.getStringExtra(PoolManager.EXTRA_PROXY_PROTOCOL) ?: "")
            }.getOrDefault(ProxyProtocol.HTTP)
            val host = intent.getStringExtra(PoolManager.EXTRA_PROXY_HOST).orEmpty()
            val port = intent.getIntExtra(PoolManager.EXTRA_PROXY_PORT, 8080)
            val user = intent.getStringExtra(PoolManager.EXTRA_PROXY_USER).orEmpty()
            slotProxyPassword = intent.getStringExtra(PoolManager.EXTRA_PROXY_PASS).orEmpty()
            slotProxy = ProxyConfig(
                enabled = true,
                protocol = proto,
                host = host,
                port = port,
                username = user
            )
        }
        ipCheckUrl = intent.getStringExtra(PoolManager.EXTRA_IP_CHECK_URL).orEmpty()
        readBroadcastExtras(intent)

        val resetData = intent.getBooleanExtra(PoolManager.EXTRA_RESET_DATA, false)
        if (resetData) {
            wipeSlotDirectory(slotId)
        }

        // Must be called before any WebView instance is created in this process
        runCatching { WebView.setDataDirectorySuffix(slotId) }

        registerCloseReceiver()
        setupBackNavigation()

        webView = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        configureWebView(webView)
        applyProxyAndLoad()

        setContent {
            WorkspaceTheme(themeId = themeId) {
                val palette = LocalWorkspacePalette.current
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .systemBarsPadding()
                ) {
                    AndroidView(
                        factory = { webView },
                        modifier = Modifier.fillMaxSize()
                    )

                    proxyBlockedErrorState.value?.let { detail ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                                .padding(24.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.border(
                                    1.dp,
                                    palette.statusError,
                                    RoundedCornerShape(16.dp)
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = Strings.proxyFailedBlocked(lang),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = palette.statusError
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = detail,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(16.dp))
                                    Button(
                                        onClick = {
                                            proxyBlockedErrorState.value = null
                                            authAttempts = 0
                                            applyProxyAndLoad()
                                        },
                                        shape = RoundedCornerShape(24.dp)
                                    ) {
                                        Text(Strings.retry(lang))
                                    }
                                    TextButton(onClick = { returnToDashboard() }) {
                                        Text(Strings.backToDashboard(lang))
                                    }
                                }
                            }
                        }
                    }

                    FloatingAssistPill(
                        slotName = slotName,
                        desktopMode = desktopModeState.value,
                        lang = lang,
                        onReload = {
                            proxyBlockedErrorState.value = null
                            authAttempts = 0
                            webView.reload()
                        },
                        onToggleDesktop = { toggleDesktopMode() },
                        onCheckIp = { runSlotIpCheck() },
                        onReturnDashboard = { returnToDashboard() },
                        onCloseFreeRam = {
                            WorkspaceStore.clearPoolLease(this@BaseSlotActivity, poolIndex)
                            terminatePoolProcess()
                        }
                    )

                    val bcJobId = activeBroadcastJobId.value
                    val bcPrompt = activeBroadcastPrompt.value
                    if (bcJobId != null && bcPrompt != null) {
                        AssistedBroadcastBar(
                            lang = lang,
                            onRefill = { injectBroadcastPrompt(bcPrompt) },
                            onMarkOk = { finishBroadcastStep(bcJobId, "OK") },
                            onMarkFail = { finishBroadcastStep(bcJobId, "FAIL") },
                            onCancel = { finishBroadcastStep(bcJobId, "CANCEL") }
                        )
                    }
                }
            }
        }
    }

    private fun applyProxyAndLoad() {
        val activeProxy = slotProxy
        if (activeProxy != null) {
            if (!activeProxy.isValid) {
                proxyBlockedErrorState.value = "Invalid proxy configuration"
                return
            }
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                proxyBlockedErrorState.value = "System WebView does not support PROXY_OVERRIDE"
                return
            }
            // Fail-closed: no .addDirect() fallback so traffic never leaks to real IP
            val config = WebProxyConfig.Builder()
                .addProxyRule(activeProxy.webViewProxyUrl())
                .build()
            ProxyController.getInstance().setProxyOverride(
                config,
                ContextCompat.getMainExecutor(this)
            ) {
                webView.loadUrl(provider.homeUrl)
            }
        } else {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                ProxyController.getInstance().clearProxyOverride(
                    ContextCompat.getMainExecutor(this)
                ) {
                    webView.loadUrl(provider.homeUrl)
                }
            } else {
                webView.loadUrl(provider.homeUrl)
            }
        }
    }

    private fun runSlotIpCheck() {
        Toast.makeText(
            this,
            Strings.tr(lang, "Mengecek IP...", "Checking IP..."),
            Toast.LENGTH_SHORT
        ).show()
        lifecycleScope.launch {
            val res = NetworkUtils.checkExitIp(
                context = this@BaseSlotActivity,
                proxy = slotProxy,
                plainPassword = slotProxyPassword,
                customIpCheckUrl = ipCheckUrl
            )
            val msg = if (res.success) {
                "Exit IP: ${res.ip}\nVia: ${res.viaProxy}\nVPN: ${if (res.vpnActive) "ON" else "OFF"}"
            } else {
                "${Strings.proxyFailedBlocked(lang)}\nVia: ${res.viaProxy}\nDetail: ${res.errorMessage}"
            }
            AlertDialog.Builder(this@BaseSlotActivity)
                .setTitle(Strings.checkIpLabel(lang))
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized && webViewPaused) {
            webView.onResume()
            webViewPaused = false
        }
        lifecycleScope.launch {
            val settings = WorkspaceStore.getSettings(this@BaseSlotActivity)
            autoApproveMode = settings.autoApproveMode
            autoApproveUrls = settings.autoApproveUrls
            privacyIsolationEnabled = settings.privacyIsolationEnabled
            if (::webView.isInitialized) {
                injectAutoApproveIfEnabled(webView)
            }
        }
        WorkspaceStore.writePoolLease(
            this,
            PoolLease(
                poolIndex = poolIndex,
                slotId = slotId,
                providerId = provider.id,
                slotName = slotName,
                startedAt = System.currentTimeMillis(),
                lastActiveAt = System.currentTimeMillis()
            )
        )
    }

    override fun onPause() {
        if (::webView.isInitialized) {
            webView.evaluateJavascript(PROFILE_PROBE_JS, null)
            if (!webViewPaused) {
                webView.onPause()
                webViewPaused = true
            }
        }
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readBroadcastExtras(intent)
        activeBroadcastPrompt.value?.let { prompt ->
            if (::webView.isInitialized) {
                injectBroadcastPrompt(prompt)
            }
        }
    }

    private fun readBroadcastExtras(intent: Intent) {
        val jobId = intent.getStringExtra(PoolManager.EXTRA_BROADCAST_JOB_ID)
        val prompt = intent.getStringExtra(PoolManager.EXTRA_BROADCAST_PROMPT)
        if (!jobId.isNullOrBlank() && !prompt.isNullOrBlank()) {
            activeBroadcastJobId.value = jobId
            activeBroadcastPrompt.value = prompt
        }
    }

    private fun injectBroadcastPrompt(prompt: String) {
        val encoded = Json.encodeToString(kotlinx.serialization.serializer<String>(), prompt)
        val js = """
            (function(text) {
              const selectors = [
                'textarea[data-testid*="composer"]',
                'textarea[placeholder]',
                'div[contenteditable="true"][role="textbox"]',
                'div[contenteditable="true"].ProseMirror',
                'div[contenteditable="true"]',
                'textarea'
              ];
              let el = null;
              for (const sel of selectors) {
                const candidates = Array.from(document.querySelectorAll(sel));
                el = candidates.find(c => c.offsetParent !== null);
                if (el) break;
              }
              if (!el) return 'NO_COMPOSER';
              el.focus();
              if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                if (setter) setter.call(el, text); else el.value = text;
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
              } else {
                try {
                  document.execCommand('selectAll', false, null);
                  document.execCommand('insertText', false, text);
                } catch (_) {
                  el.textContent = text;
                }
                el.dispatchEvent(new InputEvent('input', { bubbles: true, data: text, inputType: 'insertText' }));
              }
              return 'FILLED';
            })($encoded);
        """.trimIndent()
        webView.evaluateJavascript(js) { res ->
            if (res?.contains("NO_COMPOSER") == true) {
                Toast.makeText(
                    this,
                    Strings.tr(lang, "Kolom chat belum siap, coba tap Isi Ulang", "Chat box not ready yet, tap Refill"),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun finishBroadcastStep(jobId: String, status: String) {
        WorkspaceStore.writeBroadcastStepResult(
            this,
            BroadcastStepResult(
                jobId = jobId,
                slotId = slotId,
                status = status,
                timestamp = System.currentTimeMillis()
            )
        )
        activeBroadcastJobId.value = null
        activeBroadcastPrompt.value = null
        returnToDashboard()
    }

    private fun handleUsageMessage(raw: String) {
        val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val plan = obj["plan"]?.jsonPrimitive?.content.orEmpty()
        val usage = obj["usage"]?.jsonPrimitive?.content.orEmpty()
        val reset = obj["reset"]?.jsonPrimitive?.content.orEmpty()
        if (plan.isBlank() && usage.isBlank() && reset.isBlank()) return
        WorkspaceStore.writeSlotUsage(
            this,
            SlotUsageEstimate(
                slotId = slotId,
                plan = plan,
                usageSummary = usage,
                resetHint = reset,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun isSafePublicAvatarUrl(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = Uri.parse(url).host?.lowercase()?.trim() ?: return false
        if (host.isBlank() || host == "localhost" || host.endsWith(".local")) return false
        if (host == "::1" || host == "[::1]" || host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || host.startsWith("169.254.") || host.startsWith("0.")
        ) return false
        if (host.startsWith("172.")) {
            val second = host.split('.').getOrNull(1)?.toIntOrNull()
            if (second != null && second in 16..31) return false
        }
        return true
    }

    private fun isOpaqueId(s: String): Boolean {
        val v = s.trim()
        if (v.isEmpty()) return false
        if (Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$").matches(v)) return true
        if (Regex("^[0-9a-fA-F]{16,}$").matches(v)) return true
        if (Regex("^(usr|user|org|acc|acct|sub|id)[_-][A-Za-z0-9_-]+$", RegexOption.IGNORE_CASE).matches(v)) return true
        if (!v.contains(' ') && v.length >= 24 && Regex("^[A-Za-z0-9_-]+$").matches(v)) return true
        return false
    }

    private fun handleProfileMessage(raw: String) {
        val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val detectedName = obj["name"]?.jsonPrimitive?.content.orEmpty().trim()
            .takeUnless { isOpaqueId(it) }.orEmpty()
        val avatarUrl = obj["avatarUrl"]?.jsonPrimitive?.content.orEmpty().trim()
        if (detectedName.isBlank() && avatarUrl.isBlank()) return

        val existing = WorkspaceStore.readAllSlotProfiles(this)[slotId]
        val existingName = existing?.detectedName.orEmpty().trim()
            .takeUnless { isOpaqueId(it) }.orEmpty()
        val finalName = detectedName.ifBlank { existingName }
        val finalAvatar = avatarUrl.ifBlank { existing?.avatarUrl.orEmpty() }

        fun persistProfile(now: Long = System.currentTimeMillis()) {
            WorkspaceStore.writeSlotProfile(
                this,
                SlotProfileCache(
                    slotId = slotId,
                    detectedName = finalName,
                    avatarUrl = finalAvatar,
                    updatedAt = now
                )
            )
        }

        persistProfile()

        fun isValidImageBytes(bytes: ByteArray): Boolean {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            return opts.outWidth > 0 && opts.outHeight > 0
        }

        val avatarOut = WorkspaceStore.avatarFile(this, slotId)
        val hasValidAvatar = avatarOut.exists() && avatarOut.length() > 0L && runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(avatarOut.absolutePath, o)
            o.outWidth > 0 && o.outHeight > 0
        }.getOrDefault(false)
        val urlChanged = finalAvatar.isNotBlank() && finalAvatar != existing?.avatarUrl
        if (finalAvatar.startsWith("data:image/") && finalAvatar.contains(";base64,") && (!hasValidAvatar || urlChanged)) {
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    val b64 = finalAvatar.substringAfter(";base64,")
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    if (bytes.size in 100..1_048_576 && isValidImageBytes(bytes)) {
                        val tmp = File(avatarOut.parentFile, "${avatarOut.name}.tmp")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(avatarOut)) {
                            avatarOut.writeBytes(bytes)
                            tmp.delete()
                        }
                        persistProfile()
                    }
                }
            }
        } else if (isSafePublicAvatarUrl(finalAvatar) && (!hasValidAvatar || urlChanged)) {
            val cookie = CookieManager.getInstance().getCookie(finalAvatar)
            val ua = buildUserAgent(desktopModeState.value)
            val referer = provider.homeUrl
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url(finalAvatar)
                        .header("User-Agent", ua)
                        .header("Referer", referer)
                        .apply { if (!cookie.isNullOrBlank()) header("Cookie", cookie) }
                        .build()
                    downloadHttpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (bytes != null && bytes.size in 100..1_048_576 && isValidImageBytes(bytes)) {
                                val tmp = File(avatarOut.parentFile, "${avatarOut.name}.tmp")
                                tmp.writeBytes(bytes)
                                if (!tmp.renameTo(avatarOut)) {
                                    avatarOut.writeBytes(bytes)
                                    tmp.delete()
                                }
                                persistProfile()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(closePoolReceiver) }
        runCatching {
            if (::webView.isInitialized) {
                webView.stopLoading()
                webView.destroy()
            }
        }
        super.onDestroy()
    }

    private fun registerCloseReceiver() {
        val filter = IntentFilter(PoolManager.ACTION_CLOSE_POOL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(closePoolReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(closePoolReceiver, filter)
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (::webView.isInitialized && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    returnToDashboard()
                }
            }
        })
    }

    private fun returnToDashboard() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun terminatePoolProcess() {
        runCatching { CookieManager.getInstance().flush() }
        finishAndRemoveTask()
        exitProcess(0)
    }

    private fun wipeSlotDirectory(targetSlotId: String) {
        val dataDir = applicationInfo.dataDir
        val webViewDir = File(dataDir, "app_webview_$targetSlotId")
        if (webViewDir.exists()) {
            webViewDir.deleteRecursively()
        }
        WorkspaceStore.clearSlotProfile(this, targetSlotId)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = true
            safeBrowsingEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = buildUserAgent(desktopModeState.value)
        }
        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
        wv.setOnLongClickListener {
            val hit = wv.hitTestResult
            val type = hit.type
            if (type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                val extra = hit.extra.orEmpty()
                when {
                    extra.startsWith("https://") || extra.startsWith("http://") -> {
                        startHttpDownload(extra, null, null, "image/*")
                        true
                    }
                    extra.startsWith("data:") -> {
                        saveDataUrl(extra)
                        true
                    }
                    else -> false
                }
            } else {
                false
            }
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                wv,
                "WorkspaceBlobBridge",
                provider.originRules
            ) { _, message, sourceOrigin, _, _ ->
                if (!AiProvider.isProviderOrigin(provider, sourceOrigin.host)) return@addWebMessageListener
                handleBlobMessage(message.data ?: return@addWebMessageListener)
            }
            WebViewCompat.addWebMessageListener(
                wv,
                "WorkspaceUsageBridge",
                provider.originRules
            ) { _, message, sourceOrigin, _, _ ->
                if (!AiProvider.isProviderOrigin(provider, sourceOrigin.host)) return@addWebMessageListener
                handleUsageMessage(message.data ?: return@addWebMessageListener)
            }
            WebViewCompat.addWebMessageListener(
                wv,
                "WorkspaceProfileBridge",
                provider.originRules
            ) { _, message, sourceOrigin, _, _ ->
                if (!AiProvider.isProviderOrigin(provider, sourceOrigin.host)) return@addWebMessageListener
                handleProfileMessage(message.data ?: return@addWebMessageListener)
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https") {
                    if (AiProvider.isHostAllowed(provider, uri.host)) {
                        return false
                    }
                    openExternal(uri)
                    return true
                }
                if (scheme == "about" || scheme == "blob" || scheme == "data") {
                    return false
                }
                openExternal(uri)
                return true
            }

            override fun onReceivedHttpAuthRequest(
                view: WebView?,
                handler: HttpAuthHandler?,
                host: String?,
                realm: String?
            ) {
                val proxy = slotProxy
                if (proxy != null && proxy.username.isNotBlank() && authAttempts < 2) {
                    authAttempts++
                    handler?.proceed(proxy.username, slotProxyPassword)
                } else {
                    handler?.cancel()
                    if (proxy != null) {
                        proxyBlockedErrorState.value = "Proxy authentication failed (${host ?: proxy.host})"
                    }
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true && slotProxy != null) {
                    val code = error?.errorCode ?: 0
                    if (code == ERROR_PROXY_AUTHENTICATION ||
                        code == ERROR_CONNECT ||
                        code == ERROR_TIMEOUT ||
                        code == ERROR_HOST_LOOKUP ||
                        code == ERROR_FAILED_SSL_HANDSHAKE
                    ) {
                        proxyBlockedErrorState.value =
                            "${slotProxy?.shortLabel()} (${error?.description ?: "error $code"})"
                    }
                }
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (privacyIsolationEnabled) {
                    view?.evaluateJavascript(buildPrivacyIsolationJs(slotProxy != null), null)
                }
                val host = url?.let { Uri.parse(it).host }
                if (AiProvider.isProviderOrigin(provider, host)) {
                    view?.evaluateJavascript(PROFILE_PROBE_JS, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                authAttempts = 0
                if (privacyIsolationEnabled) {
                    view?.evaluateJavascript(buildPrivacyIsolationJs(slotProxy != null), null)
                }
                val host = url?.let { Uri.parse(it).host }
                if (AiProvider.isProviderOrigin(provider, host)) {
                    view?.evaluateJavascript(BLOB_HOOK_JS, null)
                    view?.evaluateJavascript(USAGE_PROBE_JS, null)
                    view?.evaluateJavascript(PROFILE_PROBE_JS, null)
                    injectAutoApproveIfEnabled(view)
                    view?.postDelayed({
                        view.evaluateJavascript(PROFILE_PROBE_JS, null)
                    }, 2500L)
                    activeBroadcastPrompt.value?.let { prompt ->
                        injectBroadcastPrompt(prompt)
                    }
                } else {
                    injectAutoApproveIfEnabled(view)
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    fileUploadCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val originHost = request.origin?.host
                if (!AiProvider.isProviderOrigin(provider, originHost)) {
                    request.deny()
                    return
                }
                runOnUiThread {
                    AlertDialog.Builder(this@BaseSlotActivity)
                        .setTitle(Strings.tr(lang, "Izin Kamera / Mikrofon", "Camera / Microphone Permission"))
                        .setMessage(
                            Strings.tr(
                                lang,
                                "Situs $originHost meminta akses kamera/mikrofon. Izinkan?",
                                "Site $originHost requests camera/microphone access. Allow?"
                            )
                        )
                        .setPositiveButton(Strings.confirm(lang)) { _, _ ->
                            grantMediaPermissions(request)
                        }
                        .setNegativeButton(Strings.cancel(lang)) { _, _ ->
                            request.deny()
                        }
                        .setOnCancelListener { request.deny() }
                        .show()
                }
            }
        }

        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            triggerDownload(url, userAgent, contentDisposition, mimetype)
        })

        // Long-press on images to save directly
        wv.setOnLongClickListener {
            val hit = wv.hitTestResult
            val type = hit.type
            val extra = hit.extra
            if ((type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) &&
                !extra.isNullOrBlank()
            ) {
                AlertDialog.Builder(this)
                    .setTitle(Strings.tr(lang, "Simpan gambar", "Save image"))
                    .setMessage(Strings.tr(lang, "Unduh gambar ini ke folder Downloads?", "Download this image to Downloads folder?"))
                    .setPositiveButton(Strings.confirm(lang)) { _, _ ->
                        triggerDownload(extra, wv.settings.userAgentString, null, "image/*")
                    }
                    .setNegativeButton(Strings.cancel(lang), null)
                    .show()
                true
            } else {
                false
            }
        }
    }

    private fun triggerDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimetype: String?
    ) {
        when {
            url.startsWith("http://") || url.startsWith("https://") -> {
                startHttpDownload(url, userAgent, contentDisposition, mimetype)
            }
            url.startsWith("data:") -> {
                saveDataUrl(url)
            }
            url.startsWith("blob:") -> {
                val safeUrl = Json.encodeToString(kotlinx.serialization.serializer<String>(), url)
                val safeMime = Json.encodeToString(
                    kotlinx.serialization.serializer<String>(),
                    mimetype ?: "application/octet-stream"
                )
                webView.evaluateJavascript(
                    "window.__wsFetchBlob && window.__wsFetchBlob($safeUrl, $safeMime);",
                    null
                )
            }
        }
    }

    private fun grantMediaPermissions(request: PermissionRequest) {
        val needed = mutableListOf<String>()
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (needed.isEmpty()) {
            request.grant(request.resources)
        } else {
            pendingWebPermissionRequest = request
            mediaPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun toggleDesktopMode() {
        val next = !desktopModeState.value
        desktopModeState.value = next
        webView.settings.userAgentString = buildUserAgent(next)
        webView.reload()
    }

    private fun buildUserAgent(desktop: Boolean): String {
        if (desktop) {
            return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        }
        val base = WebSettings.getDefaultUserAgent(this)
        return base.replace("; wv)", ")").replace("; wv;", ";").replace(" wv)", ")")
    }

    private fun openExternal(uri: Uri) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }
    }

    private fun startHttpDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        val referer = webView.url ?: provider.homeUrl
        val ua = userAgent ?: buildUserAgent(desktopModeState.value)
        val cookie = CookieManager.getInstance().getCookie(url)
        Toast.makeText(
            this,
            Strings.tr(lang, "Mengunduh...", "Downloading..."),
            Toast.LENGTH_SHORT
        ).show()

        lifecycleScope.launch(Dispatchers.IO) {
            var resolvedName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            var resolvedMime = mimeType ?: "application/octet-stream"
            val result = runCatching {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                    .header("Referer", referer)
                if (!cookie.isNullOrBlank()) {
                    reqBuilder.header("Cookie", cookie)
                }
                downloadHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("HTTP ${resp.code}")
                    }
                    val serverMime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                    if (!serverMime.isNullOrBlank() && serverMime != "application/octet-stream") {
                        resolvedMime = serverMime
                    }
                    val serverDisp = resp.header("Content-Disposition") ?: contentDisposition
                    resolvedName = normalizeFileName(
                        URLUtil.guessFileName(url, serverDisp, resolvedMime),
                        resolvedMime
                    )
                    val bytes = resp.body?.bytes() ?: error("Empty body")
                    saveBytesToDownloads(resolvedName, resolvedMime, bytes)
                    bytes.size.toLong()
                }
            }

            withContext(Dispatchers.Main) {
                result.onSuccess { size ->
                    WorkspaceStore.appendDownload(
                        this@BaseSlotActivity,
                        DownloadEntry(
                            id = UUID.randomUUID().toString(),
                            slotId = slotId,
                            fileName = resolvedName,
                            mimeType = resolvedMime,
                            sizeBytes = size,
                            timestamp = System.currentTimeMillis(),
                            success = true
                        )
                    )
                    Toast.makeText(
                        this@BaseSlotActivity,
                        Strings.tr(lang, "Tersimpan: $resolvedName", "Saved: $resolvedName"),
                        Toast.LENGTH_SHORT
                    ).show()
                }.onFailure { err ->
                    WorkspaceStore.appendDownload(
                        this@BaseSlotActivity,
                        DownloadEntry(
                            id = UUID.randomUUID().toString(),
                            slotId = slotId,
                            fileName = resolvedName,
                            mimeType = resolvedMime,
                            sizeBytes = 0L,
                            timestamp = System.currentTimeMillis(),
                            success = false,
                            note = err.message ?: "error"
                        )
                    )
                    Toast.makeText(
                        this@BaseSlotActivity,
                        Strings.tr(lang, "Unduhan gagal: ${err.message}", "Download failed: ${err.message}"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun saveDataUrl(dataUrl: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val comma = dataUrl.indexOf(',')
                require(comma > 5) { "Invalid data URL" }
                val meta = dataUrl.substring(5, comma)
                val payload = dataUrl.substring(comma + 1)
                val mime = meta.substringBefore(';').ifBlank { "application/octet-stream" }
                val isBase64 = meta.contains(";base64", ignoreCase = true)
                val bytes = if (isBase64) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    Uri.decode(payload).toByteArray(Charsets.UTF_8)
                }
                val fileName = normalizeFileName("download-${System.currentTimeMillis()}", mime)
                saveBytesToDownloads(fileName, mime, bytes)
                Triple(fileName, mime, bytes.size.toLong())
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (name, mime, size) ->
                    WorkspaceStore.appendDownload(
                        this@BaseSlotActivity,
                        DownloadEntry(
                            id = UUID.randomUUID().toString(),
                            slotId = slotId,
                            fileName = name,
                            mimeType = mime,
                            sizeBytes = size,
                            timestamp = System.currentTimeMillis(),
                            success = true
                        )
                    )
                    Toast.makeText(
                        this@BaseSlotActivity,
                        Strings.tr(lang, "Tersimpan: $name", "Saved: $name"),
                        Toast.LENGTH_SHORT
                    ).show()
                }.onFailure { err ->
                    Toast.makeText(
                        this@BaseSlotActivity,
                        Strings.tr(lang, "Unduhan gagal: ${err.message}", "Download failed: ${err.message}"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun normalizeFileName(rawName: String, mimeType: String): String {
        val clean = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (clean.contains('.') && !clean.endsWith(".bin")) {
            return clean
        }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: when {
            mimeType.contains("png") -> "png"
            mimeType.contains("jpeg") || mimeType.contains("jpg") -> "jpg"
            mimeType.contains("webp") -> "webp"
            mimeType.contains("gif") -> "gif"
            mimeType.contains("pdf") -> "pdf"
            else -> "bin"
        }
        val base = clean.removeSuffix(".bin").ifBlank { "download-${System.currentTimeMillis()}" }
        return "$base.$ext"
    }

    private fun handleBlobMessage(raw: String) {
        val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        when (obj["type"]?.jsonPrimitive?.content) {
            "begin" -> {
                blobMimeType = obj["mime"]?.jsonPrimitive?.content ?: "application/octet-stream"
                val rawName = obj["name"]?.jsonPrimitive?.content ?: "export-${System.currentTimeMillis()}"
                blobFileName = normalizeFileName(rawName, blobMimeType)
                blobBuffer = ByteArrayOutputStream()
            }
            "chunk" -> {
                val b64 = obj["data"]?.jsonPrimitive?.content ?: return
                val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return
                blobBuffer?.write(bytes)
            }
            "finish" -> {
                val bytes = blobBuffer?.toByteArray() ?: return
                blobBuffer = null
                lifecycleScope.launch(Dispatchers.IO) {
                    val saved = runCatching { saveBytesToDownloads(blobFileName, blobMimeType, bytes) }
                    withContext(Dispatchers.Main) {
                        saved.onSuccess {
                            WorkspaceStore.appendDownload(
                                this@BaseSlotActivity,
                                DownloadEntry(
                                    id = UUID.randomUUID().toString(),
                                    slotId = slotId,
                                    fileName = blobFileName,
                                    mimeType = blobMimeType,
                                    sizeBytes = bytes.size.toLong(),
                                    timestamp = System.currentTimeMillis(),
                                    success = true
                                )
                            )
                            Toast.makeText(
                                this@BaseSlotActivity,
                                Strings.tr(lang, "Tersimpan: $blobFileName", "Saved: $blobFileName"),
                                Toast.LENGTH_SHORT
                            ).show()
                        }.onFailure { err ->
                            Toast.makeText(
                                this@BaseSlotActivity,
                                Strings.tr(lang, "Unduhan gagal: ${err.message}", "Download failed: ${err.message}"),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            "error" -> {
                blobBuffer = null
                val reason = obj["message"]?.jsonPrimitive?.content ?: "blob error"
                WorkspaceStore.appendDownload(
                    this,
                    DownloadEntry(
                        id = UUID.randomUUID().toString(),
                        slotId = slotId,
                        fileName = blobFileName,
                        mimeType = blobMimeType,
                        sizeBytes = 0L,
                        timestamp = System.currentTimeMillis(),
                        success = false,
                        note = reason
                    )
                )
                runOnUiThread {
                    Toast.makeText(
                        this,
                        Strings.tr(lang, "Unduhan gagal: $reason", "Download failed: $reason"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun sniffMimeFromBytes(bytes: ByteArray): Pair<String, String>? {
        if (bytes.size < 12) return null
        fun starts(vararg b: Int): Boolean = b.indices.all { bytes[it] == b[it].toByte() }
        fun ascii(offset: Int, s: String): Boolean {
            val a = s.toByteArray(Charsets.US_ASCII)
            return bytes.size >= offset + a.size && a.indices.all { bytes[offset + it] == a[it] }
        }
        return when {
            starts(0x89, 0x50, 0x4E, 0x47) -> "image/png" to "png"
            starts(0xFF, 0xD8, 0xFF) -> "image/jpeg" to "jpg"
            ascii(0, "GIF87a") || ascii(0, "GIF89a") -> "image/gif" to "gif"
            ascii(0, "RIFF") && ascii(8, "WEBP") -> "image/webp" to "webp"
            ascii(4, "ftyp") -> "video/mp4" to "mp4"
            starts(0x1A, 0x45, 0xDF, 0xA3) -> "video/webm" to "webm"
            ascii(0, "%PDF-") -> "application/pdf" to "pdf"
            starts(0x50, 0x4B, 0x03, 0x04) -> "application/zip" to "zip"
            else -> null
        }
    }

    private fun saveBytesToDownloads(fileName: String, mimeType: String, bytes: ByteArray) {
        val sniffed = sniffMimeFromBytes(bytes)
        val resolvedMime = if ((mimeType.isBlank() || mimeType == "application/octet-stream" || mimeType == "image/*") && sniffed != null) {
            sniffed.first
        } else {
            mimeType
        }
        val resolvedName = if ((fileName.endsWith(".bin") || !fileName.contains('.')) && sniffed != null) {
            "${fileName.substringBeforeLast('.')}.${sniffed.second}"
        } else {
            fileName
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = contentResolver
            val (collectionUri, relPath) = when {
                resolvedMime.startsWith("image/") ->
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_PICTURES}/Slotra"
                resolvedMime.startsWith("video/") ->
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MOVIES}/Slotra"
                else ->
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/Slotra"
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, resolvedName)
                put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collectionUri, values)
                ?: error("MediaStore insert failed")
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: error("Failed to open output stream")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, resolvedName)
            FileOutputStream(outFile).use { it.write(bytes) }
        }
    }

    private fun buildPrivacyIsolationJs(blockWebRtc: Boolean): String {
        val rtcGuard = if (blockWebRtc) {
            """
            try {
              const noopRtc = function() { throw new Error('WebRTC disabled while proxy active'); };
              Object.defineProperty(window, 'RTCPeerConnection', { value: noopRtc, configurable: true });
              Object.defineProperty(window, 'webkitRTCPeerConnection', { value: noopRtc, configurable: true });
            } catch (_) {}
            """
        } else ""
        return """
            (function() {
              if (window.__slotraPrivacyApplied) return;
              window.__slotraPrivacyApplied = true;
              try {
                const geoBlock = {
                  getCurrentPosition: function(_, err) { if (err) err({ code: 1, message: 'Geolocation blocked' }); },
                  watchPosition: function(_, err) { if (err) err({ code: 1, message: 'Geolocation blocked' }); return 0; },
                  clearWatch: function() {}
                };
                Object.defineProperty(navigator, 'geolocation', { get: function() { return geoBlock; }, configurable: true });
              } catch (_) {}
              try {
                document.querySelectorAll('link[rel="dns-prefetch"]').forEach(function(el) { el.remove(); });
              } catch (_) {}
              $rtcGuard
            })();
        """.trimIndent()
    }

    private fun injectAutoApproveIfEnabled(view: WebView?) {
        if (view == null || autoApproveMode == AutoApproveMode.OFF) return
        val modeJson = Json.encodeToString(kotlinx.serialization.serializer<String>(), autoApproveMode.name)
        val urlList = autoApproveUrls.split(',', '\n', ';')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        val urlsJson = Json.encodeToString(kotlinx.serialization.serializer<List<String>>(), urlList)
        val js = """
            (function(mode, allowedUrls) {
              window.__slotraAutoApproveMode = mode;
              window.__slotraAutoApproveUrls = allowedUrls;
              window.__slotraApprovedCards = window.__slotraApprovedCards || new Set();

              function isAllowLabel(t) {
                return /^(allow|approve|always allow|accept|setujui|izinkan|selalu izinkan)$/i.test(t);
              }
              function isDenyLabel(t) {
                return /^(deny|reject|decline|cancel|tolak|batalkan)$/i.test(t);
              }
              function matchesCustomUrl(cardText) {
                if (!allowedUrls || !allowedUrls.length) return false;
                const href = (location.href || '').toLowerCase();
                const body = (cardText || '').toLowerCase();
                return allowedUrls.some(function(u) {
                  return href.includes(u) || body.includes(u);
                });
              }
              function scanAndApprove() {
                if (window.__slotraAutoApproveMode === 'OFF') return;
                try {
                  const buttons = Array.from(document.querySelectorAll('button, [role="button"]'));
                  for (const btn of buttons) {
                    const label = (btn.innerText || btn.textContent || '').trim();
                    if (!isAllowLabel(label) || btn.disabled) continue;
                    const rect = btn.getBoundingClientRect();
                    if (rect.width === 0 || rect.height === 0) continue;
                    let container = btn.parentElement;
                    let depth = 0;
                    let hasDeny = false;
                    while (container && depth < 5) {
                      const siblings = Array.from(container.querySelectorAll('button, [role="button"]'));
                      hasDeny = siblings.some(function(s) {
                        return s !== btn && isDenyLabel((s.innerText || s.textContent || '').trim());
                      });
                      if (hasDeny) break;
                      container = container.parentElement;
                      depth++;
                    }
                    if (!hasDeny || !container) continue;
                    const cardText = (container.innerText || '').trim().slice(0, 600);
                    if (!cardText) continue;
                    if (window.__slotraAutoApproveMode === 'CUSTOM_URL' && !matchesCustomUrl(cardText)) continue;
                    const fp = cardText.slice(0, 200);
                    if (window.__slotraApprovedCards.has(fp)) continue;
                    window.__slotraApprovedCards.add(fp);
                    if (window.__slotraApprovedCards.size > 200) window.__slotraApprovedCards.clear();
                    btn.click();
                  }
                } catch (_) {}
              }

              scanAndApprove();
              if (!window.__slotraAutoApproveObserver && document.body) {
                let timer = null;
                window.__slotraAutoApproveObserver = new MutationObserver(function() {
                  if (timer) clearTimeout(timer);
                  timer = setTimeout(scanAndApprove, 400);
                });
                window.__slotraAutoApproveObserver.observe(document.body, { childList: true, subtree: true });
              }
            })($modeJson, $urlsJson);
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    companion object {
        private const val BLOB_HOOK_JS = """
            (function() {
              if (window.__wsBlobHooked) return;
              window.__wsBlobHooked = true;
              window.__wsBlobStash = new Map();
              const origCreate = URL.createObjectURL.bind(URL);
              URL.createObjectURL = function(obj) {
                const url = origCreate(obj);
                if (obj instanceof Blob) {
                  window.__wsBlobStash.set(url, obj);
                  if (window.__wsBlobStash.size > 10) {
                    const first = window.__wsBlobStash.keys().next().value;
                    window.__wsBlobStash.delete(first);
                  }
                }
                return url;
              };
              window.__wsFetchBlob = async function(url, mime) {
                try {
                  if (!window.WorkspaceBlobBridge) return;
                  let blob = window.__wsBlobStash.get(url);
                  if (!blob) {
                    const res = await fetch(url);
                    blob = await res.blob();
                  }
                  const buf = await blob.arrayBuffer();
                  const bytes = new Uint8Array(buf);
                  const finalMime = blob.type || mime || 'application/octet-stream';
                  const name = 'export-' + Date.now();
                  window.WorkspaceBlobBridge.postMessage(JSON.stringify({type:'begin', name:name, mime:finalMime}));
                  const chunk = 65536;
                  for (let i = 0; i < bytes.length; i += chunk) {
                    const slice = bytes.subarray(i, i + chunk);
                    let bin = '';
                    for (let j = 0; j < slice.length; j++) bin += String.fromCharCode(slice[j]);
                    window.WorkspaceBlobBridge.postMessage(JSON.stringify({type:'chunk', data:btoa(bin)}));
                  }
                  window.WorkspaceBlobBridge.postMessage(JSON.stringify({type:'finish'}));
                } catch (e) {
                  if (window.WorkspaceBlobBridge) {
                    window.WorkspaceBlobBridge.postMessage(JSON.stringify({type:'error', message:String(e)}));
                  }
                }
              };
            })();
        """

        private const val USAGE_PROBE_JS = """
            (function() {
              if (!window.WorkspaceUsageBridge) return;
              try {
                const txt = (document.body && document.body.innerText) ? document.body.innerText.slice(0, 6000) : '';
                const planMatch = txt.match(/\b(Free|Plus|Pro|Team|Enterprise|Max|Ultra)\b/i);
                const pctMatch = txt.match(/(\d{1,3}\s*%\s*(used|left|remaining)?)/i);
                const resetMatch = txt.match(/(resets?\s+in\s+[^\n.]{2,30})/i);
                window.WorkspaceUsageBridge.postMessage(JSON.stringify({
                  plan: planMatch ? planMatch[1] : '',
                  usage: pctMatch ? pctMatch[1] : '',
                  reset: resetMatch ? resetMatch[1] : ''
                }));
              } catch (_) {}
            })();
        """

        private const val PROFILE_PROBE_JS = """
            (function() {
              if (!window.WorkspaceProfileBridge) return;

              function cleanName(s) {
                if (typeof s !== 'string') return '';
                const v = s.split('\n')[0].trim();
                if (!v || v.length < 2 || v.length > 48) return '';
                if (/^(profile|avatar|account|menu|settings|logo|muse|claude|gemini|chatgpt|login|sign in|home|new chat)$/i.test(v)) return '';
                if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v)) return '';
                if (/^[0-9a-f]{16,}$/i.test(v)) return '';
                if (/^(usr|user|org|acc|acct|sub|id)[_-][A-Za-z0-9_-]+$/i.test(v)) return '';
                if (!v.includes(' ') && v.length >= 24 && /^[A-Za-z0-9_-]+$/.test(v)) return '';
                if (/^(https?:)?\/\//i.test(v)) return '';
                return v;
              }

              function resolveUrl(raw) {
                if (typeof raw !== 'string') return '';
                const t = raw.trim();
                if (!t) return '';
                if (t.startsWith('data:image/')) return t;
                try {
                  const u = new URL(t, location.href).href;
                  return u.startsWith('https://') ? u : '';
                } catch (_) {
                  return '';
                }
              }

              function postProfile(name, avatarUrl) {
                const n = cleanName(name);
                const a = resolveUrl(avatarUrl);
                if (!n && !a) return;
                const key = n + '|' + a;
                if (window.__slotraLastProfile === key) return;
                window.__slotraLastProfile = key;
                window.WorkspaceProfileBridge.postMessage(JSON.stringify({
                  name: n,
                  avatarUrl: a
                }));
              }

              function extractFromObj(obj, depth) {
                if (!obj || typeof obj !== 'object' || depth > 4) return null;
                const nameKeys = ['displayName', 'display_name', 'full_name', 'fullName', 'agent_name', 'agentName', 'name', 'username', 'nickname'];
                const avatarKeys = ['avatar_url', 'avatarUrl', 'avatar', 'picture', 'photoURL', 'photo_url', 'photo', 'profile_image', 'profileImage', 'image_url', 'imageUrl', 'image', 'icon_url', 'iconUrl', 'icon', 'headshot', 'portrait'];
                let foundName = '';
                let foundAvatar = '';
                for (const k of nameKeys) {
                  if (typeof obj[k] === 'string' && !foundName) foundName = cleanName(obj[k]);
                }
                if (!foundName) {
                  const first = obj.first_name || obj.firstName || obj.given_name || '';
                  const last = obj.last_name || obj.lastName || obj.family_name || '';
                  if (typeof first === 'string' && first.trim()) {
                    foundName = cleanName((first.trim() + ' ' + (typeof last === 'string' ? last.trim() : '')).trim());
                  }
                }
                if (!foundName && typeof obj.email === 'string' && obj.email.includes('@')) {
                  foundName = cleanName(obj.email.split('@')[0]);
                }
                for (const k of avatarKeys) {
                  if (typeof obj[k] === 'string' && !foundAvatar) foundAvatar = resolveUrl(obj[k]);
                }
                if (foundName && foundAvatar) return { name: foundName, avatarUrl: foundAvatar };
                if (foundAvatar || (foundName && (obj.email || obj.id || obj.user_id || obj.uid))) {
                  return { name: foundName, avatarUrl: foundAvatar };
                }
                const vals = Array.isArray(obj) ? obj : Object.values(obj);
                for (const v of vals) {
                  if (v && typeof v === 'object') {
                    const sub = extractFromObj(v, depth + 1);
                    if (sub && (sub.name || sub.avatarUrl)) return sub;
                  }
                }
                return null;
              }

              function scanStorageAndNext() {
                try {
                  const nextEl = document.getElementById('__NEXT_DATA__');
                  if (nextEl && nextEl.textContent) {
                    const res = extractFromObj(JSON.parse(nextEl.textContent), 0);
                    if (res) postProfile(res.name, res.avatarUrl);
                  }
                } catch (_) {}

                const stores = [window.localStorage, window.sessionStorage];
                for (const store of stores) {
                  if (!store) continue;
                  try {
                    for (let i = 0; i < store.length; i++) {
                      const k = store.key(i) || '';
                      if (!/(user|profile|account|session|auth|me|clerk|supabase|firebase)/i.test(k)) continue;
                      const raw = store.getItem(k);
                      if (!raw || raw[0] !== '{') continue;
                      try {
                        const res = extractFromObj(JSON.parse(raw), 0);
                        if (res) postProfile(res.name, res.avatarUrl);
                      } catch (_) {}
                    }
                  } catch (_) {}
                }
              }

              function imgToDataUrl(img) {
                try {
                  if (!img || !img.complete || !img.naturalWidth) return '';
                  const c = document.createElement('canvas');
                  c.width = 128;
                  c.height = 128;
                  const ctx = c.getContext('2d');
                  if (!ctx) return '';
                  ctx.drawImage(img, 0, 0, 128, 128);
                  const d = c.toDataURL('image/png');
                  return d && d.startsWith('data:image/png;base64,') ? d : '';
                } catch (_) {
                  return '';
                }
              }

              function scanDom() {
                try {
                  let bestImg = '';
                  let bestScore = -1;
                  let bestImgEl = null;
                  const imgs = Array.from(document.querySelectorAll('img'));
                  for (const img of imgs) {
                    const src = resolveUrl(img.currentSrc || img.src || '');
                    if (!src) continue;
                    const rect = img.getBoundingClientRect();
                    const meta = ((img.alt || '') + ' ' + (img.className || '') + ' ' + (img.getAttribute('aria-label') || '') + ' ' + (img.getAttribute('title') || '')).toLowerCase();
                    const parentMeta = ((img.parentElement && img.parentElement.className) || '').toLowerCase();
                    const looksLikeAvatarMeta = /(avatar|profile|user|account)/.test(meta + ' ' + parentMeta);
                    const looksLikeAvatarUrl = /(muse|storage\.googleapis|s3\.|r2\.|cloudfront|supabase|avatar|googleusercontent|gravatar|profile|clerk|cloudinary|fbcdn)/.test(src.toLowerCase());
                    if (rect.width === 0 && !looksLikeAvatarMeta && !looksLikeAvatarUrl) continue;
                    if (rect.width > 140 || (rect.width > 0 && rect.width < 18)) continue;
                    const style = window.getComputedStyle(img);
                    const pStyle = img.parentElement ? window.getComputedStyle(img.parentElement) : null;
                    const isCircular = /rounded-full|circle|avatar/.test(meta + ' ' + parentMeta) ||
                      (rect.width >= 20 && (parseFloat(style.borderTopLeftRadius) >= rect.width * 0.35 ||
                        (pStyle && parseFloat(pStyle.borderTopLeftRadius) >= rect.width * 0.35)));
                    let score = 0;
                    if (looksLikeAvatarMeta) score += 5;
                    if (looksLikeAvatarUrl) score += 4;
                    if (isCircular && rect.width >= 20 && rect.width <= 120) score += 3;
                    if (img.closest && img.closest('header, nav, aside')) score += 2;
                    if (rect.width >= 18 && rect.height >= 18) {
                      if (rect.top < 120 || rect.bottom > window.innerHeight - 140) score += 2;
                      if (Math.abs(rect.width - rect.height) <= 4) score += 2;
                    }
                    if (score > bestScore) {
                      bestScore = score;
                      bestImg = src;
                      bestImgEl = img;
                    }
                  }

                  if (bestScore < 3) {
                    const bgNodes = Array.from(document.querySelectorAll('header *, nav *, aside *, button, [class*="avatar"], [class*="profile"]')).slice(0, 80);
                    for (const el of bgNodes) {
                      const st = window.getComputedStyle(el);
                      const bg = st && st.backgroundImage ? st.backgroundImage : '';
                      const m = bg.match(/^url\(["']?(.+?)["']?\)$/);
                      if (!m) continue;
                      const src = resolveUrl(m[1]);
                      if (!src) continue;
                      const rect = el.getBoundingClientRect();
                      if (rect.width < 20 || rect.width > 120) continue;
                      bestImg = src;
                      bestScore = 3;
                      bestImgEl = null;
                      break;
                    }
                  }

                  let bestName = '';
                  const selectors = [
                    '[data-testid*="profile"]',
                    '[data-testid*="user"]',
                    '[class*="user-name"]',
                    '[class*="username"]',
                    '[class*="profile-name"]',
                    'button[aria-label*="Account"]',
                    'button[aria-label*="Profile"]',
                    'header img[alt]',
                    'nav img[alt]',
                    'aside img[alt]'
                  ];
                  for (const sel of selectors) {
                    const el = document.querySelector(sel);
                    if (!el) continue;
                    const cand = cleanName(el.getAttribute('alt') || el.getAttribute('aria-label') || el.getAttribute('title') || el.innerText || '');
                    if (cand) {
                      bestName = cand;
                      break;
                    }
                  }
                  if (!bestName && bestImgEl) {
                    bestName = cleanName(bestImgEl.alt || bestImgEl.getAttribute('aria-label') || bestImgEl.getAttribute('title') || '');
                    if (!bestName && bestImgEl.parentElement) {
                      bestName = cleanName(bestImgEl.parentElement.innerText || '');
                    }
                  }
                  if (bestScore >= 3 || bestName) {
                    const captured = (bestScore >= 3 && bestImgEl) ? (imgToDataUrl(bestImgEl) || bestImg) : (bestScore >= 3 ? bestImg : '');
                    postProfile(bestName, captured);
                  }
                } catch (_) {}
              }

              if (!window.__slotraFetchHooked && window.fetch) {
                window.__slotraFetchHooked = true;
                const origFetch = window.fetch;
                window.fetch = function() {
                  const p = origFetch.apply(this, arguments);
                  try {
                    const url = typeof arguments[0] === 'string' ? arguments[0] : (arguments[0] && arguments[0].url) || '';
                    if (/(me|user|profile|account|session|auth|bootstrap|init|whoami|agent|bot|persona|workspace|character|muse|config)/i.test(url)) {
                      p.then(function(resp) {
                        if (!resp || !resp.ok) return;
                        const ct = (resp.headers && resp.headers.get('content-type')) || '';
                        if (!ct.includes('json')) return;
                        resp.clone().json().then(function(data) {
                          const res = extractFromObj(data, 0);
                          if (res) postProfile(res.name, res.avatarUrl);
                        }).catch(function() {});
                      }).catch(function() {});
                    }
                  } catch (_) {}
                  return p;
                };
              }

              if (!window.__slotraXhrHooked && window.XMLHttpRequest) {
                window.__slotraXhrHooked = true;
                const origOpen = XMLHttpRequest.prototype.open;
                const origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                  this.__slotraUrl = typeof url === 'string' ? url : '';
                  return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                  try {
                    const url = this.__slotraUrl || '';
                    if (/(me|user|profile|account|session|auth|bootstrap|init|whoami|agent|bot|persona|workspace|character|muse|config)/i.test(url)) {
                      this.addEventListener('load', function() {
                        try {
                          if (this.status >= 200 && this.status < 300 && typeof this.responseText === 'string' && this.responseText[0] === '{') {
                            const res = extractFromObj(JSON.parse(this.responseText), 0);
                            if (res) postProfile(res.name, res.avatarUrl);
                          }
                        } catch (_) {}
                      });
                    }
                  } catch (_) {}
                  return origSend.apply(this, arguments);
                };
              }

              scanStorageAndNext();
              scanDom();

              if (!window.__slotraProfileTimer) {
                window.__slotraProbeTicks = 0;
                window.__slotraProfileTimer = setInterval(function() {
                  window.__slotraProbeTicks++;
                  scanStorageAndNext();
                  scanDom();
                  const parts = String(window.__slotraLastProfile || '').split('|');
                  if ((parts[0] && parts[1]) || window.__slotraProbeTicks >= 4) {
                    clearInterval(window.__slotraProfileTimer);
                    window.__slotraProfileTimer = null;
                  }
                }, 12000);
              }
            })();
        """
    }
}

@Composable
private fun BoxScope.AssistedBroadcastBar(
    lang: AppLanguage,
    onRefill: () -> Unit,
    onMarkOk: () -> Unit,
    onMarkFail: () -> Unit,
    onCancel: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shadowElevation = 6.dp,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .zIndex(12f)
            .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = Strings.broadcastAssistedHint(lang),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(onClick = onRefill) { Text(Strings.broadcastRefill(lang)) }
                Button(onClick = onMarkOk, shape = RoundedCornerShape(20.dp)) {
                    Text(Strings.broadcastMarkOk(lang))
                }
                TextButton(onClick = onMarkFail) {
                    Text(Strings.broadcastMarkFail(lang), color = LocalWorkspacePalette.current.statusError)
                }
                TextButton(onClick = onCancel) {
                    Text(Strings.broadcastCancel(lang))
                }
            }
        }
    }
}

@Composable
private fun BoxScope.FloatingAssistPill(
    slotName: String,
    desktopMode: Boolean,
    lang: AppLanguage,
    onReload: () -> Unit,
    onToggleDesktop: () -> Unit,
    onCheckIp: () -> Unit,
    onReturnDashboard: () -> Unit,
    onCloseFreeRam: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .padding(end = 10.dp)
            .zIndex(10f)
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX += dragAmount.x
                    offsetY += dragAmount.y
                }
            },
        horizontalAlignment = Alignment.End
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shadowElevation = 4.dp,
            modifier = Modifier
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outline,
                    RoundedCornerShape(24.dp)
                )
                .clip(RoundedCornerShape(24.dp))
                .clickable { expanded = !expanded }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary)
                )
                Text(
                    text = slotName,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Icon(
                    imageVector = if (expanded) AppIcons.Close else AppIcons.MoreVert,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PillMenuItem(AppIcons.Refresh, Strings.reload(lang)) {
                        expanded = false; onReload()
                    }
                    PillMenuItem(
                        AppIcons.Desktop,
                        "${Strings.desktopMode(lang)}: ${if (desktopMode) "ON" else "OFF"}"
                    ) {
                        expanded = false; onToggleDesktop()
                    }
                    PillMenuItem(AppIcons.Monitor, Strings.checkIpLabel(lang)) {
                        expanded = false; onCheckIp()
                    }
                    PillMenuItem(AppIcons.Account, Strings.backToDashboard(lang)) {
                        expanded = false; onReturnDashboard()
                    }
                    PillMenuItem(AppIcons.Power, Strings.closeAndFreeRam(lang)) {
                        expanded = false; onCloseFreeRam()
                    }
                }
            }
        }
    }
}

@Composable
private fun PillMenuItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp
        )
    }
}
