package io.github.sehwan03.mediatranscriber

import android.app.Activity
import android.content.MutableContextWrapper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.sehwan03.mediatranscriber.browser.LectureBrowser
import io.github.sehwan03.mediatranscriber.browser.refine
import io.github.sehwan03.mediatranscriber.colab.ColabRunner
import io.github.sehwan03.mediatranscriber.colab.NotebookState
import io.github.sehwan03.mediatranscriber.url.Cancel
import io.github.sehwan03.mediatranscriber.url.Discovery
import io.github.sehwan03.mediatranscriber.url.Extractor
import io.github.sehwan03.mediatranscriber.url.Tools
import io.github.sehwan03.mediatranscriber.url.UrlException
import io.github.sehwan03.mediatranscriber.url.UrlVideo
import io.github.sehwan03.mediatranscriber.url.YtDlpUpdater
import io.github.sehwan03.mediatranscriber.url.findUrl
import io.github.sehwan03.mediatranscriber.url.Address
import io.github.sehwan03.mediatranscriber.url.resolveInput
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** 48 kbps 로 뽑은 음성의 초당 크기 (실제로 잰 값) */
private const val AUDIO_BYTES_PER_SEC = 5800.0

enum class Phase { Input, Finding, Working, Done }

/** 주소 → 영상 고르기 → 음성 추출 → Colab 변환 → 텍스트. 모든 상태는 메인 스레드에서만 바꾼다. */
class Controller(private val app: App) : ColabRunner.Listener {
    var phase by mutableStateOf(Phase.Input)
        private set
    var url by mutableStateOf("")
    var videos by mutableStateOf(emptyList<UrlVideo>())
        private set
    var title by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set

    /** 0~1. 알 수 없으면 null */
    var progress by mutableStateOf<Float?>(null)
        private set
    /** 예상 완료 시각 (elapsedRealtime). 알 수 없으면 null */
    var endAt by mutableStateOf<Long?>(null)
        private set
    private var eta: Eta? = null
    val percent get() = progress?.let { " ${(it * 100).toInt()}%" }.orEmpty()
    var text by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Colab 화면을 보여줘야 하는 이유. null 이면 숨긴다. */
    var attention by mutableStateOf<String?>(null)
        private set
    var web by mutableStateOf<WebView?>(null)
        private set

    /** 열려 있는 앱 안 브라우저 */
    var browser by mutableStateOf<LectureBrowser?>(null)
        private set

    private val prefs = app.getSharedPreferences("app", Activity.MODE_PRIVATE)
    var consented by mutableStateOf(prefs.getBoolean("consent", false))
        private set

    val busy get() = phase == Phase.Finding || phase == Phase.Working

    private val main = Handler(Looper.getMainLooper())
    private val runner = ColabRunner(app, this)
    private val webContext = MutableContextWrapper(app)
    private val audio = File(app.cacheDir, "audio.m4a")
    private val saved = File(app.filesDir, "result.txt")
    private var job: Cancel? = null
    private var loginOpened = false
    private var reloaded = false
    private var notifiedAt = 0L

    init {
        audio.delete()
        // 변환이 끝난 뒤 앱이 정리되어도 결과를 잃지 않게 한다
        if (saved.isFile) runCatching {
            val lines = saved.readText()
            title = lines.substringBefore('\n')
            text = lines.substringAfter('\n')
            phase = Phase.Done
        }
    }

    fun attach(activity: Activity) {
        webContext.baseContext = activity
        if (consented) prepareWeb()
    }

    fun detach(activity: Activity) {
        if (webContext.baseContext === activity) webContext.baseContext = app
    }

    /** 앱을 처음 실행했을 때 한 번만 true */
    fun firstRun(): Boolean {
        if (consented || prefs.getBoolean("opened", false)) return false
        prefs.edit { putBoolean("opened", true) }
        return true
    }

    fun agree() {
        prefs.edit { putBoolean("consent", true) }
        consented = true
        prepareWeb()
    }

