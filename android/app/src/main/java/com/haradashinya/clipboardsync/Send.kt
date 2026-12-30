package com.haradashinya.clipboardsync

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import java.util.concurrent.Executors

private val sender = Executors.newSingleThreadExecutor()
private val main = Handler(Looper.getMainLooper())

/**
 * いまのクリップボードを PC に送る、見えない画面。
 *
 * Android 10 以降、クリップボードはフォーカスのあるアプリしか読めないので、一瞬だけ前面に出て読む。
 */
open class SendActivity : Activity() {
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncService.start(this) // 画面を閉じたあとも、送り終わるまでプロセスを残す
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || started) return
        started = true
        send(content())
    }

    protected open fun content(): ClipData? = getSystemService(ClipboardManager::class.java).primaryClip

    private fun send(data: ClipData?) {
        val app = applicationContext
        val settings = Settings(app)
        val problem = when {
            settings.host.isEmpty() -> "PC の IP を設定してください"
            settings.paused -> "一時停止中です"
            data == null -> "送れる内容がありません"
            else -> null
        }
        if (problem != null) {
            report(app, problem)
            finish()
            return
        }
        sender.execute {
            try {
                // 共有された画像は、この画面が開いている間しか読めない。読み終えてから閉じる
                val clip = try {
                    toClip(app, data!!)
                } finally {
                    main.post { finish() }
                }
                if (clip == null) {
                    report(app, "送れる内容がありません")
                } else {
                    postClip(settings.host, clip)
                    Log.i(TAG, "sent ${clip.type} ${clip.data.size} bytes")
                    report(app, "PC へ送信: ${clip.describe()}")
                }
            } catch (e: Exception) {
                Log.w(TAG, "send failed", e)
                report(app, "送信できませんでした: ${e.message}")
            }
        }
    }

    private fun report(app: Context, message: String) {
        SyncService.status = message
        main.post { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
    }
}

/** 共有メニューから渡された内容を送る。ほかのアプリから開けるので、クリップボードは読まない。 */
class ShareActivity : SendActivity() {
    override fun content(): ClipData? {
        if (intent.action != Intent.ACTION_SEND) return null
        val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        if (uri != null) {
            if (uri.scheme != "content") return null
            return ClipData("", arrayOf(intent.type ?: "*/*"), ClipData.Item(uri))
        }
        return intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { ClipData.newPlainText("", it) }
    }
}

/** クイック設定の「PC へ送信」タイル。 */
class SendTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val intent = Intent(this, SendActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
