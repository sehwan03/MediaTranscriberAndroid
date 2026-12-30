package io.github.sehwan03.mediatranscriber

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.sehwan03.mediatranscriber.ui.Screen

class MainActivity : ComponentActivity() {
    private val controller get() = (application as App).controller
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private var notificationsOn by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        controller.attach(this)
        if (savedInstanceState == null) receive(intent)
        // 처음 실행할 때 한 번만 묻는다. 거절해도 변환은 된다 (알림만 없다).
        if (controller.firstRun() && Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { Screen(controller, ::start, if (notificationsOn) null else ::openNotificationSettings) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let(controller::receive)
    }

    private fun start(action: () -> Unit) {
        controller.agree()
        action()
    }

    private fun openNotificationSettings() =
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

    /** 알림 질문이나 설정 화면에서 돌아올 때마다 다시 본다 */
    override fun onResume() {
        super.onResume()
        val on = WorkService.notificationsOn(this)
        if (on && !notificationsOn) WorkService.update()
        notificationsOn = on
    }

    override fun onStart() {
        super.onStart()
        visible = true
        WorkService.clearDone(this)
        controller.browser?.view?.onResume()
    }

    override fun onStop() {
        visible = false
        controller.onHidden()
        controller.browser?.view?.onPause() // 강의 소리가 뒤에서 계속 나지 않게
        super.onStop()
    }

    override fun onDestroy() {
        controller.detach(this)
        super.onDestroy()
    }

    companion object {
        var visible = false
            private set
    }
}
