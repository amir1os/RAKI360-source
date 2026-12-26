package com.raki.launcher

import android.app.Activity
import android.content.pm.LauncherApps
import android.os.Bundle
import android.widget.Toast
import org.json.JSONObject

class PinActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val la = getSystemService(LauncherApps::class.java)
        val req = la.getPinItemRequest(intent)
        val s = req?.shortcutInfo
        if (req != null && s != null && req.isValid && req.accept()) {
            val name = (s.shortLabel ?: s.longLabel ?: s.id).toString()
            val key = "shortcut:${s.`package`}|${s.id}"
            val json = JSONObject().put("name", name).put("pkg", key)
            la.getShortcutIconDrawable(s, resources.displayMetrics.densityDpi)?.let { json.put("icon", iconData(it)) }
            shortcuts(this).edit().putString(key, json.toString()).apply()
            Toast.makeText(this, "$name → RAKI 360 (Import)", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
