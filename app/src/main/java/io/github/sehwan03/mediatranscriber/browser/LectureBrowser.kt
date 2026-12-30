package io.github.sehwan03.mediatranscriber.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.ProfileStore
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.sehwan03.mediatranscriber.url.Page
import io.github.sehwan03.mediatranscriber.url.UrlVideo
import org.json.JSONObject

/**
 * 로그인이 필요한 강의를 여는 앱 안 브라우저. 사용자가 로그인해 재생하면 영상 요청을 잡는다.
 *
 * - 로그인은 기기에만 남고, Colab(Google) 쿠키와 섞이지 않게 저장 공간을 나눈다.
 * - http(s) 밖의 주소와 파일 다운로드, 카메라·위치 등 권한 요청은 막는다.
 * - 주소·쿠키는 로그에 남기지 않는다.
 */
@SuppressLint("SetJavaScriptEnabled")
class LectureBrowser(context: Context, startUrl: String) {
    val view = WebView(context)
    var host by mutableStateOf(Uri.parse(startUrl).host.orEmpty())
        private set
    var count by mutableIntStateOf(0)
        private set
    var drm by mutableStateOf(false)
        private set
    var gone by mutableStateOf(false)
        private set

    private val capture = Capture()
    private val main = Handler(Looper.getMainLooper())
    private val cookies: CookieManager
    private val userAgent: String

    init {
        // 다른 설정보다 먼저 해야 한다
        cookies = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            val profile = ProfileStore.getInstance().getOrCreateProfile("lecture")
            WebViewCompat.setProfile(view, profile.name)
            profile.cookieManager
        } else {
            CookieManager.getInstance()
        }
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
        }
        userAgent = view.settings.userAgentString
        cookies.setAcceptThirdPartyCookies(view, true) // 강의 플레이어가 다른 도메인의 iframe 인 경우가 많다
        view.webViewClient = Client()
        view.webChromeClient = Chrome()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            val any = setOf("*")
            WebViewCompat.addWebMessageListener(view, "mtMedia", any) { _, message, origin, _, _ -> onMessage(message, origin) }
            WebViewCompat.addDocumentStartJavaScript(
                view, context.assets.open("browser/probe.js").bufferedReader().use { it.readText() }, any,
            )
        }
        view.loadUrl(startUrl)
    }

    fun videos(): List<UrlVideo> = capture.toVideos { cookies.getCookie(it) }

    fun destroy() {
        cookies.flush()
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
        view.destroy()
    }

    private fun changed() {
        main.post {
            count = capture.usable
            drm = capture.drmHere
        }
    }

    /** 페이지가 보낸 값이라 믿지 않는다. 주소는 검증하고, 공개 페이지가 내부망 주소를 넣지 못하게 한다. */
    private fun onMessage(message: WebMessageCompat, origin: Uri) {
        if (message.type != WebMessageCompat.TYPE_STRING) return
        val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return
        val url = m.optString("url")
        when (m.optString("type")) {
            "drm" -> capture.markDrm()
            "media", "manifest" -> {
                val target = Uri.parse(url).host ?: return
                if (Page.isPrivateHost(target) && !Page.isPrivateHost(origin.host.orEmpty())) return
                val kind = classify(url, m.optString("mime")) ?: MediaKind.Video
                capture.record(url, kind, listOf("Referer" to "$origin/", "User-Agent" to userAgent), m.optDouble("duration", 0.0))
            }
            else -> return
        }
        changed()
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            request.url.scheme != "https" && request.url.scheme != "http" && request.url.toString() != "about:blank"

        /** 백그라운드 스레드. 요청은 그대로 두고 보기만 한다. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
            val url = request.url.toString()
            if (request.isForMainFrame) capture.pageStarted(url)
            val kind = classify(url)
            if (kind != null && request.method == "GET") {
                val headers = request.requestHeaders.orEmpty().toList()
                capture.record(url, kind, headers + ("User-Agent" to userAgent))
                changed()
            }
            return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            capture.pageStarted(url)
            host = Uri.parse(url).host.orEmpty()
            changed()
        }

        /** 페이지를 새로 받지 않고 주소만 바뀌는 사이트도 있다 */
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            capture.pageStarted(url)
            capture.titleChanged(view.title.orEmpty())
            changed()
        }

        override fun onPageFinished(view: WebView, url: String) = cookies.flush()

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            gone = true
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage) = true

        override fun onReceivedTitle(view: WebView, title: String?) = capture.titleChanged(title.orEmpty())
    }
}
