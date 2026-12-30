package io.github.sehwan03.mediatranscriber.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.sehwan03.mediatranscriber.Controller
import io.github.sehwan03.mediatranscriber.Phase
import io.github.sehwan03.mediatranscriber.browser.LectureBrowser
import io.github.sehwan03.mediatranscriber.clockAt
import io.github.sehwan03.mediatranscriber.remainingText
import io.github.sehwan03.mediatranscriber.url.UrlVideo
import io.github.sehwan03.mediatranscriber.url.safeFileStem
import java.io.IOException
import kotlinx.coroutines.delay

private val Round = RoundedCornerShape(12.dp)

/** 태블릿처럼 이보다 넓으면 내용을 가운데에 모은다. 좁으면 엄지가 닿는 아래쪽에 둔다. */
private val WideFrom = 600.dp
private val PanelWidth = 560.dp
private val TextWidth = 760.dp

@Composable
fun Screen(c: Controller, onStart: (() -> Unit) -> Unit, onNotifications: (() -> Unit)?) = AppTheme {
    val attention = c.attention
    Surface(Modifier.fillMaxSize(), color = C.Bg) {
        Box {
            // Colab 은 늘 뒤에 깔려 있고, 사용자가 할 일이 있을 때만 드러난다
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (attention != null) {
                        Text(attention, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        TextButton(c::cancel) { Text("취소", color = C.Dim) }
                    }
                }
                c.web?.let { ColabView(it, attention != null, Modifier.weight(1f)) }
            }
            if (attention == null) {
                Surface(Modifier.fillMaxSize(), color = C.Bg) {
                    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 20.dp)) {
                        // 알림이 꺼져 있을 때만 보인다
                        if (onNotifications != null && c.phase != Phase.Done) {
                            TextButton(onNotifications, Modifier.align(Alignment.End)) { Text("알림 켜기", color = C.Dim) }
                        }
                        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            val wide = maxWidth >= WideFrom
                            Column(
                                Modifier.widthIn(max = if (c.phase == Phase.Done) TextWidth else PanelWidth).fillMaxHeight(),
                                verticalArrangement = if (wide) Arrangement.Center else Arrangement.Top,
                            ) { Content(c, wide, onStart) }
                        }
                    }
                }
            }
            c.browser?.let { Browser(c, it) }
        }
    }
}

@Composable
private fun ColabView(web: WebView, shown: Boolean, modifier: Modifier) {
    BackHandler(shown && web.canGoBack()) { web.goBack() }
    key(web) {
        AndroidView(
            factory = {
                (web.parent as? ViewGroup)?.removeView(web)
                web
            },
            modifier = modifier.fillMaxWidth(),
            update = {
                it.importantForAccessibility =
                    if (shown) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                it.descendantFocusability = if (shown) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
                it.isFocusable = shown
                it.isFocusableInTouchMode = shown
                if (!shown) it.clearFocus()
            },
        )
    }
}

/** 로그인·재생은 사용자가 하고, 잡은 영상이 있으면 아래 버튼이 켜진다 */
@Composable
private fun Browser(c: Controller, b: LectureBrowser) = Surface(Modifier.fillMaxSize(), color = C.Bg) {
    BackHandler { if (b.view.canGoBack()) b.view.goBack() else c.closeBrowser() }
    LaunchedEffect(b.gone) { if (b.gone) c.closeBrowser() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(b.host, Modifier.weight(1f), color = C.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(c::closeBrowser) { Text("닫기", color = C.Dim) }
        }
        key(b) { AndroidView({ (b.view.parent as? ViewGroup)?.removeView(b.view); b.view }, Modifier.weight(1f).fillMaxWidth()) }
        val label = if (b.count > 0) "영상 ${b.count}개 가져오기" else if (b.drm) "DRM 미지원" else "영상을 재생하세요"
        Row(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = PanelWidth).padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Side("이 주소로 찾기", Modifier.weight(1f), onClick = c::findCurrentPage)
            Main(label, Modifier.weight(1f), enabled = b.count > 0, onClick = c::takeFromBrowser)
        }
    }
}

@Composable
private fun ColumnScope.Content(c: Controller, wide: Boolean, onStart: (() -> Unit) -> Unit) {
    when (c.phase) {
        Phase.Input -> Input(c, wide, onStart)
        Phase.Finding, Phase.Working -> Working(c, wide)
        Phase.Done -> Done(c)
    }
}

