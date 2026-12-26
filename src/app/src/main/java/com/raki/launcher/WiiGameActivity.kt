package com.raki.launcher

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import com.swordfish.libretrodroid.ShaderConfig
import com.swordfish.libretrodroid.Variable
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Plays a Wii game inside RAKI 360 with the Dolphin core.
// No Dolphin app is needed: the game is drawn in this activity, and the RAKI touch controller and
// a physical gamepad send their buttons to the same core.
class WiiGameActivity : ComponentActivity() {
    private var game: GLRetroView? = null
    private lateinit var state: File
    private lateinit var path: String
    private lateinit var loading: TextView
    private var menuOpen = false
    private var select = false
    private var pad: TouchPad? = null
    private var pad2: TouchPad? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        path = intent.getStringExtra("path") ?: run { finish(); return }
        if (path.isEmpty() || !java.io.File(path).isFile) {
            Toast.makeText(this, "Game file not found: $path", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val ext = path.substringAfterLast('.').lowercase()
        if (ext !in listOf("iso", "rvz")) {
            Toast.makeText(this, "Unsupported Wii file format: .$ext (expected .iso or .rvz)", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        loading = TextView(this).apply {
            text = "Starting Dolphin…"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundColor(0x99000000.toInt())
        }
        root.addView(loading, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        // The Dolphin system files are copied on the first start, so a fresh install does not crash.
        Thread {
            try {
                val system = prepareSystem()
                runOnUiThread { startGame(root, system) }
            } catch (t: Throwable) {
                android.util.Log.e("RAKI", "Wii start failed", t)
                runOnUiThread {
                    loading.text = "Could not start the Wii core:\n${t.message ?: t.javaClass.simpleName}"
                }
            }
        }.start()
    }

    // Dolphin looks for systemDirectory/dolphin-emu/Sys (game settings, fonts, DSP files).
    private fun prepareSystem(): File {
        val system = File(filesDir, "system").apply { mkdirs() }
        val ready = File(system, "dolphin-emu/Sys/GameSettings")
        if (!ready.isDirectory || ready.list()?.isEmpty() != false) {
            copyAssets("wii/dolphin-emu", File(system, "dolphin-emu"))
        }
        return system
    }

    private fun copyAssets(from: String, to: File) {
        val children = assets.list(from) ?: return
        if (children.isEmpty()) {
            to.parentFile?.mkdirs()
            assets.open(from).use { i -> to.outputStream().use { i.copyTo(it) } }
        } else {
            to.mkdirs()
            children.forEach { copyAssets("$from/$it", File(to, it)) }
        }
    }

    private fun startGame(root: FrameLayout, system: File) {
        try {
        val saves = File(filesDir, "saves").apply { mkdirs() }
        state = File(saves, File(path).nameWithoutExtension + ".state")
        val opts = wiiOptions(this)
        val coreFile = java.io.File(applicationInfo.nativeLibraryDir, "libdolphin.so")
        if (!coreFile.isFile) {
            loading.text = "Dolphin core not found.\nPlease reinstall the app."
            return
        }
        game = GLRetroView(this, GLRetroViewData(this).apply {
            coreFilePath = coreFile.absolutePath
            gameFilePath = path
            systemDirectory = system.absolutePath
            savesDirectory = saves.absolutePath
            preferLowLatencyAudio = wiiGet(this@WiiGameActivity, "latency", "false") != "true"
            shader = when (wiiGet(this@WiiGameActivity, "shader", "default")) {
                "sharp" -> ShaderConfig.Sharp; "crt" -> ShaderConfig.CRT; "lcd" -> ShaderConfig.LCD; else -> ShaderConfig.Default
            }
            variables = opts.map { Variable(it.key, it.value) }.toTypedArray()
        })
        game?.let { lifecycle.addObserver(it) }
        root.removeView(loading)
        root.addView(game, FrameLayout.LayoutParams(-1, -1))
        if (wiiTouchOn()) {
            // First virtual DualShock controller (left half of screen) -> Dolphin port 0.
            val p = TouchPad(this, true, { a, c ->
                if (c == KeyEvent.KEYCODE_MENU || c == KeyEvent.KEYCODE_BUTTON_MODE) {
                    if (a == KeyEvent.ACTION_UP) menu()
                } else game?.sendKeyEvent(a, c, 0)
            }, { x, y -> game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, x, y, 0) },
                { x, y -> game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, x, y, 0) },
                false, true, false, "layout_wii", false, true)
            pad = p
            root.addView(p, FrameLayout.LayoutParams(-1, -1))
            // Second, fully independent virtual DualShock controller (right half of screen) -> Dolphin port 1.
            val p2 = TouchPad(this, true, { a, c ->
                if (c == KeyEvent.KEYCODE_MENU || c == KeyEvent.KEYCODE_BUTTON_MODE) {
                    if (a == KeyEvent.ACTION_UP) menu()
                } else game?.sendKeyEvent(a, c, 1)
            }, { x, y -> game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, x, y, 1) },
                { x, y -> game?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, x, y, 1) },
                false, true, false, "layout_wii2", true, false)
            pad2 = p2
            root.addView(p2, FrameLayout.LayoutParams(-1, -1))
        }
        // Make Dolphin accept input from both virtual controllers (port 0 and port 1).
        try { game?.setControllerType(0, 5); game?.setControllerType(1, 5) } catch (t: Throwable) { android.util.Log.e("RAKI", "Wii controller type setup failed", t) }
        // Log native core errors instead of swallowing them.
        lifecycleScope.launch {
            game?.getGLRetroErrors()?.collect { code -> android.util.Log.e("RAKI", "Wii GLRetro error code=$code") }
        }
        watchFrames(root)
        } catch (t: Throwable) {
            android.util.Log.e("RAKI", "Wii game start failed", t)
            runOnUiThread {
                loading.text = "Could not start the Wii game:\n${t.message ?: t.javaClass.simpleName}"
                root.removeView(loading)
                root.addView(loading, FrameLayout.LayoutParams(-1, -1))
            }
        }
    }

