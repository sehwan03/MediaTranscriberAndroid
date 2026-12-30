package io.github.sehwan03.mediatranscriber.colab

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONObject
import org.json.JSONTokener

private const val TAG = "Colab"
private const val POLL_MS = 500L
private const val MAX_RETRIES = 3
private const val REFRESH_MS = 5000L

/** 이어서 변환할 수 있게 GPU 를 잠깐 남겨 두는 시간 */
private const val KEEP_GPU_MS = 3 * 60_000L
private const val CHUNK = 768 * 1024 // base64 로 바꿀 때 남는 글자가 없도록 3의 배수

/**
 * Colab 노트북 자동 진행. 로그인과 Colab 확인 창은 사용자가 하고(GitHub 노트북 경고만 예외),
 * 실행·음성 올리기·결과 받기를 대신한다. 모든 함수는 메인 스레드에서 부른다.
 *
 * 로그에는 상태 이름만 남긴다 (주소·쿠키·변환 내용은 남기지 않는다).
 */
class ColabRunner(private val context: Context, private val listener: Listener) {
    interface Listener {
        fun onState(state: NotebookState, elapsedMs: Long, uploaded: Boolean)
        fun onProgress(percent: Int)
        fun onResult(text: String)
        fun onError(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val audioDir = File(context.cacheDir, "colab")
    private val driveJs = asset("drive.js")
    private val releaseJs = asset("release.js")

    private var web: WebView? = null
    @Volatile
    private var wait: ColabWait? = null
    private var state = NotebookState.Loading
    private var since = 0L
    private var uploaded = false

    /** 노트북 페이지를 열지 못했다 (네트워크 끊김 등) */
    private var failed = false
    private var retries = 0

    /** 이전 변환이 남긴 창을 없애려고 페이지를 새로 연 시각 (0 이면 아직) */
    private var refreshedAt = 0L

    /** 결과를 받은 시각. 0 이 아니면 아직 GPU 를 돌려주지 않았다. */
    private var doneAt = 0L
    private val releaseLater = Runnable { releaseIdle() }

    /** 웹 화면이 살아 있는지 */
    val alive get() = web != null

    /** 이전에 강제 종료되어 남은 음성을 지운다 */
    init {
        audioDir.deleteRecursively()
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun createView(activity: Context): WebView {
        val view = KeepRunningWebView(activity)
        web = view
        // 높이가 정해지지 않으면 페이지의 vh 단위가 0 이 되어 노트북 셀이 보이지 않는다
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = true // onShowFileChooser 로 넘긴 content: 주소를 읽는 데 필요하다
        }
        // 출력 영역이 다른 도메인의 iframe 이라 제3자 쿠키가 필요하다
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        // 화면에 보이지 않아도 변환이 끝날 때까지 돌아야 한다
        view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        view.webViewClient = Client()
        view.webChromeClient = Chooser()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            val origins = setOf("https://*.googleusercontent.com")
            WebViewCompat.addWebMessageListener(view, "mtApp", origins) { _, message, origin, _, reply ->
                onMessage(message, origin, reply)
            }
            WebViewCompat.addDocumentStartJavaScript(view, asset("frame.js"), origins)
        } else {
            listener.onError("Android System WebView를 업데이트하세요")
        }
        view.loadUrl(NOTEBOOK_URL)
        return view
    }

    fun reload() {
        failed = false
        since = SystemClock.elapsedRealtime()
        web?.loadUrl(NOTEBOOK_URL)
    }

    /** 페이지의 로그인 링크를 연다. 입력은 사용자가 한다. */
    fun openLogin() {
        web?.evaluateJavascript("document.querySelector('#gb a[href*=\"ServiceLogin\"]')?.click()", null)
    }

