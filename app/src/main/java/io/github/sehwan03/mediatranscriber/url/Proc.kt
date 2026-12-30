package io.github.sehwan03.mediatranscriber.url

import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread

/** 작업 하나의 취소. 취소하면 실행 중인 외부 프로세스를 모두 끝낸다. */
class Cancel {
    @Volatile
    var cancelled = false
        private set
    private val running = CopyOnWriteArraySet<Process>()

    fun cancel() {
        cancelled = true
        running.forEach(::killTree)
    }

    fun check() {
        if (cancelled) throw UrlException(Kind.Cancelled)
    }

    /** [process] 가 도는 동안 취소를 받을 수 있게 하고, 끝나면(예외 포함) 반드시 정리한다 */
    fun <R> watch(vararg process: Process, body: () -> R): R {
        running.addAll(process)
        try {
            check()
            val result = body()
            check()
            return result
        } catch (e: IOException) {
            check()
            throw e
        } finally {
            process.forEach { if (it.isAlive) killTree(it) }
            running.removeAll(process.toSet())
        }
    }
}

/** yt-dlp 가 띄운 ffmpeg 등 자식 프로세스까지 끝낸다 */
internal fun killTree(process: Process) {
    val pid = Regex("""pid=(\d+)""").find(process.toString())?.groupValues?.get(1)?.toIntOrNull()
    val children = pid?.let(::descendants).orEmpty()
    process.destroyForcibly()
    children.forEach { android.os.Process.killProcess(it) }
}

private fun descendants(root: Int): List<Int> {
    val parents = File("/proc").list().orEmpty().mapNotNull(String::toIntOrNull).mapNotNull { pid ->
        // "pid (이름) 상태 부모pid …" — 이름에 공백이나 괄호가 있을 수 있다
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return@mapNotNull null
        stat.substringAfterLast(") ").split(' ').getOrNull(1)?.toIntOrNull()?.let { pid to it }
    }
    val out = mutableListOf<Int>()
    var level = listOf(root)
    while (level.isNotEmpty()) {
        level = parents.filter { it.second in level && it.first !in out }.map { it.first }
        out += level
    }
    return out
}

/** 끝부분만 보관하며 읽는다 (파이프가 가득 차 프로세스가 멈추지 않게) */
internal class Tail(input: InputStream, private val keep: Int = 16 * 1024) {
    private val out = ByteArrayOutputStream()
    private val thread = thread(isDaemon = true) {
        val buffer = ByteArray(4096)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                synchronized(out) {
                    out.write(buffer, 0, n)
                    if (out.size() > keep * 2) {
                        val all = out.toByteArray()
                        out.reset()
                        out.write(all, all.size - keep, keep)
                    }
                }
            }
        } catch (_: IOException) {
            // 프로세스를 끝내면 스트림이 닫힌다
        }
    }

    fun text(): String {
        thread.join(2000)
        return synchronized(out) { out.toString("UTF-8") }
    }
}

internal class Output(val code: Int, val stdout: String, val stderr: String)

/** 실행해 출력을 모은다. 시간이 지나면 끝낸다. */
internal fun ProcessBuilder.capture(cancel: Cancel, timeoutSec: Long): Output {
    cancel.check()
    val p = start()
    p.outputStream.close()
    val err = Tail(p.errorStream)
    var timedOut = false
    val timer = thread(isDaemon = true) {
        try {
            if (!p.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)) {
                timedOut = true
                killTree(p)
            }
        } catch (_: InterruptedException) {
        }
    }
    try {
        return cancel.watch(p) {
            val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
            Output(p.waitFor(), out, err.text())
        }.also { if (timedOut) throw UrlException(Kind.Timeout) }
    } catch (e: IOException) {
        throw if (timedOut) UrlException(Kind.Timeout) else e
    } finally {
        timer.interrupt()
    }
}