    private fun wiiTouchOn() = wiiGet(this, "touch", "true") == "true"

    // counts the frames the emulator view draws each second
    private fun watchFrames(root: FrameLayout) {
        val show = wiiGet(this, "fps", "false") == "true"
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

    // tells the launcher which options this core really offers
    private fun listOptions(): Boolean {
        val out = JSONArray()
        game?.getVariables()?.filter { it.key != null }?.forEach {
            out.put(JSONObject().put("key", it.key).put("description", it.description ?: "").put("value", it.value ?: ""))
        }
        if (out.length() == 0) return false
        File(filesDir, "core_options.json").writeText(out.toString())
        return true
    }

    private fun menu() {
        if (menuOpen) return
        menuOpen = true
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(File(path).nameWithoutExtension.replace('_', ' '))
            .setItems(arrayOf("Continue", "Save state", "Load state", "Graphics & settings", "Touch controls", "Exit game")) { _, i ->
                try {
                    if (i == 1) { game?.serializeState()?.let { state.writeBytes(it); note("Saved") } }
                    if (i == 2) { if (state.exists()) game?.unserializeState(state.readBytes()) else note("No save yet") }
                } catch (e: Exception) { note("Failed: ${e.message}") }
                if (i == 3) settings()
                if (i == 4) togglePad()
                if (i == 5) finish()
            }
            .setOnDismissListener { menuOpen = false }
            .show()
    }

    private fun togglePad() {
        val p = pad
        if (p == null) {
            note("Touch controls are off. Turn them on in Settings › Wii")
            return
        }
        val newVis = if (p.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        p.visibility = newVis
        pad2?.visibility = newVis
    }

    // every option the loaded core offers (Dolphin has graphics, audio, CPU and controller options)
    private fun settings() {
        val all = game?.getVariables()?.filter { it.key != null } ?: emptyList()
        val names = all.map { "${it.description?.substringBefore(';') ?: it.key}: ${it.value}" }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("Wii graphics & settings")
            .setItems(names) { _, i -> choose(all[i]) }
            .setNeutralButton("Reset") { _, _ -> saveWiiUserOptions(this, JSONObject()); note("Restart the game") }
            .show()
    }

    private fun choose(v: Variable) {
        val values = v.description?.substringAfter("; ", "")?.split('|')?.toTypedArray() ?: return
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setSingleChoiceItems(values, values.indexOf(v.value)) { d, i ->
                game?.updateVariables(Variable(v.key, values[i]))
                saveWiiUserOptions(this, wiiUserOptions(this).put(v.key!!, values[i]))
                d.dismiss()
            }.show()
    }

    private fun note(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // Physical gamepads (PS4, PS5, Xbox...) talk to the Dolphin core through the same RetroPad
    // path the touch pad uses. Android swaps A/B and X/Y compared with RetroPad.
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