    private fun prepareWeb() {
        if (web == null) web = runner.createView(webContext)
    }

    /** 다른 앱에서 공유한 글 */
    fun receive(shared: String) {
        val found = findUrl(shared) ?: return
        if (busy) return
        reset()
        url = found
    }

    /** 링크면 영상을 찾고, 그냥 글이면 앱 안 브라우저에서 검색한다 */
    fun find() {
        if (busy) return
        val address = resolveInput(url)
        if (address is Address.Search) return openBrowser()
        prepareWeb()
        videos = emptyList()
        val input = address?.url ?: url
        begin(Phase.Finding, "영상 찾는 중")
        work({ cancel ->
            val tools = Tools.get(app)
            retryAfterUpdate(tools, cancel) { Discovery(tools).find(input, cancel) }
        }) {
            videos = it
            end()
        }
    }

    /** 앱 안 브라우저로 연다. 링크가 아니면 구글 검색으로. 로그인과 재생은 사용자가 한다. */
    fun openBrowser() {
        if (busy) return
        closeBrowser()
        val start = if (url.isBlank()) "https://www.google.com/" else resolveInput(url)?.url
        error = if (start == null) UrlException.Kind.InvalidUrl.message else null
        if (start == null) return
        videos = emptyList()
        browser = LectureBrowser(webContext, start)
    }

    /** 브라우저에서 보고 있는 페이지 주소로 찾는다 (YouTube 처럼 재생만으로는 잡히지 않는 곳) */
    fun findCurrentPage() {
        val page = browser?.view?.url?.let(::findUrl) ?: return
        closeBrowser()
        url = page
        find()
    }

    fun closeBrowser() {
        browser?.destroy()
        browser = null
    }

    /** 브라우저에서 잡은 영상을 목록으로 가져온다 */
    fun takeFromBrowser() {
        val found = browser?.videos() ?: return
        if (busy) return
        closeBrowser()
        begin(Phase.Finding, "영상 확인 중")
        work({ cancel ->
            refine(found, cancel).ifEmpty { throw UrlException(UrlException.Kind.NoVideos) }
                .let { Discovery(Tools.get(app)).fillDurations(it, cancel) }
        }) {
            videos = it
            end()
        }
    }

    fun transcribe(video: UrlVideo) {
        if (busy || video.unsupportedReason != null) return
        prepareWeb()
        title = video.title
        begin(Phase.Working, "음성 추출 중")
        eta = Eta(video.durationSec)
        work({ cancel ->
            val tools = Tools.get(app)
            retryAfterUpdate(tools, cancel, usesYtDlp = video.direct == null) {
                Extractor(tools).extract(video, audio, cancel) { p ->
                    main.post {
                        if (job === cancel) {
                            progress = p
                            estimate { extracting(p, it) }
                            // 알림을 너무 자주 고치면 시스템이 버린다
                            val now = SystemClock.elapsedRealtime()
                            if (now - notifiedAt >= 1000) {
                                notifiedAt = now
                                WorkService.update()
                            }
                        }
                    }
                }
            }
        }) {
            progress = null
            status = "연결 중"
            // 길이를 모르는 영상도 뽑은 음성 크기로 어림한다
            estimate { extracted(video.durationSec ?: (audio.length() / AUDIO_BYTES_PER_SEC), it) }
            loginOpened = false
            reloaded = false
            runner.start("m4a") { target -> if (!audio.renameTo(target)) throw IOException("rename") }
        }
    }

    private fun estimate(update: Eta.(Long) -> Unit) {
        val e = eta ?: return
        e.update(SystemClock.elapsedRealtime())
        endAt = e.endAt
    }

    /** 사이트가 바뀌어 실패한 것일 수 있으면 yt-dlp 를 갱신하고 한 번만 다시 한다 */
    private fun <R> retryAfterUpdate(tools: Tools, cancel: Cancel, usesYtDlp: Boolean = true, body: () -> R): R = try {
        body()
    } catch (e: UrlException) {
        val stale = e.kind == UrlException.Kind.Failed || e.kind == UrlException.Kind.AuthRequired
        if (!usesYtDlp || !stale || !YtDlpUpdater(app, tools).update(cancel)) throw e
        body()
    }

