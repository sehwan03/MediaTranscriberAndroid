package io.github.sehwan03.mediatranscriber.colab

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Colab 에 접속하지 않고, 비슷하게 만든 페이지에서 drive.js 가 창을 구분하는지 본다. */
@RunWith(AndroidJUnit4::class)
class DriveTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val drive = instrumentation.targetContext.assets.open("colab/drive.js").bufferedReader().use { it.readText() }
        .replace("NOTEBOOK", "'$NOTEBOOK_URL'").replace("(STEM)", "('mt-auto-1-1')")

    /** [ran]: 이번 변환에서 앱이 이미 실행을 눌렀는지. 스크립트가 누른 버튼이 있으면 상태 뒤에 "+눌림" 이 붙는다. */
    private fun state(dialog: String, ran: Boolean = true, setup: String = ""): String =
        run(dialog, ran, setup, "(() => { const s = ${drive.trim().removeSuffix(";")}; return s + (window.clicked ? '+눌림' : ''); })()")

    private fun run(dialog: String, ran: Boolean, setup: String, script: String, then: String? = null): String {
        val html = """<div id="gb"></div><div class="cell code"><div class="cell-execution-container"><colab-run-button></colab-run-button></div></div>$dialog
            <script>
            document.querySelector('colab-run-button').attachShadow({mode: 'open'}).innerHTML = '<button id="run-button"></button>';
            document.addEventListener('click', () => { window.clicked = true; }, true);
            ${if (ran) "window.mt = { ran: 'mt-auto-1-1', state: '', since: Date.now(), tries: 0 };" else ""}
            $setup
            </script>"""
        var result = ""
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            val web = WebView(instrumentation.targetContext)
            web.settings.javaScriptEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    fun finish(json: String) {
                        result = JSONObject("{\"v\":$json}").optString("v")
                        web.destroy()
                        done.countDown()
                    }
                    view.evaluateJavascript(script) { first ->
                        if (then == null) finish(first) else Handler(Looper.getMainLooper()).postDelayed({ view.evaluateJavascript(then) { finish(it) } }, 1500)
                    }
                }
            }
            web.loadDataWithBaseURL(NOTEBOOK_URL, html, "text/html", "utf-8", NOTEBOOK_URL)
        }
        assertTrue("페이지가 열리지 않음", done.await(15, TimeUnit.SECONDS))
        return result
    }

    @Test
    fun gpuLimitIsToldApart() {
        val ko = "<h2 slot=headline>GPU 백엔드에\n 연결할 수 없음</h2><div>현재 Colab의 사용량 제한으로 인해 GPU에 연결할 수 없습니다.</div>"
        assertEquals("nogpu", state("<md-dialog open>$ko<button>GPU 없이 연결</button></md-dialog>"))
        assertEquals("nogpu", state("<mwc-dialog open heading='Cannot connect to GPU backend'></mwc-dialog>"))
        assertEquals("nogpu", state("<md-dialog open><x-body></x-body></md-dialog>", setup = "document.querySelector('x-body').attachShadow({mode:'open'}).innerHTML = `$ko`;"))
    }

    @Test
    fun otherDialogsAreLeftToTheUser() {
        assertEquals("confirm", state("<md-dialog open>세션이 너무 많음</md-dialog>"))
        assertEquals("confirm", state("<md-dialog open>GPU 런타임에 연결되어 있지만 GPU를 사용하고 있지 않습니다.</md-dialog>"))
    }

    /** 가짜 커널로 release.js 를 돌린 뒤 [then] 의 값 */
    private fun release(force: Boolean, kernel: String, ran: Boolean = true, then: String = "log.join() + '/' + window.mt?.released"): String {
        val js = instrumentation.targetContext.assets.open("colab/release.js").bufferedReader().use { it.readText() }.replace("FORCE", "$force")
        val fake = """window.log = []; window.colab = { global: { notebook: { kernel: {
            getState: () => 'kernel idle', getEndpoint: () => 'vm', interrupt() { log.push('interrupt') },
            async unassignCurrentVm(o) { log.push('unassign:' + o.skipConfirm) }, ...{ $kernel } } } } };"""
        return run("", ran, fake, js, then)
    }

    @Test
    fun gpuIsReturned() {
        assertEquals("unassign:true/ok", release(false, ""))
        assertEquals("interrupt,unassign:true/ok", release(true, "getState: () => 'busy'"))
        // 연결 중에 취소하면 배정되기를 기다렸다가 돌려준다
        assertEquals("unassign:true/ok", release(true, "n: 0, getEndpoint() { return ++this.n > 2 ? 'vm' : undefined; }"))
        assertEquals("/failed", release(true, "async unassignCurrentVm() { throw new Error(); }"))
        // 돌려준 페이지는 다음 변환 때 새로 연다
        assertEquals("stale", release(false, "", then = drive))
    }

    @Test
    fun gpuUsedByOthersIsKept() {
        assertEquals("/undefined", release(false, "getState: () => 'busy'"))
        assertEquals("/undefined", release(true, "", ran = false))
        // 기다리는 사이 새 변환이 시작되면 돌려주지 않는다
        assertFalse("unassign" in release(true, "n: 0, getEndpoint() { if (this.n++) return 'vm'; setTimeout(() => { window.mt.ran = 'new'; }, 200); }"))
    }

    @Test
    fun dialogFromAnEarlierRunIsStale() {
        assertEquals("stale", state("<md-dialog open>GPU 백엔드에 연결할 수 없음</md-dialog>", ran = false))
        assertEquals("stale", state("<md-dialog open>세션이 너무 많음</md-dialog>", ran = false))
        assertEquals("connecting", state("<md-dialog>닫힌 창</md-dialog>", ran = false))
    }
}
