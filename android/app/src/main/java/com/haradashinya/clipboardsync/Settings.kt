package com.haradashinya.clipboardsync

import android.content.Context

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** PC の Tailscale の IP か名前。`host:port` の形ならポートも変えられる。 */
    var host: String
        get() = prefs.getString("host", "").orEmpty()
        set(v) = prefs.edit().putString("host", v.trim()).apply()

    var paused: Boolean
        get() = prefs.getBoolean("paused", false)
        set(v) = prefs.edit().putBoolean("paused", v).apply()
}
