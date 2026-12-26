package com.raki.launcher

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.view.*
import android.widget.*

fun showCover(c: Context, data: String, title: String, full: Boolean, seconds: Int) {
    if (!Settings.canDrawOverlays(c)) return
    val wm = c.getSystemService(WindowManager::class.java)
    val box = FrameLayout(c).apply { setBackgroundColor(Color.BLACK) }
    val image = ImageView(c)
    try {
        val bytes = Base64.decode(data.substringAfter(","), Base64.DEFAULT)
        image.setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    } catch (e: Exception) { }
    image.scaleType = if (full) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.CENTER
    box.addView(image, FrameLayout.LayoutParams(-1, -1))
    val text = TextView(c).apply { text = title; textSize = 28f; setTextColor(Color.WHITE); setShadowLayer(12f, 0f, 2f, Color.BLACK); setPadding(80, 0, 80, 60) }
    box.addView(text, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
    @Suppress("DEPRECATION")
    box.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    val p = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_FULLSCREEN,
        PixelFormat.OPAQUE)
    if (android.os.Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    p.screenOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    val close = Runnable { if (box.isAttachedToWindow) wm.removeView(box) }
    box.setOnClickListener { close.run() }
    wm.addView(box, p)
    Handler(Looper.getMainLooper()).postDelayed(close, seconds * 1000L)
}