    private fun <R> work(body: (Cancel) -> R, done: (R) -> Unit) {
        val cancel = Cancel()
        job = cancel
        thread {
            val r = runCatching { body(cancel) }
            main.post {
                if (job !== cancel) {
                    if (cancel.cancelled && !busy) audio.delete()
                    return@post
                }
                job = null
                r.onSuccess(done).onFailure { fail((it as? UrlException)?.kind?.message ?: "실패했습니다") }
            }
        }
    }

    private fun begin(next: Phase, label: String) {
        error = null
        progress = null
        endAt = null
        eta = null
        status = label
        phase = next
        WorkService.start(app)
    }

    private fun end(next: Phase = Phase.Input) {
        phase = next
        progress = null
        attention = null
        WorkService.finish()
    }

    private fun fail(message: String) {
        error = message
        end()
    }

    /** 취소하면 Colab 실행도 멈춘다 */
    fun cancel() {
        if (!busy) return
        job?.let { c -> thread { c.cancel() } }
        job = null
        runner.cancel()
        end()
    }

    /** 앱을 벗어날 때 */
    fun onHidden() = runner.releaseIdle()

    /** 앱을 끝낼 때 */
    fun shutdown() {
        cancel()
        closeBrowser()
        runner.destroy()
        web = null
    }

    fun reset() {
        if (busy) return
        closeBrowser()
        saved.delete()
        videos = emptyList()
        text = ""
        title = ""
        error = null
        url = ""
        phase = Phase.Input
    }

    override fun onState(state: NotebookState, elapsedMs: Long, uploaded: Boolean) {
        if (phase != Phase.Working) return
        val before = attention
        when (state) {
            NotebookState.Login -> {
                attention = "로그인하세요"
                if (!loginOpened) {
                    loginOpened = true
                    runner.openLogin()
                }
            }
            NotebookState.Confirm -> if (elapsedMs > 1500) attention = "확인하세요"
            NotebookState.NoGpu -> {
                runner.cancel()
                fail("Colab 사용량 초과. 나중에 다시 시도하세요")
                return
            }
            NotebookState.Ended -> {
                runner.cancel()
                fail("Colab에서 변환하지 못했습니다")
            }
            NotebookState.Stale -> Unit // ColabRunner 가 처리한다
            // 로그인 페이지에 있는 동안은 Loading 이다
            NotebookState.Loading -> if (!loginOpened && elapsedMs > 45_000) {
                if (reloaded) attention = "Colab을 확인하세요" else runner.reload()
                reloaded = true
            }
            NotebookState.Connecting, NotebookState.Clearing ->
                attention = if (elapsedMs > 90_000) "Colab을 확인하세요" else null
            NotebookState.Running -> attention = if (!uploaded && elapsedMs > 120_000) "Colab을 확인하세요" else null
        }
        val label = if (uploaded) "변환 중" else if (state == NotebookState.Running) "올리는 중" else "연결 중"
        if (status != label || attention != before) {
            if (uploaded && status != label) estimate { uploaded(it) }
            status = label
            WorkService.update()
        }
    }

    override fun onProgress(percent: Int) {
        if (phase != Phase.Working) return
        progress = maxOf(progress ?: 0f, percent / 100f)
        estimate { converting(percent / 100f, it) }
        WorkService.update()
    }

    override fun onResult(text: String) {
        this.text = text
        runCatching { saved.writeText("${title.replace('\n', ' ')}\n$text") }
        end(Phase.Done)
        if (!MainActivity.visible) runner.releaseIdle()
        WorkService.notifyDone(app, title)
    }

    override fun onError(message: String) {
        if (web != null && !runner.alive) web = null
        if (phase != Phase.Working) return
        runner.cancel()
        fail(message)
    }
}
