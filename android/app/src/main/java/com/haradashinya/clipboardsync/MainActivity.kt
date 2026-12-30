package com.haradashinya.clipboardsync

import android.annotation.SuppressLint
import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.provider.Settings as SystemSettings

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var state: TextView
    private val refresh = object : Runnable {
        override fun run() {
            state.text = buildString {
                appendLine(if (SyncService.running) "● 動作中" else "○ 停止中")
                append(SyncService.status)
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = Settings(this)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun label(text: String) = column.addView(TextView(this).apply {
            this.text = text
            setPadding(0, pad, 0, 0)
        })

        state = TextView(this).apply { textSize = 18f }
        column.addView(state)

        label("1. PC の Tailscale の IP")
        val host = EditText(this).apply {
            setText(settings.host)
            hint = "100.x.y.z"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        column.addView(host)
        column.addView(Button(this).apply {
            text = "保存"
            setOnClickListener {
                settings.host = host.text.toString()
                SyncService.status = "保存しました"
            }
        })

        label("2. クイック設定に「PC へ送信」を追加する")
        column.addView(Button(this).apply {
            text = "タイルを追加"
            setOnClickListener { addTile() }
        })

        label("3. 電池の最適化から外す（画面を消していても受け取るため）")
        column.addView(Button(this).apply {
            text = "許可する"
            setOnClickListener { requestBatteryExemption() }
        })

        column.addView(Switch(this).apply {
            text = "一時停止"
            setPadding(0, pad, 0, 0)
            isChecked = settings.paused
            setOnCheckedChangeListener { _, on -> settings.paused = on }
        })

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(column)
        })
        // 許可しなくても同期は動く。常駐の通知が出ないだけ
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
    }

    private fun addTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, SendTile::class.java),
            getString(R.string.send_label),
            Icon.createWithResource(this, R.drawable.ic_send),
            mainExecutor,
        ) {}
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            SyncService.status = "電池の設定は済んでいます"
            return
        }
        startActivity(
            Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
        )
    }

    override fun onResume() {
        super.onResume()
        SyncService.start(this)
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }
}
