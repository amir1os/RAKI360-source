package com.raki.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Process
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

fun iconData(d: Drawable): String {
    val b = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    d.setBounds(0, 0, 192, 192)
    d.draw(Canvas(b))
    val o = ByteArrayOutputStream()
    b.compress(Bitmap.CompressFormat.PNG, 100, o)
    return "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
}

fun shortcuts(c: Context) = c.getSharedPreferences("shortcuts", Context.MODE_PRIVATE)

fun listApps(c: Context): String {
    val out = JSONArray()
    // shortcuts first as saved JSON, then installed apps
    shortcuts(c).all.values.forEach { out.put(JSONObject(it as String)) }
    val pm = c.packageManager
    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(main, 0).filter { it.activityInfo.packageName != c.packageName }.forEach {
        out.put(JSONObject().put("name", it.loadLabel(pm).toString())
            .put("pkg", it.activityInfo.packageName).put("icon", iconData(it.loadIcon(pm))))
    }
    return out.toString()
}

fun open(c: Context, key: String) {
    try {
        if (key.startsWith("psp:")) {
            openPsp(c, android.net.Uri.parse(key.removePrefix("psp:")))
        } else if (key.startsWith("wii:")) {
            openWii(c, key.removePrefix("wii:"))
        } else if (key.startsWith("wiiu:")) {
            openWiiU(c, key.removePrefix("wiiu:"))
        } else if (key.startsWith("vita:")) {
            openVita(c, key.removePrefix("vita:"))
        } else if (key.startsWith("shortcut:")) {
            val parts = key.removePrefix("shortcut:").split("|", limit = 2)
            if (parts.size < 2) {
                android.widget.Toast.makeText(c, "Invalid shortcut", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val (pkg, id) = parts
            c.getSystemService(LauncherApps::class.java).startShortcut(pkg, id, null, android.app.ActivityOptions.makeBasic().toBundle(), Process.myUserHandle())
            android.widget.Toast.makeText(c, "Shortcut sent to $pkg", android.widget.Toast.LENGTH_SHORT).show()
        } else {
            val intent = c.packageManager.getLaunchIntentForPackage(key)
            if (intent == null) {
                android.widget.Toast.makeText(c, "App not found: $key", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    } catch (e: Throwable) {
        android.util.Log.e("RAKI", "Launch failed for $key", e)
        android.widget.Toast.makeText(c, "Could not open: ${e.message ?: e.javaClass.simpleName}", android.widget.Toast.LENGTH_LONG).show()
    }
}
