package io.github.sehwan03.mediatranscriber

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Date

private const val PROGRESS = "progress"
private const val DONE = "done"
private const val ACTION_CANCEL = "cancel"
private const val MAX_WORK_MS = 6 * 60 * 60 * 1000L

/** elapsedRealtime 기준 시각을 "오후 5:42" 처럼 */
fun clockAt(context: Context, elapsed: Long): String =
    DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() + elapsed - SystemClock.elapsedRealtime()))

/** 다른 앱을 쓰거나 화면을 꺼도 작업이 이어지게 한다. 작업이 없으면 바로 끝난다. */
class WorkService : Service() {
    private val controller get() = (application as App).controller
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, 1, notification(), type)
        instance = this
        if (intent?.action == ACTION_CANCEL) controller.cancel()
        if (!controller.busy) {
            stopSelf()
        } else if (wake == null) {
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MediaTranscriber:work").apply { acquire(MAX_WORK_MS) }
            @Suppress("DEPRECATION")
            wifi = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MediaTranscriber:work")?.apply { acquire() }
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        channels(this)
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, WorkService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(controller.attention ?: (controller.status + controller.percent))
            .setContentText(controller.endAt?.takeIf { controller.attention == null }?.let { "${clockAt(this, it)} 완료 예정" })
            .setContentIntent(openApp(this))
            .apply {
                // 사용자를 기다리는 중에는 막대를 뺀다
                if (controller.attention == null) setProgress(100, ((controller.progress ?: 0f) * 100).toInt(), controller.progress == null)
            }
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "취소", cancel)
            .build()
    }

    /** 최근 앱 목록에서 밀어 끄면 Colab 실행도 멈춘다. 중단 명령이 전달될 시간을 준다. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        controller.shutdown()
        super.onTaskRemoved(rootIntent)
    }

    /** 시스템이 정한 백그라운드 시간(하루 6시간)을 넘김 */
    override fun onTimeout(startId: Int, fgsType: Int) = controller.cancel()

    override fun onDestroy() {
        instance = null
        wake?.takeIf { it.isHeld }?.release()
        wifi?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private var instance: WorkService? = null
        private val main = Handler(Looper.getMainLooper())

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, WorkService::class.java))
            } catch (e: IllegalStateException) {
                // 화면이 뒤에 있을 때는 시작할 수 없다. 앱을 보고 있는 동안은 그대로 진행된다.
                if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }

        fun update() {
            val s = instance ?: return
            s.getSystemService(NotificationManager::class.java).notify(1, s.notification())
        }

        /** 취소 직후 Colab 중단과 GPU 반납이 전달되도록 조금 뒤에 끝낸다 */
        fun finish() {
            main.postDelayed({ instance?.takeIf { !it.controller.busy }?.stopSelf() }, 3500)
        }

        /** 앱을 보고 있지 않을 때만 완료를 알린다 */
        fun notifyDone(context: Context, title: String) {
            if (MainActivity.visible) return
            channels(context)
            val n = NotificationCompat.Builder(context, DONE).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("변환 완료").setContentText(title).setContentIntent(openApp(context)).setAutoCancel(true).build()
            context.getSystemService(NotificationManager::class.java).notify(2, n)
        }

        fun notificationsOn(context: Context): Boolean {
            val m = context.getSystemService(NotificationManager::class.java)
            return m.areNotificationsEnabled() && m.getNotificationChannel(PROGRESS)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun clearDone(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(2)

        private fun openApp(context: Context) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )

        private fun channels(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannels(
                listOf(
                    NotificationChannel(PROGRESS, "진행", NotificationManager.IMPORTANCE_LOW),
                    NotificationChannel(DONE, "완료", NotificationManager.IMPORTANCE_DEFAULT),
                ),
            )
        }
    }
}
