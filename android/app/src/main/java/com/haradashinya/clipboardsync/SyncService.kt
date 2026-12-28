package com.haradashinya.clipboardsync

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.Executors

/**
 * コピーを検知して PC に送り、PC から届いた内容をクリップボードに入れる。
 *
 * Android 10 以降、クリップボードは「フォーカスのあるアプリ」しか読めない。そこで、
 * コピーしたときに出るシステムの表示を合図に、見えない 1px の窓を一瞬だけ開いて読む。
 */
class SyncService : AccessibilityService() {
    companion object {
        /** 設定画面に出す、直近の結果。 */
        @Volatile var status = "まだ同期していません"
        @Volatile var running = false
        private const val SYSTEM_UI = "com.android.systemui"
        private const val READ_DELAY_MS = 150L
        private const val RECHECK_MS = 7_000L
        private const val MAX_AGE_MS = 10_000L
        private const val FOCUS_TIMEOUT_MS = 1_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val sender = Executors.newSingleThreadExecutor()
    private lateinit var settings: Settings
    private lateinit var receiver: Receiver
    private var reader: View? = null
    private var lastTimestamp = 0L
    private val read = Runnable { openReader() }

    override fun onServiceConnected() {
        settings = Settings(this)
        receiver = Receiver({ settings.host }) { clip ->
            if (!settings.paused) {
                applyClip(this, clip)
                status = "PC から受信: ${describe(clip)}"
            }
        }
        receiver.start()
        running = true
        Log.i(TAG, "service started")
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        closeReader()
        if (::receiver.isInitialized) receiver.stop()
        sender.shutdown()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!isCopy(event)) return
        main.removeCallbacks(read)
        main.postDelayed(read, READ_DELAY_MS)
    }

    private fun isCopy(event: AccessibilityEvent): Boolean = when (event.eventType) {
        // Android 16 の途中までは、コピーのたびに読み上げ用の文言が届く
        AccessibilityEvent.TYPE_ANNOUNCEMENT -> {
            val texts = copiedTexts()
            texts.isEmpty() || event.text.any { it.toString() in texts }
        }
        // それ以降は、コピーの表示が新しく開いたことしか分からない。
        // 通知パネルなど別の表示のこともあるので、読んだあとに時刻で見分ける
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> event.className == "android.widget.FrameLayout"
        else -> false
    }

    /** 「テキストをコピーしました」などの、いまの言語でのシステムの文言。取れなければ空。 */
    private fun copiedTexts(): Set<String> = runCatching {
        val res = packageManager.getResourcesForApplication(SYSTEM_UI)
        listOf("clipboard_text_copied", "clipboard_image_copied", "clipboard_content_copied")
            .map { res.getIdentifier(it, "string", SYSTEM_UI) }
            .filter { it != 0 }
            .map(res::getString)
            .toSet()
    }.getOrDefault(emptySet())

    private fun openReader() {
        if (reader != null || settings.paused || settings.host.isEmpty()) return
        val view = object : View(this) {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (hasFocus) {
                    readClipboard()
                    main.post { closeReader() }
                }
            }
        }
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // ALT_FOCUSABLE_IM: 開いているキーボードを閉じさせない
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSLUCENT,
        )
        reader = view
        getSystemService(WindowManager::class.java).addView(view, params)
        main.postDelayed({
            if (reader === view) {
                Log.w(TAG, "could not get focus")
                closeReader()
            }
        }, FOCUS_TIMEOUT_MS)
    }

    private fun closeReader() {
        reader?.let { getSystemService(WindowManager::class.java).removeViewImmediate(it) }
        reader = null
    }

    private fun readClipboard() {
        val manager = getSystemService(ClipboardManager::class.java)
        // 同じコピーを二度送らない。中身を読む前に時刻だけで判定する
        val timestamp = manager.primaryClipDescription?.timestamp ?: return
        if (timestamp == lastTimestamp) return
        lastTimestamp = timestamp
        // コピー以外の表示に反応したとき、前からある古い内容を送らない
        if (System.currentTimeMillis() - timestamp > MAX_AGE_MS) return
        // 表示が残っている間に続けてコピーされても合図が来ないので、消えた頃にもう一度見る
        main.postDelayed(read, RECHECK_MS)
        manager.primaryClip?.let(::send)
    }

    private fun send(data: ClipData) = sender.execute {
        try {
            val clip = toClip(this, data) ?: return@execute
            postClip(settings.host, clip)
            status = "PC へ送信: ${describe(clip)}"
            Log.i(TAG, "sent ${clip.type} ${clip.data.size} bytes")
        } catch (e: Exception) {
            status = "送信できませんでした: ${e.message}"
            Log.w(TAG, "send failed", e)
        }
    }

    private fun describe(clip: Clip) =
        if (clip.type == TYPE_PNG) "画像 ${clip.data.size / 1024} KB" else "テキスト"
}