@Composable
private fun ColumnScope.Input(c: Controller, wide: Boolean, onStart: (() -> Unit) -> Unit) {
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    var asking by remember { mutableStateOf<(() -> Unit)?>(null) }
    val start = { action: () -> Unit ->
        focus.clearFocus()
        if (c.consented) onStart(action) else asking = action
    }
    BackHandler(c.videos.isNotEmpty()) { c.reset() }

    // 좁은 화면의 목록은 엄지가 닿는 아래쪽부터 쌓인다
    if (!wide) Videos(c, Modifier.weight(1f), Alignment.Bottom)
    c.error?.let {
        Text(it, Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = C.Danger, textAlign = TextAlign.Center)
    }
    OutlinedTextField(
        c.url,
        { c.url = it },
        Modifier.fillMaxWidth(),
        placeholder = { Text("주소 또는 검색어", color = C.Faint) },
        trailingIcon = {
            if (c.url.isEmpty()) {
                TextButton({ pasted(context)?.let { c.url = it } }) { Text("붙여넣기") }
            } else {
                TextButton(c::reset) { Text("지우기", color = C.Dim) }
            }
        },
        singleLine = true,
        shape = Round,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { if (c.url.isNotBlank()) start(c::find) }),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = C.Input, focusedContainerColor = C.Input, unfocusedBorderColor = C.Border, focusedBorderColor = C.Accent,
        ),
    )
    Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Side("브라우저로 열기", Modifier.weight(1f)) { start(c::openBrowser) }
        Main("영상 찾기", Modifier.weight(1f), enabled = c.url.isNotBlank()) { start(c::find) }
    }
    if (wide && c.videos.isNotEmpty()) Videos(c, Modifier.weight(1f, fill = false), Alignment.Top)

    asking?.let { action ->
        AlertDialog(
            onDismissRequest = { asking = null },
            text = { Text("음성을 내 Google Colab으로 보내 변환합니다.\n앱이 노트북을 대신 실행합니다.", fontSize = 16.sp, color = C.Text) },
            confirmButton = {
                TextButton({
                    asking = null
                    onStart(action)
                }) { Text("동의") }
            },
            dismissButton = { TextButton({ asking = null }) { Text("취소", color = C.Dim) } },
        )
    }
}

@Composable
private fun Videos(c: Controller, modifier: Modifier, align: Alignment.Vertical) = LazyColumn(
    modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(10.dp, align),
    contentPadding = PaddingValues(vertical = 16.dp),
) {
    items(c.videos) { VideoCard(it) { c.transcribe(it) } }
}

@Composable
private fun VideoCard(v: UrlVideo, onClick: () -> Unit) {
    val reason = v.unsupportedReason
    Surface(onClick, Modifier.fillMaxWidth(), enabled = reason == null, shape = Round, color = C.Card, border = BorderStroke(1.dp, C.Border)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(v.title, Modifier.weight(1f), color = if (reason == null) C.Text else C.Faint, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                reason?.let { "$it 미지원" } ?: v.durationSec?.let(::clock).orEmpty(),
                Modifier.padding(start = 12.dp), color = if (reason == null) C.Dim else C.Danger, fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun ColumnScope.Working(c: Controller, wide: Boolean) {
    Column((if (wide) Modifier else Modifier.weight(1f)).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(c.status + c.percent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (c.phase == Phase.Working) {
            Text(c.title, Modifier.padding(top = 8.dp), color = C.Dim, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        val bar = Modifier.padding(top = 28.dp).fillMaxWidth()
        c.progress?.let { p -> LinearProgressIndicator({ p }, bar, color = C.Accent, trackColor = C.Card) }
            ?: LinearProgressIndicator(bar, color = C.Accent, trackColor = C.Card)
        val context = LocalContext.current
        val now by produceState(SystemClock.elapsedRealtime()) {
            while (true) {
                delay(1000)
                value = SystemClock.elapsedRealtime()
            }
        }
        val eta = c.endAt?.let { end -> remainingText(end, now)?.let { "$it · ${clockAt(context, end)}" } }
        Text(eta.orEmpty(), Modifier.padding(top = 14.dp), color = C.Dim)
    }
    Side("취소", Modifier.fillMaxWidth().padding(top = if (wide) 28.dp else 12.dp, bottom = 12.dp), onClick = c::cancel)
}

@Composable
private fun ColumnScope.Done(c: Controller) {
    val context = LocalContext.current
    val lines = remember(c.text) { c.text.lines() }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(note) {
        if (note != null) {
            delay(1500)
            note = null
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        note = try {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write((c.text + "\n").toByteArray()) } ?: throw IOException()
            "저장함"
        } catch (_: IOException) {
            "저장하지 못했습니다"
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(c.title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(c::reset) { Text("새 변환") }
    }
    Surface(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), shape = Round, color = C.Card, border = BorderStroke(1.dp, C.Border)) {
        SelectionContainer {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(lines) { Text(it, fontSize = 16.sp, lineHeight = 24.sp) }
            }
        }
    }
    Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Side("TXT 저장", Modifier.weight(1f)) { save.launch(safeFileStem(c.title) + ".txt") }
        Main(note ?: "복사", Modifier.weight(1f)) {
            note = try {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("텍스트", c.text))
                "복사함"
            } catch (_: RuntimeException) {
                "너무 깁니다" // 클립보드로 넘길 수 있는 크기를 넘음
            }
        }
    }
}

@Composable
private fun Main(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().height(52.dp), enabled, Round) { Text(label, fontSize = 16.sp) }

@Composable
private fun Side(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, modifier.then(Modifier.height(52.dp)), enabled, Round,
    colors = ButtonDefaults.buttonColors(containerColor = C.Button, contentColor = C.Text),
) { Text(label, fontSize = 16.sp) }

private fun clock(sec: Double): String {
    val s = sec.toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun pasted(context: Context): String? =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        ?.let { io.github.sehwan03.mediatranscriber.url.findUrl(it) ?: it.trim() }
