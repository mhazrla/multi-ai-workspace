package id.workspace.multiai.core

import android.content.Context
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

data class WebViewStatus(
    val packageName: String,
    val versionName: String,
    val supportsWebMessageListener: Boolean,
    val supportsProxyOverride: Boolean
) {
    val isHealthy: Boolean
        get() = supportsWebMessageListener && supportsProxyOverride
}

object WebViewCompatCheck {
    fun inspect(context: Context): WebViewStatus {
        val pkg = WebViewCompat.getCurrentWebViewPackage(context)
        return WebViewStatus(
            packageName = pkg?.packageName ?: "unknown",
            versionName = pkg?.versionName ?: "unknown",
            supportsWebMessageListener = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER),
            supportsProxyOverride = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        )
    }
}