    /** [source] 를 올려 변환한다. 음성은 복사해 쓰고, 끝나면(성공·실패·취소) 지운다. */
    fun start(extension: String, source: (File) -> Unit) {
        finish(stop = true)
        main.removeCallbacks(releaseLater)
        doneAt = 0
        val stem = uploadStem(System.currentTimeMillis() / 1000, 1)
        val audio = File(audioDir, "$stem.$extension")
        try {
            audioDir.mkdirs()
            source(audio)
        } catch (e: java.io.IOException) {
            audioDir.deleteRecursively()
            listener.onError("음성을 준비하지 못했습니다")
            return
        }
        Log.i(TAG, "음성 준비됨: ${audio.length() / 1024} KB")
        wait = ColabWait(stem, audio)
        syncVisibility()
        uploaded = false
        retries = 0
        refreshedAt = 0
        // 로그인하다 취소하면 노트북이 아닌 페이지에 남아 있다
        if (failed || !isColabPage(web?.url)) reload()
        state = NotebookState.Loading
        since = SystemClock.elapsedRealtime()
        main.post(poll)
    }

    fun cancel() = finish(stop = true)

    /** 변환을 마치고 남겨 둔 GPU 를 돌려준다. 앱을 벗어나면 시스템이 앱을 멈출 수 있어 바로 부른다. */
    fun releaseIdle() {
        if (doneAt == 0L || wait != null) return
        val justDone = SystemClock.elapsedRealtime() - doneAt < 10_000
        main.removeCallbacks(releaseLater)
        doneAt = 0
        release(force = justDone)
    }

    private fun release(force: Boolean) {
        val view = web?.takeIf { isColabPage(it.url) } ?: return
        view.evaluateJavascript(releaseJs.replace("FORCE", force.toString())) { Log.i(TAG, "GPU 반납: $it") }
        main.postDelayed({
            if (web == view) view.evaluateJavascript("window.mt?.released ?? ''") { Log.i(TAG, "GPU 반납 결과: $it") }
        }, 3000)
    }

    /**
     * 앱이 뒤로 가거나 화면이 꺼지면 WebView 는 페이지를 멈추고, Colab 은 업로드와 결과 받기를 하지 않는다.
     * 변환하는 동안만 계속 보이는 것으로 둔다.
     */
    private inner class KeepRunningWebView(context: Context) : WebView(context) {
        private var real = VISIBLE

        override fun onWindowVisibilityChanged(visibility: Int) {
            real = visibility
            super.onWindowVisibilityChanged(if (wait != null) VISIBLE else visibility)
        }

        fun sync() = onWindowVisibilityChanged(real)
    }

    private fun syncVisibility() {
        (web as? KeepRunningWebView)?.sync()
    }

    fun destroy() {
        finish(stop = true)
        releaseIdle()
        CookieManager.getInstance().flush()
        val view = web ?: return
        web = null
        // 중단과 GPU 반납이 Colab 에 전달될 시간을 준다
        main.postDelayed({
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }, 3500)
    }

    private fun finish(stop: Boolean) {
        if (wait == null) return
        wait = null
        main.removeCallbacks(poll)
        audioDir.deleteRecursively()
        syncVisibility()
        if (stop) release(force = true)
    }

    private val poll = object : Runnable {
        override fun run() {
            val current = wait ?: return
            val view = web ?: return
            val js = driveJs.replace("NOTEBOOK", JSONObject.quote(NOTEBOOK_URL).replace("\\/", "/"))
                .replace("(STEM)", "(${JSONObject.quote(current.stem)})")
            view.evaluateJavascript(js) { json ->
                if (wait == current) onPolled(json)
            }
            main.postDelayed(this, POLL_MS)
        }
    }

    private fun onPolled(json: String?) {
        val name = json?.let { runCatching { JSONTokener(it).nextValue() }.getOrNull() } as? String
        val now = SystemClock.elapsedRealtime()
        var next = NotebookState.parse(name.orEmpty())
        if (next == NotebookState.Stale) {
            if (refreshedAt == 0L) {
                Log.i(TAG, "페이지를 새로 엶")
                refreshedAt = now
                reload()
            }
            // 새로 열어도 있는 창은 사용자가 판단한다
            next = if (now - refreshedAt < REFRESH_MS) NotebookState.Loading else NotebookState.Confirm
        }
        if (next != state) {
            Log.i(TAG, "상태: $next")
            state = next
            since = now
        }
        listener.onState(state, now - since, uploaded)
    }

