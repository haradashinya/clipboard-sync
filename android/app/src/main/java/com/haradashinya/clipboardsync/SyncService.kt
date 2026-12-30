package com.haradashinya.clipboardsync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * PC から届いた内容をクリップボードに入れる常駐サービス。
 *
 * ユーザー補助は使わない。オンにしていると PayPay などの決済アプリが使えなくなるため。
 */
class SyncService : Service() {
    companion object {
        /** 設定画面に出す、直近の結果。 */
        @Volatile var status = "まだ同期していません"
        @Volatile var running = false
        private const val CHANNEL = "sync"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, SyncService::class.java)) }
                .onFailure { Log.w(TAG, "could not start service", it) }
        }
    }

    private lateinit var receiver: Receiver

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, notification())
        val settings = Settings(this)
        receiver = Receiver({ settings.host }) { clip ->
            if (!settings.paused) {
                applyClip(this, clip)
                status = "PC から受信: ${clip.describe()}"
            }
        }
        receiver.start()
        running = true
        Log.i(TAG, "service started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        running = false
        receiver.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "常駐", NotificationManager.IMPORTANCE_LOW),
        )
        fun open(activity: Class<*>, code: Int) = PendingIntent.getActivity(
            this, code, Intent(this, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_send)
            .setContentTitle("PC からの受信を待っています")
            .setContentIntent(open(MainActivity::class.java, 0))
            .addAction(Notification.Action.Builder(null, "PC へ送信", open(SendActivity::class.java, 1)).build())
            .setOngoing(true)
            .build()
    }
}

/** 端末の再起動後とアプリの更新後に、常駐を再開する。 */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            SyncService.start(context)
        }
    }
}
