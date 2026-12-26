package com.raki.launcher

import android.app.AlertDialog
import android.os.Bundle
import android.content.Context
import android.view.*
import android.widget.Toast
import android.widget.FrameLayout
import com.swordfish.libretrodroid.ShaderConfig
import com.swordfish.libretrodroid.Variable
import androidx.activity.ComponentActivity
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import java.io.File
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class GameActivity : ComponentActivity() {
    private var game: GLRetroView? = null
    private lateinit var state: File
    private var menuOpen = false
    private var select = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra("path")
        if (path.isNullOrEmpty()) {
            Toast.makeText(this, "No game file specified", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val err = validateGameFile(path, "psp")
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val system = File(filesDir, "system")
        val data = File(system, "PPSSPP")
        if (!File(data, "ready").exists()) {
            copyAssets("PPSSPP", data)
            File(data, "ready").createNewFile()
        }
        val saves = File(filesDir, "saves").apply { mkdirs() }
        state = File(saves, File(path).nameWithoutExtension + ".state")
        val ppssppCore = java.io.File(applicationInfo.nativeLibraryDir, "libppsspp.so")
        if (!ppssppCore.isFile) {
            Toast.makeText(this, "PPSSPP core not found. Please reinstall the app.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        try {
        game = GLRetroView(this, GLRetroViewData(this).apply {
            coreFilePath = ppssppCore.absolutePath
            gameFilePath = path
            systemDirectory = system.absolutePath
            savesDirectory = saves.absolutePath
            preferLowLatencyAudio = true
            val p = pspPrefs(this@GameActivity)
            shader = when (p.getString("shader", "")) {
                "sharp" -> ShaderConfig.Sharp; "crt" -> ShaderConfig.CRT; "lcd" -> ShaderConfig.LCD; else -> ShaderConfig.Default }
            val q = p.getString("quality", "balanced")
            val v = mutableMapOf<String, String>(
                "ppsspp_cpu_core" to "JIT", "ppsspp_fast_memory" to "enabled",
                "ppsspp_internal_resolution" to when (q) { "speed" -> "480x272"; "ultra" -> "1920x1088"; else -> "960x544" },
                "ppsspp_texture_anisotropic_filtering" to if (q == "speed") "disabled" else "16x")
            val own = userOptions(this@GameActivity)   // the player's own choices win
            own.keys().forEach { k -> v[k] = own.getString(k) }
            variables = v.map { Variable(it.key, it.value) }.toTypedArray()
        })
        game?.let { lifecycle.addObserver(it) }
        val root = FrameLayout(this)
        root.addView(game)
        if (pspPrefs(this).getBoolean("touch", false)) root.addView(TouchPad(this, true, { a, c ->
            if (c == KeyEvent.KEYCODE_BUTTON_MODE) { if (a == KeyEvent.ACTION_UP) menu() } else game?.sendKeyEvent(a, c, 0)
        }, { x, y -> game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, x, y, 0) }))
        watchFrames(root)
        setContentView(root)
        } catch (t: Throwable) {
            android.util.Log.e("RAKI", "PSP game start failed", t)
            Toast.makeText(this, "Could not start the PSP game: ${t.message ?: t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // counts the frames the emulator view draws each second
    private fun watchFrames(root: FrameLayout) {
        val show = pspPrefs(this).getBoolean("fps", false)
        val hud = TextView(this).apply {
            setTextColor(Color.GREEN); textSize = 14f; setBackgroundColor(0x99000000.toInt()); setPadding(16, 6, 16, 6)
        }
        if (show) {
            root.addView(hud, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
            window.attributes = window.attributes.apply { preferredRefreshRate = 60f }
        }
        var frames = 0
        var listed = false
        lifecycleScope.launch {
            game?.getGLRetroEvents()?.collect { if (it is GLRetroView.GLRetroEvents.FrameRendered) frames++ }
        }
        val tick = Handler(Looper.getMainLooper())
        var last = android.os.SystemClock.elapsedRealtime()
        tick.postDelayed(object : Runnable {
            override fun run() {
                val now = android.os.SystemClock.elapsedRealtime()
                hud.text = "FPS ${(frames * 1000f / (now - last)).toInt()}"
                if (!listed && frames > 0) listed = listOptions()
                frames = 0; last = now
                if (!isDestroyed && (show || !listed)) tick.postDelayed(this, 1000)
            }
        }, 1000)
    }

    // tells the launcher which graphics options this core really offers
    private fun listOptions(): Boolean {
        val out = JSONArray()
        game?.getVariables()?.filter { it.key != null }?.forEach {
            out.put(JSONObject().put("key", it.key).put("description", it.description ?: "").put("value", it.value ?: ""))
        }
        if (out.length() == 0) return false
        File(filesDir, "core_options.json").writeText(out.toString())
        return true
    }

    private fun copyAssets(from: String, to: File) {
        val children = assets.list(from) ?: return
        if (children.isEmpty()) {
            assets.open(from).use { i -> to.outputStream().use { i.copyTo(it) } }
        } else {
            to.mkdirs()
            children.forEach { copyAssets("$from/$it", File(to, it)) }
        }
    }

    private fun menu() {
        if (menuOpen) return
        menuOpen = true
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("RAKI 360")
            .setItems(arrayOf("Continue", "Save state", "Load state", "Graphics & settings", "Exit game")) { _, i ->
                try {
                    if (i == 1) { game?.serializeState()?.let { state.writeBytes(it); note("Saved") } }
                    if (i == 2) { if (state.exists()) game?.unserializeState(state.readBytes()) else note("No save yet") }
                } catch (e: Exception) { note("Failed: ${e.message}") }
                if (i == 3) settings()
                if (i == 4) finish()
            }
            .setOnDismissListener { menuOpen = false }
            .show()
    }

    // every option the loaded core offers
    private fun settings() {
        val all = game?.getVariables()?.filter { it.key != null } ?: emptyList()
        val names = all.map { "${it.description?.substringBefore(';') ?: it.key}: ${it.value}" }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("PSP")
            .setItems(names) { _, i -> choose(all[i]) }
            .setNeutralButton("Reset") { _, _ -> saveUserOptions(this, JSONObject()); note("Restart the game") }
            .show()
    }

    private fun choose(v: Variable) {
        val values = v.description?.substringAfter("; ", "")?.split('|')?.toTypedArray() ?: return
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setSingleChoiceItems(values, values.indexOf(v.value)) { d, i ->
                game?.updateVariables(Variable(v.key, values[i]))
                saveUserOptions(this, userOptions(this).put(v.key!!, values[i]))
                d.dismiss()
            }.show()
    }

    private fun note(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // Physical gamepads (PS4, PS5, Xbox, Wii U Pro...) talk to the PSP core through the same
    // RetroPad path the on-screen controller uses. The Android gamepad layout swaps A/B and X/Y
    // compared with RetroPad, so those two pairs are exchanged here (same rule RetroDroid uses).
    private fun retroKey(code: Int) = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y
        KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_X
        else -> code
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e)
        val pad = isGamepadDevice(e.device)
        if (pad && !gamepadEnabled(this)) return true
        val down = e.action == KeyEvent.ACTION_DOWN
        if (code == KeyEvent.KEYCODE_BUTTON_SELECT) select = down
        if (code == KeyEvent.KEYCODE_BACK || (pad && code == KeyEvent.KEYCODE_BUTTON_MODE) ||
            (code == KeyEvent.KEYCODE_BUTTON_START && select)) {
            if (!down) menu()
            return true
        }
        game?.sendKeyEvent(e.action, if (pad) retroKey(code) else code, 0)
        return true
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        val src = e.source
        val joy = (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (!joy) return super.dispatchGenericMotionEvent(e)
        if (!gamepadEnabled(this)) return true
        game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y), 0)
        game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y), 0)
        val rx = e.getAxisValue(MotionEvent.AXIS_RX).let { if (it != 0f) it else e.getAxisValue(MotionEvent.AXIS_Z) }
        val ry = e.getAxisValue(MotionEvent.AXIS_RY).let { if (it != 0f) it else e.getAxisValue(MotionEvent.AXIS_RZ) }
        game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, rx, ry, 0)
        return true
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        @Suppress("DEPRECATION")
        if (focus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    // the game has its own process, so ending it frees the emulator core completely
    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) android.os.Process.killProcess(android.os.Process.myPid())
    }
}
