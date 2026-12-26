package com.raki.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import info.cemu.cemu.nativeinterface.NativeEmulation
import info.cemu.cemu.nativeinterface.NativeGameTitles
import info.cemu.cemu.nativeinterface.NativeGraphicPacks
import info.cemu.cemu.nativeinterface.NativeInput
import info.cemu.cemu.nativeinterface.NativeSettings
import info.cemu.cemu.nativeinterface.NativeSwkbd
import java.io.File

// Plays a Wii U game inside RAKI 360 with the Cemu core (no Cemu app, no Cemu screens).
class WiiUGameActivity : Activity() {
    private lateinit var path: String
    private lateinit var root: FrameLayout
    private lateinit var tv: SurfaceView
    private lateinit var padView: SurfaceView
    private lateinit var loading: TextView
    private lateinit var pad: TouchPad

    private var coreReady = false
    private var started = false
    private var ready = false
    private var titleId = 0L
    private var setMain = false
    private var setPad = false
    private var destroyedMain = false
    private var destroyedPad = false
    private var pendingW = 0
    private var pendingH = 0
    private var menuOpen = false
    private var inputEnabled = true
    private var tvReplaced = false
    private var kbDialog: AlertDialog? = null
    private var gamepads: List<InputDevice> = emptyList()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        path = intent.getStringExtra("path") ?: run { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        tv = SurfaceView(this)
        root.addView(tv, FrameLayout.LayoutParams(-1, -1))

        loading = TextView(this).apply {
            text = "Starting Cemu…"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
        }
        root.addView(loading, FrameLayout.LayoutParams(-1, -1))

        // Wii U touch controller: d-pad, both sticks, A/B/X/Y, L/R, ZL/ZR, −, +, HOME
        pad = TouchPad(this, true, { a, c -> onPadKey(a, c) }, { x, y -> onStick(false, x, y) }, { x, y -> onStick(true, x, y) }, true)
        pad.visibility = if (padShown()) View.VISIBLE else View.GONE
        root.addView(pad, FrameLayout.LayoutParams(-1, -1))

        // The GamePad screen is shown as a small window in the middle of the screen (game menu).
        padView = SurfaceView(this)
        padView.visibility = View.GONE
        padView.setOnTouchListener { _, e ->
            if (!ready) return@setOnTouchListener true
            val i = e.actionIndex
            val x = e.getX(i).toInt(); val y = e.getY(i).toInt()
            try {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> NativeInput.onTouchDown(x, y, false)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> NativeInput.onTouchUp(x, y, false)
                    MotionEvent.ACTION_MOVE -> NativeInput.onTouchMove(x, y, false)
                }
            } catch (t: Throwable) { }
            true
        }
        root.addView(padView, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.36f).toInt(),
            (resources.displayMetrics.widthPixels * 0.36f * 9f / 16f).toInt(), Gravity.CENTER))

        setContentView(root)

        tv.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {}
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {
                pendingW = w; pendingH = ht
                if (coreReady) mainSurface(h, w, ht)
            }
            override fun surfaceDestroyed(h: SurfaceHolder) {
                if (!coreReady || !setMain) return
                try {
                    NativeEmulation.pauseTitle()
                    setMain = false
                    destroyedMain = true
                } catch (t: Throwable) { }
            }
        })

        padView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {}
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {
                if (!coreReady || setPad) return
                try {
                    NativeEmulation.setSurfaceSize(w, ht, false)
                    NativeEmulation.setSurface(h.surface, false)
                    if (!destroyedMain) NativeEmulation.initializeSurface(false)
                    setPad = true
                    destroyedPad = false
                } catch (t: Throwable) { fail(t) }
            }
            override fun surfaceDestroyed(h: SurfaceHolder) {
                if (!coreReady || !setPad) return
                try {
                    NativeEmulation.clearPadSurface()
                    setPad = false
                    destroyedPad = true
                } catch (t: Throwable) { }
            }
        })

        NativeSwkbd.SwkbdState.listener = { state -> runOnUiThread { if (state == null) dismissKeyboard() else showKeyboard(state) } }

        Thread {
            try {
                initCemu(applicationContext)
                applyCemuSettings(applicationContext)
            } catch (t: Throwable) { fail(t); return@Thread }
            runOnUiThread {
                coreReady = true
                if (tv.holder.surface.isValid && pendingW > 0) mainSurface(tv.holder, pendingW, pendingH)
            }
        }.start()
    }

    // "touch" is written as a string by both the launcher settings page and the in-game menu.
    private fun padShown() = (wiiuPrefs(this).all["touch"]?.toString() ?: "true") == "true"

    private fun mainSurface(holder: SurfaceHolder, w: Int, h: Int) {
        if (!coreReady) return
        try {
            NativeEmulation.setSurfaceSize(w, h, true)
            if (setMain) return
            NativeEmulation.setSurface(holder.surface, true)
            if (destroyedMain) NativeEmulation.resumeTitle()
            setMain = true
            if (setPad) NativeEmulation.initializeSurface(false)
            destroyedMain = false
            if (!started) { started = true; startEmulation() }
        } catch (t: Throwable) { fail(t) }
    }

    // Same order as Cemu's EmulationViewModel: prepare -> systems -> renderer -> launch.
    private fun startEmulation() {
        Thread {
            try {
                val r = NativeEmulation.prepareTitle(path)
                if (r != NativeEmulation.PrepareTitleResult.SUCCESSFUL) {
                    failMsg(when (r) {
                        NativeEmulation.PrepareTitleResult.ERROR_GAME_BASE_FILES_NOT_FOUND -> "The base game files were not found."
                        NativeEmulation.PrepareTitleResult.ERROR_NO_DISC_KEY -> "This game is encrypted and needs its disc key. Add keys.txt once, then the game starts."
                        NativeEmulation.PrepareTitleResult.ERROR_NO_TITLE_TIK -> "Missing title.tik for this game."
                        else -> "This file cannot be opened as a Wii U game."
                    }, r == NativeEmulation.PrepareTitleResult.ERROR_NO_DISC_KEY)
                    return@Thread
                }
                titleId = currentBaseTitleId()
                applyPerGamePrefs(applicationContext, path, titleId)
                setupWiiuController()
                NativeEmulation.initializeSystems()
                NativeEmulation.initializeRenderer()
                NativeEmulation.initializeSurface(true)
                NativeEmulation.launchTitle()
                runOnUiThread {
                    ready = true
                    loading.visibility = View.GONE
                    refreshGamepads()
                }
            } catch (t: Throwable) { fail(t) }
        }.start()
    }

    // Cemu sends touch and gamepad input to an "emulated controller". Slot 0 must be a
    // Wii U GamePad (VPAD), or the buttons of the touch pad and of a physical gamepad
    // have nowhere to go and the game ignores them.
    private fun setupWiiuController() {
        try {
            NativeInput.setControllerType(0, NativeInput.EmulatedControllerType.VPAD)
            android.util.Log.i("RAKI", "Wii U controller 0 type = " + NativeInput.getControllerType(0))
        } catch (t: Throwable) { android.util.Log.e("RAKI", "Wii U controller setup failed", t) }
    }

    private fun fail(t: Throwable) {
        android.util.Log.e("RAKI", "Wii U emulation failed", t)
        failMsg(t.message ?: t.javaClass.simpleName)
    }

    private fun failMsg(message: String, discKey: Boolean = false) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            loading.visibility = View.GONE
            pad.visibility = View.GONE
            // The key error box also says what is in keys.txt and what is missing (WiiuKeys.kt).
            val msg = if (discKey) "$message\n\n" + diagnoseKeys(this, path) else message
            val b = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Wii U")
                .setMessage(msg)
                .setCancelable(false)
                .setPositiveButton(if (discKey) "Choose key file" else "Exit") { _, _ -> if (discKey) pickKeys() else quit() }
            if (discKey) b.setNegativeButton("Exit") { _, _ -> quit() }
            b.show()
        }
    }

    // Lets the player pick keys.txt (or a single .key file) from the error box itself;
    // the game starts again as soon as a valid key file is saved.
    private fun pickKeys() {
        try {
            val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream"))
            }
            startActivityForResult(i, 771)
        } catch (t: Throwable) {
            Toast.makeText(this, "Could not open the file picker", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 771 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            // Check the file first: only a file with at least one 32 character hex key is saved.
            val result = importKeysUri(this, uri)
            if (result.startsWith("error")) {
                AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("keys.txt")
                    .setMessage(result.removePrefix("error:").trim())
                    .setCancelable(false)
                    .setPositiveButton("Choose again") { _, _ -> pickKeys() }
                    .setNegativeButton("Exit") { _, _ -> quit() }
                    .show()
                return
            }
            Toast.makeText(this, "$result. Starting the game…", Toast.LENGTH_LONG).show()
            // Cemu keeps the key cache for the whole process, so the game must start in a new process.
            // MainActivity runs in the main process and opens a fresh Wii U game window after this one closes.
            val relaunch = android.content.Intent(this, MainActivity::class.java)
                .putExtra("relaunch_wiiu", path)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(relaunch)
            quit()
        } catch (t: Throwable) {
            Toast.makeText(this, "Could not read the file: ${t.message ?: t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun quit() {
        finish()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun restart() {
        startActivity(android.content.Intent(this, WiiUGameActivity::class.java).putExtra("path", path))
        quit()
    }

    // ---- RAKI touch pad -> Cemu VPAD ----

    private fun onPadKey(action: Int, code: Int) {
        val down = action == KeyEvent.ACTION_DOWN
        if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_BUTTON_MODE) {   // HOME / ≡ button -> RAKI game menu
            if (!down) runOnUiThread { openMenu() }
            return
        }
        if (!ready || !inputEnabled) return
        val id = when (code) {
            KeyEvent.KEYCODE_BUTTON_B -> NativeInput.VPADButton.B
            KeyEvent.KEYCODE_BUTTON_A -> NativeInput.VPADButton.A
            KeyEvent.KEYCODE_BUTTON_Y -> NativeInput.VPADButton.Y
            KeyEvent.KEYCODE_BUTTON_X -> NativeInput.VPADButton.X
            KeyEvent.KEYCODE_BUTTON_L1 -> NativeInput.VPADButton.L
            KeyEvent.KEYCODE_BUTTON_R1 -> NativeInput.VPADButton.R
            KeyEvent.KEYCODE_BUTTON_L2 -> NativeInput.VPADButton.ZL
            KeyEvent.KEYCODE_BUTTON_R2 -> NativeInput.VPADButton.ZR
            KeyEvent.KEYCODE_BUTTON_START -> NativeInput.VPADButton.PLUS
            KeyEvent.KEYCODE_BUTTON_SELECT -> NativeInput.VPADButton.MINUS
            KeyEvent.KEYCODE_DPAD_UP -> NativeInput.VPADButton.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> NativeInput.VPADButton.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> NativeInput.VPADButton.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> NativeInput.VPADButton.RIGHT
            else -> return
        }
        try { NativeInput.onOverlayButton(0, id, down) } catch (t: Throwable) { }
    }

    private fun onStick(right: Boolean, x: Float, y: Float) {
        if (!ready) return
        val up = if (y < 0f) -y else 0f
        val down = if (y > 0f) y else 0f
        val left = if (x < 0f) -x else 0f
        val rightVal = if (x > 0f) x else 0f
        try {
            if (right) {
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKR_UP, up)
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKR_DOWN, down)
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKR_LEFT, left)
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKR_RIGHT, rightVal)
            } else {
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKL_UP, up)
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKL_DOWN, down)
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKL_LEFT, left)
                NativeInput.onOverlayAxis(0, NativeInput.VPADButton.STICKL_RIGHT, rightVal)
            }
        } catch (t: Throwable) { }
    }

    // buttons held when a dialog opens must not stay pressed inside the game
    private fun releaseTouch() {
        if (!ready) return
        try {
            listOf(NativeInput.VPADButton.A, NativeInput.VPADButton.B, NativeInput.VPADButton.X, NativeInput.VPADButton.Y,
                NativeInput.VPADButton.L, NativeInput.VPADButton.R, NativeInput.VPADButton.ZL, NativeInput.VPADButton.ZR,
                NativeInput.VPADButton.PLUS, NativeInput.VPADButton.MINUS, NativeInput.VPADButton.HOME,
                NativeInput.VPADButton.UP, NativeInput.VPADButton.DOWN, NativeInput.VPADButton.LEFT, NativeInput.VPADButton.RIGHT)
                .forEach { NativeInput.onOverlayButton(0, it, false) }
            listOf(NativeInput.VPADButton.STICKL_UP, NativeInput.VPADButton.STICKL_DOWN, NativeInput.VPADButton.STICKL_LEFT, NativeInput.VPADButton.STICKL_RIGHT,
                NativeInput.VPADButton.STICKR_UP, NativeInput.VPADButton.STICKR_DOWN, NativeInput.VPADButton.STICKR_LEFT, NativeInput.VPADButton.STICKR_RIGHT)
                .forEach { NativeInput.onOverlayAxis(0, it, 0f) }
        } catch (t: Throwable) { }
    }

    // ---- Physical gamepads (Bluetooth / USB) ----

    private val isGamepad = { d: InputDevice ->
        !d.isVirtual && ((d.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (d.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (d.sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD)
    }

    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refreshGamepads()
        override fun onInputDeviceRemoved(deviceId: Int) = refreshGamepads()
        override fun onInputDeviceChanged(deviceId: Int) = refreshGamepads()
    }

    private fun inputManager() = getSystemService(Context.INPUT_SERVICE) as InputManager

    private fun refreshGamepads() {
        if (!ready) return
        if (!gamepadEnabled(this)) {
            gamepads = emptyList()
            try { NativeInput.setControllers(emptyArray()) } catch (t: Throwable) { }
            return
        }
        try {
            val list = ArrayList<InputDevice>()
            for (id in InputDevice.getDeviceIds()) {
                val d = InputDevice.getDevice(id)
                if (d != null && isGamepad(d)) list.add(d)
            }
            gamepads = list
            NativeInput.setControllers(gamepads.map {
                NativeInput.ControllerInfo(it.id, it.descriptor, it.name, hasRumble = hasVibrator(it), hasMotion = false)
            }.toTypedArray())
            gamepads.forEach { mapGamepad(it) }
        } catch (t: Throwable) { android.util.Log.e("RAKI", "Gamepad setup failed", t) }
    }

    private fun hasVibrator(d: InputDevice): Boolean = try {
        if (Build.VERSION.SDK_INT >= 31) d.vibratorManager.vibratorIds.isNotEmpty() else false
    } catch (t: Throwable) { false }

    private fun vibratorOf(d: InputDevice): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) d.vibratorManager.defaultVibrator else @Suppress("DEPRECATION") d.vibrator
    } catch (t: Throwable) { null }

    private fun mapGamepad(d: InputDevice) {
        val desc = d.descriptor; val name = d.name
        fun btn(mapping: Int, key: Int) = NativeInput.setControllerMapping(desc, name, 0, mapping, key)
        btn(NativeInput.VPADButton.A, KeyEvent.KEYCODE_BUTTON_A)
        btn(NativeInput.VPADButton.B, KeyEvent.KEYCODE_BUTTON_B)
        btn(NativeInput.VPADButton.X, KeyEvent.KEYCODE_BUTTON_X)
        btn(NativeInput.VPADButton.Y, KeyEvent.KEYCODE_BUTTON_Y)
        btn(NativeInput.VPADButton.L, KeyEvent.KEYCODE_BUTTON_L1)
        btn(NativeInput.VPADButton.R, KeyEvent.KEYCODE_BUTTON_R1)
        btn(NativeInput.VPADButton.ZL, KeyEvent.KEYCODE_BUTTON_L2)
        btn(NativeInput.VPADButton.ZR, KeyEvent.KEYCODE_BUTTON_R2)
        btn(NativeInput.VPADButton.PLUS, KeyEvent.KEYCODE_BUTTON_START)
        btn(NativeInput.VPADButton.MINUS, KeyEvent.KEYCODE_BUTTON_SELECT)
        btn(NativeInput.VPADButton.STICKL, KeyEvent.KEYCODE_BUTTON_THUMBL)
        btn(NativeInput.VPADButton.STICKR, KeyEvent.KEYCODE_BUTTON_THUMBR)
        btn(NativeInput.VPADButton.UP, KeyEvent.KEYCODE_DPAD_UP)
        btn(NativeInput.VPADButton.DOWN, KeyEvent.KEYCODE_DPAD_DOWN)
        btn(NativeInput.VPADButton.LEFT, KeyEvent.KEYCODE_DPAD_LEFT)
        btn(NativeInput.VPADButton.RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT)
        // D-pads that only send a hat axis (common on Bluetooth pads)
        btn(NativeInput.VPADButton.UP, NativeInput.Axis.DPAD_UP)
        btn(NativeInput.VPADButton.DOWN, NativeInput.Axis.DPAD_DOWN)
        btn(NativeInput.VPADButton.LEFT, NativeInput.Axis.DPAD_LEFT)
        btn(NativeInput.VPADButton.RIGHT, NativeInput.Axis.DPAD_RIGHT)
        btn(NativeInput.VPADButton.STICKL_UP, NativeInput.Axis.Y_NEG)
        btn(NativeInput.VPADButton.STICKL_DOWN, NativeInput.Axis.Y_POS)
        btn(NativeInput.VPADButton.STICKL_LEFT, NativeInput.Axis.X_NEG)
        btn(NativeInput.VPADButton.STICKL_RIGHT, NativeInput.Axis.X_POS)
        btn(NativeInput.VPADButton.STICKR_UP, NativeInput.Axis.ROTATION_Y_NEG)
        btn(NativeInput.VPADButton.STICKR_DOWN, NativeInput.Axis.ROTATION_Y_POS)
        btn(NativeInput.VPADButton.STICKR_LEFT, NativeInput.Axis.ROTATION_X_NEG)
        btn(NativeInput.VPADButton.STICKR_RIGHT, NativeInput.Axis.ROTATION_X_POS)
    }

    private val deviceCallbacks = object : NativeInput.DeviceCallbacks {
        override fun vibrate(milliseconds: Long, amplitude: Int) {
            try {
                val v = if (Build.VERSION.SDK_INT >= 31) (getSystemService(VibratorManager::class.java)).defaultVibrator
                else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
                v?.vibrate(VibrationEffect.createOneShot(milliseconds.coerceAtLeast(1), amplitude.coerceIn(1, 255)))
            } catch (t: Throwable) { }
        }
        override fun cancelVibration() {
            try {
                val v = if (Build.VERSION.SDK_INT >= 31) (getSystemService(VibratorManager::class.java)).defaultVibrator
                else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
                v?.cancel()
            } catch (t: Throwable) { }
        }
    }

    private val controllerCallbacks = object : NativeInput.ControllerCallbacks {
        override fun vibrateController(descriptor: String, milliseconds: Long, amplitude: Int) {
            val d = gamepads.firstOrNull { it.descriptor == descriptor } ?: return
            try { vibratorOf(d)?.vibrate(VibrationEffect.createOneShot(milliseconds.coerceAtLeast(1), amplitude.coerceIn(1, 255))) } catch (t: Throwable) { }
        }
        override fun cancelControllerVibration(descriptor: String) {
            val d = gamepads.firstOrNull { it.descriptor == descriptor } ?: return
            try { vibratorOf(d)?.cancel() } catch (t: Throwable) { }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val d = e.device
        val physical = e.deviceId >= 0 && d != null && isGamepad(d)
        if (physical) {
            if (!inputEnabled || !gamepadEnabled(this)) return true
            if (e.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {   // PS button -> RAKI game menu
                if (e.action == KeyEvent.ACTION_UP) { releaseTouch(); openMenu() }
                return true
            }
            if (ready) try { NativeInput.onControllerKey(d!!.descriptor, e.keyCode, e.action == KeyEvent.ACTION_DOWN) } catch (t: Throwable) { }
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) openMenu()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        val d = e.device
        if (e.deviceId >= 0 && d != null && isGamepad(d) && (e.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            if (ready && inputEnabled && gamepadEnabled(this)) {
                val idx = e.actionIndex
                for (range in d.motionRanges) {
                    try { NativeInput.onControllerAxis(d.descriptor, range.axis, e.getAxisValue(range.axis, idx)) } catch (t: Throwable) { }
                }
            }
            return true
        }
        return super.dispatchGenericMotionEvent(e)
    }

    override fun onResume() {
        super.onResume()
        try {
            inputManager().registerInputDeviceListener(deviceListener, null)
            if (ready) {
                NativeInput.setDeviceCallbacks(deviceCallbacks)
                NativeInput.setControllerCallbacks(controllerCallbacks)
                refreshGamepads()
            }
        } catch (t: Throwable) { }
    }

    override fun onPause() {
        try {
            inputManager().unregisterInputDeviceListener(deviceListener)
            NativeInput.setDeviceCallbacks(null)
            NativeInput.setControllerCallbacks(null)
        } catch (t: Throwable) { }
        super.onPause()
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        @Suppress("DEPRECATION")
        if (focus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    @Deprecated("handled in dispatchKeyEvent")
    override fun onBackPressed() { openMenu() }

    // ---- In-game menu (opened from the ⌂ button of the touch pad, PS/Mode of a gamepad, or Back) ----

    private fun gameName() = File(path).nameWithoutExtension.replace('_', ' ')

    private data class Item(val label: String, val run: () -> Unit)

    private fun itemsDialog(title: String, items: List<Item>) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setItems(items.map { it.label }.toTypedArray()) { _, i -> items[i].run() }
            .setNegativeButton("Close") { _, _ -> }
            .show()
    }

    private fun choiceDialog(title: String, options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
        val values = options.map { it.second }
        val labels = options.map { it.first }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setSingleChoiceItems(labels, values.indexOf(current)) { d, i ->
                d.dismiss()
                onPick(values[i])
            }
            .setNegativeButton("Cancel") { _, _ -> }
            .show()
    }

    private fun openMenu() {
        if (menuOpen || !ready || isFinishing) return
        menuOpen = true
        inputEnabled = false
        pad.visibility = View.GONE
        releaseTouch()
        val items = arrayListOf(
            Item("Continue") { },
            if (padView.visibility == View.VISIBLE) Item("Hide GamePad screen") { setPadScreen(false) }
            else Item("Show GamePad screen") { setPadScreen(true) },
            if (tvReplaced) Item("Main screen: TV") { setTvReplaced(false) } else Item("Main screen: GamePad") { setTvReplaced(true) },
            Item("Graphics & performance") { graphicsMenu() },
            Item("Graphic packs") { graphicPacksMenu() },
            Item("Options for this game") { perGameMenu() },
            Item("Restart game") { restart() },
            Item("Exit game") { confirmExit() },
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(gameName())
            .setItems(items.map { it.label }.toTypedArray()) { _, i -> items[i].run() }
            .setOnDismissListener {
                menuOpen = false
                inputEnabled = true
                pad.visibility = if (padShown()) View.VISIBLE else View.GONE
            }
            .show()
    }

    private fun confirmExit() {
        if (isFinishing) return
        releaseTouch()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Exit game?")
            .setMessage("Are you sure you want to exit? Unsaved progress will be lost.")
            .setPositiveButton("Yes") { _, _ -> quit() }
            .setNegativeButton("No") { _, _ -> }
            .show()
    }

    private fun setPadScreen(show: Boolean) {
        if (show) {
            padView.visibility = View.VISIBLE
            Toast.makeText(this, "GamePad screen shown. Tap it for GamePad touch.", Toast.LENGTH_SHORT).show()
        } else {
            padView.visibility = View.GONE
        }
    }

    private fun setTvReplaced(on: Boolean) {
        tvReplaced = on
        try { NativeEmulation.setReplaceTVWithPadView(on) } catch (t: Throwable) { }
        Toast.makeText(this, if (on) "The GamePad screen is now the main screen" else "The TV screen is the main screen", Toast.LENGTH_SHORT).show()
    }

    private fun saveOpt(key: String, value: String) {
        wiiuPrefs(this).edit().putString(key, value).apply()
    }

    // Per-game options use the same keys as the launcher's Wii U settings page (applyPerGamePrefs).
    private fun saveGameOpt(key: String, value: String?) {
        val e = wiiuPrefs(this).edit()
        if (value == null) e.remove("pg:$path:$key") else e.putString("pg:$path:$key", value)
        e.apply()
    }

    // ---- Graphics & performance (these settings are read by Cemu when the game starts) ----

    private fun graphicsMenu() {
        val p = wiiuPrefs(this)
        val preset = p.getString("gfx", null)
        val pv = WIIU_PRESETS[preset]
        fun cur(key: String, def: String) = p.getString(key, null) ?: pv?.get(key) ?: def
        val items = listOf(
            Item("Mode: " + when (preset) { "speed" -> "Performance"; "quality" -> "Quality"; "balanced" -> "Balanced"; else -> "Custom" }) {
                choiceDialog("Graphics mode", listOf("Performance" to "speed", "Balanced" to "balanced", "Quality" to "quality"), preset ?: "balanced") { v ->
                    WIIU_PRESETS[v]?.forEach { (k, x) -> saveOpt(k, x) }
                    saveOpt("gfx", v)
                    Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show()
                    graphicsMenu()
                }
            },
            Item("Async shader compile: " + if (cur("async", "true") == "true") "On" else "Off") {
                choiceDialog("Async shader compile", listOf("On (less stutter)" to "true", "Off" to "false"), cur("async", "true")) { v ->
                    saveOpt("async", v); saveOpt("gfx", "custom"); Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show(); graphicsMenu()
                }
            },
            Item("VSync: " + when (cur("vsync", "1")) { "0" -> "Off (faster)"; "2" -> "Triple buffering"; else -> "Double buffering" }) {
                choiceDialog("VSync", listOf("Off (faster)" to "0", "Double buffering" to "1", "Triple buffering" to "2"), cur("vsync", "1")) { v ->
                    saveOpt("vsync", v); saveOpt("gfx", "custom"); Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show(); graphicsMenu()
                }
            },
            Item("Upscale filter: " + listOf("Bilinear", "Bicubic", "Hermite", "Nearest").getOrElse(cur("filter", "0").toIntOrNull() ?: 0) { "Bilinear" }) {
                choiceDialog("Upscale filter", listOf("Bilinear (fast)" to "0", "Bicubic" to "1", "Hermite" to "2", "Nearest" to "3"), cur("filter", "0")) { v ->
                    saveOpt("filter", v); saveOpt("gfx", "custom"); Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show(); graphicsMenu()
                }
            },
            Item("Downscale filter: " + listOf("Bilinear", "Bicubic", "Hermite", "Nearest").getOrElse(cur("down", "0").toIntOrNull() ?: 0) { "Bilinear" }) {
                choiceDialog("Downscale filter", listOf("Bilinear (fast)" to "0", "Bicubic" to "1", "Hermite" to "2", "Nearest" to "3"), cur("down", "0")) { v ->
                    saveOpt("down", v); saveOpt("gfx", "custom"); Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show(); graphicsMenu()
                }
            },
            Item("Screen: " + if (cur("scale", "0") == "1") "Stretch" else "Keep aspect ratio") {
                choiceDialog("Fullscreen scaling", listOf("Keep aspect ratio" to "0", "Stretch" to "1"), cur("scale", "0")) { v ->
                    saveOpt("scale", v); saveOpt("gfx", "custom"); Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show(); graphicsMenu()
                }
            },
            Item("Accurate barriers: " + if (cur("barriers", "true") == "true") "On (safe)" else "Off (faster, may flicker)") {
                choiceDialog("Accurate barriers", listOf("On (safe)" to "true", "Off (faster, may flicker)" to "false"), cur("barriers", "true")) { v ->
                    saveOpt("barriers", v); saveOpt("gfx", "custom"); Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show(); graphicsMenu()
                }
            },
            Item("Performance overlay: " + when (cur("hud", "0")) { "1" -> "FPS"; "2" -> "Full"; else -> "Off" }) {
                choiceDialog("Performance overlay", listOf("Off" to "0", "FPS" to "1", "Full (FPS, CPU, RAM, draw calls)" to "2"), cur("hud", "0")) { v ->
                    saveOpt("hud", v); saveOpt("gfx", "custom"); Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show(); graphicsMenu()
                }
            },
            Item("Touch controller: " + if (padShown()) "On" else "Off") {
                choiceDialog("Touch controller", listOf("On" to "true", "Off" to "false"), padShown().toString()) { v ->
                    saveOpt("touch", v); pad.visibility = if (v == "true") View.VISIBLE else View.GONE; graphicsMenu()
                }
            },
        )
        itemsDialog("Graphics & performance", items)
    }

    // ---- Graphic packs for this game ----

    private fun graphicPacksMenu() {
        val all: Array<NativeGraphicPacks.GraphicPackBasicInfo> = try { NativeGraphicPacks.getGraphicPackBasicInfos() } catch (t: Throwable) { emptyArray<NativeGraphicPacks.GraphicPackBasicInfo>() }
        val items = arrayListOf<Item>()
        if (all.isEmpty()) {
            items.add(Item("Download graphic packs (about 3 MB)") { downloadPacksThenMenu() })
        } else {
            val mine: List<NativeGraphicPacks.GraphicPackBasicInfo> = if (titleId != 0L) all.filter { it.titleIds.contains(titleId) } else all.toList()
            if (mine.isEmpty()) items.add(Item("No graphic packs for this game") { graphicPacksMenu() })
            mine.forEach { info ->
                val gp = try { NativeGraphicPacks.getGraphicPack(info.id) } catch (t: Throwable) { null } ?: return@forEach
                val preset = gp.presets.firstOrNull()?.activePreset
                items.add(Item((if (gp.isActive()) "[x] " else "[ ] ") + gp.name + if (preset != null) "  ($preset)" else "") {
                    packDialog(gp)
                })
            }
            items.add(Item("Download / update graphic packs") { downloadPacksThenMenu() })
        }
        itemsDialog("Graphic packs (restart to apply)", items)
    }

    private fun packDialog(gp: NativeGraphicPacks.GraphicPack) {
        val choices = arrayListOf<Item>()
        if (gp.isActive()) choices.add(Item("Turn off") { gp.setActive(false); saveAndContinue() })
        gp.presets.forEach { preset ->
            preset.presets.forEach { value ->
                val mark = if (gp.isActive() && preset.activePreset == value) "[x] " else "[ ] "
                choices.add(Item(mark + (preset.category ?: "Preset") + ": " + value) {
                    preset.activePreset = value
                    gp.setActive(true)
                    saveAndContinue()
                })
            }
        }
        if (choices.isEmpty()) {
            gp.setActive(!gp.isActive())
            saveAndContinue()
        } else {
            itemsDialog(gp.name + "\n" + gp.description, choices)
        }
    }

    private fun saveAndContinue() {
        try { NativeSettings.saveSettings() } catch (t: Throwable) { }
        Toast.makeText(this, "Restart the game to apply", Toast.LENGTH_LONG).show()
    }

    private fun downloadPacksThenMenu() {
        Toast.makeText(this, "Downloading graphic packs…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = downloadGraphicPacks(applicationContext)
            runOnUiThread {
                Toast.makeText(this, result, Toast.LENGTH_LONG).show()
                if (!isFinishing) graphicPacksMenu()
            }
        }.start()
    }

    // ---- Per-game options (Cemu game profile; read when the game starts) ----

    private fun perGameMenu() {
        val id = titleId
        if (id == 0L) {
            Toast.makeText(this, "The title id of this file is not known yet", Toast.LENGTH_LONG).show()
            return
        }
        val cpu = try { NativeGameTitles.getCpuModeForTitle(id) } catch (t: Throwable) { NativeGameTitles.CPUMode.AUTO }
        val tq = try { NativeGameTitles.getThreadQuantumForTitle(id) } catch (t: Throwable) { 45000 }
        val acc = try { NativeGameTitles.isShaderMultiplicationAccuracyForTitleEnabled(id) } catch (t: Throwable) { false }
        val libs = try { NativeGameTitles.isLoadingSharedLibrariesForTitleEnabled(id) } catch (t: Throwable) { false }
        val items = listOf(
            Item("CPU mode: " + cpuLabel(cpu)) {
                choiceDialog("CPU mode", listOf(
                    "Auto" to NativeGameTitles.CPUMode.AUTO.toString(),
                    "Multicore recompiler (fastest)" to NativeGameTitles.CPUMode.MULTICORERECOMPILER.toString(),
                    "Singlecore recompiler" to NativeGameTitles.CPUMode.SINGLECORERECOMPILER.toString(),
                    "Interpreter (slow)" to NativeGameTitles.CPUMode.SINGLECOREINTERPRETER.toString(),
                ), cpu.toString()) { v ->
                    try { NativeGameTitles.setCpuModeForTitle(id, v.toInt()) } catch (t: Throwable) { }
                    saveGameOpt("cpu", v)
                    Toast.makeText(this, "Applies next launch", Toast.LENGTH_SHORT).show(); perGameMenu()
                }
            },
            Item("Thread quantum: $tq") {
                choiceDialog("Thread quantum", NativeGameTitles.THREAD_QUANTUM_VALUES.map {
                    (if (it == 45000) "$it (default)" else "$it") to it.toString()
                }, tq.toString()) { v ->
                    try { NativeGameTitles.setThreadQuantumForTitle(id, v.toInt()) } catch (t: Throwable) { }
                    saveGameOpt("quantum", v)
                    Toast.makeText(this, "Applies next launch", Toast.LENGTH_SHORT).show(); perGameMenu()
                }
            },
            Item("Accurate shader math: " + if (acc) "On (slower)" else "Off") {
                choiceDialog("Accurate shader math", listOf("Off (faster)" to "false", "On (slower)" to "true"), acc.toString()) { v ->
                    try { NativeGameTitles.setShaderMultiplicationAccuracyForTitleEnabled(id, v == "true") } catch (t: Throwable) { }
                    saveGameOpt("smath", v)
                    Toast.makeText(this, "Applies next launch", Toast.LENGTH_SHORT).show(); perGameMenu()
                }
            },
            Item("Load shared libraries: " + if (libs) "On" else "Off (faster)") {
                choiceDialog("Load shared libraries", listOf("Off (faster)" to "false", "On (fixes some games)" to "true"), libs.toString()) { v ->
                    try { NativeGameTitles.setLoadingSharedLibrariesForTitleEnabled(id, v == "true") } catch (t: Throwable) { }
                    saveGameOpt("libs", v)
                    Toast.makeText(this, "Applies next launch", Toast.LENGTH_SHORT).show(); perGameMenu()
                }
            },
            Item("Clear shader cache for this game") {
                try { NativeGameTitles.removeShaderCacheFilesForTitle(id); saveGameOpt("clear", null); Toast.makeText(this, "Shader cache cleared", Toast.LENGTH_SHORT).show() }
                catch (t: Throwable) { Toast.makeText(this, "Could not clear the cache", Toast.LENGTH_SHORT).show() }
            },
        )
        itemsDialog("Options for this game (next launch)", items)
    }

    private fun cpuLabel(cpu: Int) = when (cpu) {
        NativeGameTitles.CPUMode.MULTICORERECOMPILER -> "Multicore recompiler"
        NativeGameTitles.CPUMode.SINGLECORERECOMPILER -> "Singlecore recompiler"
        NativeGameTitles.CPUMode.SINGLECOREINTERPRETER -> "Interpreter"
        else -> "Auto"
    }

    // ---- GamePad software keyboard (in-game text input) ----

    private fun showKeyboard(state: NativeSwkbd.SwkbdState.State) {
        if (kbDialog?.isShowing == true) return
        val edit = EditText(this).apply {
            setText(state.text); setSelection(text.length); isSingleLine = true
            setHint("Input text")
        }
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("GamePad keyboard")
            .setView(edit)
            .setPositiveButton("Done", null)
            .setNegativeButton("Cancel", null)
            .setCancelable(false)
            .create()
        dlg.setOnShowListener {
            val ok = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            ok.isEnabled = edit.text.isNotEmpty()
            ok.setOnClickListener {
                val text = edit.text.toString()
                if (text.isNotEmpty()) {
                    try { NativeSwkbd.SwkbdState.updateText(text); NativeSwkbd.onFinishedInputEdit() } catch (t: Throwable) { }
                    dlg.dismiss()
                }
            }
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { dlg.dismiss() }
            edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val text = s?.toString() ?: ""
                    ok.isEnabled = text.isNotEmpty()
                    if (text.length <= (if (state.maxLength > 0) state.maxLength else 200)) {
                        try { NativeSwkbd.SwkbdState.updateText(text) } catch (t: Throwable) { }
                    }
                }
            })
        }
        dlg.setOnDismissListener { kbDialog = null }
        kbDialog = dlg
        dlg.show()
    }

    private fun dismissKeyboard() {
        try { kbDialog?.dismiss() } catch (t: Throwable) { }
        kbDialog = null
    }

    override fun onDestroy() {
        try { NativeSwkbd.SwkbdState.listener = null } catch (t: Throwable) { }
        super.onDestroy()
        if (isFinishing) android.os.Process.killProcess(android.os.Process.myPid())
    }
}