    private fun onMessage(message: WebMessageCompat, origin: Uri, reply: JavaScriptReplyProxy) {
        val current = wait ?: return
        if (!isColabPage(web?.url) || !isColabOrigin(origin.toString())) return
        if (message.type != WebMessageCompat.TYPE_STRING) return
        val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return
        when (m.optString("type")) {
            "ready" -> {
                Log.i(TAG, "업로드 칸 발견")
                send(current, reply)
            }
            "uploaded" -> {
                uploaded = m.optBoolean("ok")
                Log.i(TAG, "음성 넣음: $uploaded")
            }
            "progress" -> if (uploaded) listener.onProgress(m.optInt("percent").coerceIn(0, 100))
            "result" -> {
                val text = m.optString("text")
                if (text.length > MAX_RESULT_CHARS || !current.accepts(origin.toString(), m.optString("url"), m.optString("name"))) {
                    Log.w(TAG, "다른 다운로드를 막음")
                    return
                }
                Log.i(TAG, "결과 받음")
                finish(stop = false)
                doneAt = SystemClock.elapsedRealtime()
                main.postDelayed(releaseLater, KEEP_GPU_MS)
                listener.onResult(cleanResult(text))
            }
            "result-failed" -> listener.onError("결과를 읽지 못했습니다")
        }
    }

    /** 음성을 나눠서 iframe 에 보낸다 */
    private fun send(current: ColabWait, reply: JavaScriptReplyProxy) {
        val binary = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)
        io.execute {
            fun post(block: () -> Unit) = main.post { if (wait == current) block() }
            try {
                val begin = JSONObject().put("type", "begin").put("name", current.audio.name)
                    .put("mime", "audio/mp4").put("size", current.audio.length())
                post { reply.postMessage(begin.toString()) }
                current.audio.inputStream().use { input ->
                    val buffer = ByteArray(CHUNK)
                    while (wait == current) {
                        var n = 0
                        while (n < CHUNK) {
                            val read = input.read(buffer, n, CHUNK - n)
                            if (read < 0) break
                            n += read
                        }
                        if (n == 0) break
                        val part = buffer.copyOf(n)
                        if (binary) {
                            post { reply.postMessage(part) }
                        } else {
                            val data = Base64.encodeToString(part, Base64.NO_WRAP)
                            val chunk = JSONObject().put("type", "chunk").put("data", data).toString()
                            post { reply.postMessage(chunk) }
                        }
                    }
                }
                post { reply.postMessage("{\"type\":\"end\"}") }
            } catch (e: java.io.IOException) {
                post { listener.onError("음성을 읽지 못했습니다") }
            }
        }
    }

    private fun asset(name: String) = context.assets.open("colab/$name").bufferedReader().use { it.readText() }

    private inner class Client : WebViewClient() {
        // 웹 주소만 연다 (intent: 등으로 다른 앱이 열리지 않게)
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            request.url.scheme != "https" && request.url.toString() != "about:blank"

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            Log.w(TAG, "페이지를 열지 못함: ${error.errorCode}")
            failed = true
            // 변환 중이 아니면 다음 변환을 시작할 때 다시 연다
            if (wait == null) return
            if (++retries > MAX_RETRIES) {
                finish(stop = false)
                listener.onError("인터넷 연결을 확인하세요")
            } else {
                main.postDelayed({ if (wait != null && failed) reload() }, 2000L * retries)
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            CookieManager.getInstance().flush()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "웹 화면이 종료됨")
            finish(stop = false)
            main.removeCallbacks(releaseLater)
            doneAt = 0
            if (web == view) web = null
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            listener.onError("Colab이 멈췄습니다. 다시 시도하세요")
            return true
        }
    }

    /** 사용자가 직접 「파일 선택」을 눌러도 준비한 음성이 들어가게 한다 (자동으로 안 될 때의 대안) */
    private inner class Chooser : WebChromeClient() {
        // 페이지가 콘솔에 찍는 내용(주소 등)을 기기 로그에 남기지 않는다
        override fun onConsoleMessage(message: ConsoleMessage) = true

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            val current = wait?.takeIf { isColabPage(view.url) }
            Log.i(TAG, "파일 선택 창 요청")
            callback.onReceiveValue(
                current?.let { arrayOf(FileProvider.getUriForFile(context, "${context.packageName}.files", it.audio)) },
            )
            if (current != null) uploaded = true
            return true
        }
    }
}
