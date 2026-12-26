package com.raki.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.vita3k.emulator.NativeLib
import org.vita3k.emulator.data.EmulatorConfig
import org.vita3k.emulator.data.InstallCallback
import org.vita3k.emulator.overlay.InputOverlay
import org.vita3k.emulator.overlay.OverlayConfig
import org.vita3k.emulator.overlay.OverlayState
import org.vita3k.emulator.overlay.OverlayStore
import java.io.File

// ---- PS Vita games, played by the Vita3K core inside RAKI 360 (no separate app) ----
// The native library (libVita3K.so) and its built-in shaders come unmodified from the official
// Vita3K Android release (Vita3K/Vita3K, GPL-2.0) and are added by the Gradle task fetchVita.

fun vitaPrefs(c: Context) = c.getSharedPreferences("vita", Context.MODE_PRIVATE)
fun vitaOpt(c: Context, key: String, def: String): String = vitaPrefs(c).getString(key, def) ?: def
fun vitaShowTouch(c: Context): Boolean = vitaOpt(c, "touch", "true") == "true"
fun vitaHidePadWithController(c: Context): Boolean = vitaOpt(c, "hidepad", "true") == "true"

// Every Vita3K file lives in the app's external files folder, so uninstalling RAKI removes it cleanly.
fun vitaStorage(c: Context): File = File(c.getExternalFilesDir(null) ?: c.filesDir, "vita3k")

private var vitaLoaded = false
private var vitaReady = false

// Loads the Vita3K core and prepares its folders. Runs once per process.
@Synchronized
fun initVita(c: Context): Boolean {
    if (vitaReady) return true
    try {
        if (!vitaLoaded) {
            try {
                System.loadLibrary("Vita3K")
                vitaLoaded = true
            } catch (e: Throwable) {
                android.util.Log.e("RAKI", "Vita3K native library load failed", e)
                return false
            }
        }
        try { NativeLib.prepareFrontend() } catch (t: Throwable) { }
        val dir = vitaStorage(c).apply { mkdirs() }
        if (!NativeLib.init(dir.absolutePath)) return false
        vitaReady = true
        return true
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "Vita init failed", t)
        return false
    }
}

// Pushes the launcher's PS Vita settings into the Vita3K config file. Runs after initVita.
// Covers the whole graphics, audio and controller option set of EmulatorConfig.
fun applyVitaSettings(c: Context) {
    val p = vitaPrefs(c)
    try {
        val cfg: EmulatorConfig = NativeLib.getGlobalConfig()
        fun s(key: String): String? = p.getString(key, null)

        // Graphics
        s("renderer")?.let { if (it == "OpenGL" || it == "Vulkan") cfg.backendRenderer = it }
        s("res")?.toFloatOrNull()?.let { cfg.resolutionMultiplier = it.coerceIn(0.5f, 8f) }
        s("filter")?.let { if (it in listOf("Nearest", "Bilinear", "Bicubic", "FXAA", "SMAA", "FSR")) cfg.screenFilter = it }
        s("accuracy")?.let { cfg.highAccuracy = it == "true" }
        s("vsync")?.let { cfg.vSync = it == "true" }
        s("ssync")?.let { cfg.disableSurfaceSync = it == "true" }
        s("async")?.let { cfg.asyncPipelineCompilation = it == "true" }
        s("memmap")?.let {
            if (it in listOf("disabled", "double-buffer", "external-host", "page-table", "native-buffer")) cfg.memoryMapping = it
        }
        s("driver")?.let { cfg.customDriverName = it }
        s("aniso")?.toIntOrNull()?.let { cfg.anisotropicFiltering = it.coerceIn(1, 16) }
        s("exporttex")?.let { cfg.exportTextures = it == "true" }
        s("exportpng")?.let { cfg.exportAsPng = it == "true" }
        s("importtex")?.let { cfg.importTextures = it == "true" }
        s("shadercache")?.let { cfg.shaderCache = it == "true" }
        s("spirv")?.let { cfg.spirvShader = it == "true" }
        s("turbo")?.let { cfg.turboMode = it == "true" }
        s("stretch")?.let { cfg.stretchDisplayArea = it == "true" }
        s("pixelperfect")?.let { cfg.fullscreenHdResPixelPerfect = it == "true" }
        s("perf")?.let { cfg.performanceOverlay = it != "0" && it != "false" }
        s("perfdetail")?.toIntOrNull()?.let { cfg.performanceOverlayDetail = it.coerceIn(0, 3) }
        s("perfpos")?.toIntOrNull()?.let { cfg.performanceOverlayPosition = it.coerceIn(0, 5) }

        // Audio
        s("volume")?.toIntOrNull()?.let { cfg.audioVolume = it.coerceIn(0, 100) }
        s("ngs")?.let { cfg.ngsEnable = it == "true" }

        // Controls
        s("analog")?.toFloatOrNull()?.let { cfg.controllerAnalogMultiplier = it.coerceIn(0.25f, 2f) }
        s("nomotion")?.let { cfg.disableMotion = it == "true" }

        NativeLib.saveSettings(null, cfg)
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "Vita settings apply failed", t)
    }
}

// Builds the on-screen control mask from the launcher's PS Vita "Controls" settings.
fun vitaOverlayMask(c: Context): Int {
    fun on(key: String, def: String) = vitaOpt(c, key, def) == "true"
    var mask = InputOverlay.OVERLAY_MASK_BASIC
    if (on("touchswitch", "true")) mask = mask or InputOverlay.OVERLAY_MASK_TOUCH_SCREEN_SWITCH
    if (on("touchpadr", "true")) mask = mask or InputOverlay.OVERLAY_MASK_TOUCHPAD_REAR
    if (on("touchpadf", "false")) mask = mask or InputOverlay.OVERLAY_MASK_TOUCHPAD_FRONT
    if (on("l2r2", "false")) mask = mask or InputOverlay.OVERLAY_MASK_L2R2
    if (on("l3r3", "false")) mask = mask or InputOverlay.OVERLAY_MASK_L3R3
    if (on("hidebtn", "false")) mask = mask or InputOverlay.OVERLAY_MASK_HIDE_TOGGLE
    return mask
}

// Stores the on-screen controls (buttons, touchpad pads, opacity) in the overlay settings
// that the InputOverlay reads when a game starts.
fun applyVitaOverlaySettings(c: Context) {
    try {
        val cfg = OverlayConfig(
            overlayMask = vitaOverlayMask(c),
            overlayScale = vitaOpt(c, "padscale", "100").toIntOrNull()?.coerceIn(50, 150) ?: 100,
            overlayOpacity = vitaOpt(c, "padopacity", "100").toIntOrNull()?.coerceIn(30, 100) ?: 100,
            hideOverlayWhenControllerConnected = vitaHidePadWithController(c)
        ).normalized()
        // keep the button layout the player set in the launcher's PS Vita controller editor
        val layout = OverlayStore.loadGlobalState(c).layout
        OverlayStore.saveGlobalState(c, OverlayState(config = cfg, layout = layout))
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "Vita overlay settings apply failed", t)
    }
}

// ---- PS Vita controller editor (launcher -> overlay_settings) ----
// Button positions are fractions of the screen (0..1, from the top-left corner), the same values
// the InputOverlay draws with. The button numbers are InputOverlay.ButtonType.
fun vitaPadLayout(c: Context): String {
    val o = JSONObject()
    try {
        for ((id, p) in OverlayStore.loadGlobalState(c).layout.positions) {
            o.put(id.toString(), JSONObject().put("x", p.normalizedX.toDouble()).put("y", p.normalizedY.toDouble()))
        }
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "Vita pad layout read failed", t)
    }
    return o.toString()
}

fun vitaPadMove(c: Context, id: Int, x: Float, y: Float) {
    try {
        val st = OverlayStore.loadGlobalState(c)
        OverlayStore.saveGlobalState(c, OverlayState(config = st.config, layout = st.layout.withPosition(id, x, y)))
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "Vita pad move failed", t)
    }
}

fun vitaPadDefaults(c: Context) {
    try {
        val st = OverlayStore.loadGlobalState(c)
        OverlayStore.saveGlobalState(c, OverlayState(config = st.config, layout = OverlayStore.defaultLayout(c)))
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "Vita pad reset failed", t)
    }
}

// 1 = preinstall package, 2 = main firmware, 4 = font package (bits of getFirmwareInstallStateMask)
fun vitaFirmwareMask(): Int = try { NativeLib.getFirmwareInstallStateMask() } catch (t: Throwable) { 0 }

fun vitaGamesJson(): JSONArray {
    val out = JSONArray()
    try {
        for (a in NativeLib.getAppListDetailed()) {
            val o = JSONObject().put("name", a.title.ifEmpty { a.titleId }).put("pkg", "vita:" + a.titleId)
            if (a.iconPath.isNotEmpty() && File(a.iconPath).isFile) {
                val icon = readImage(a.iconPath, 320)
                if (icon.isNotEmpty()) o.put("icon", icon)
            }
            out.put(o)
        }
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "Vita game list failed", t)
    }
    return out
}

fun openVita(c: Context, titleId: String) {
    if (titleId.isEmpty()) {
        Toast.makeText(c, "No PS Vita game selected", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        c.startActivity(Intent(c, org.vita3k.emulator.Emulator::class.java)
            .putExtra(org.vita3k.emulator.Emulator.EXTRA_TITLE_ID, titleId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Throwable) {
        android.util.Log.e("RAKI", "Vita launch failed", e)
        Toast.makeText(c, "Could not start the PS Vita game: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
    }
}

// Runs native Vita3K work (list games, install VPK/firmware/GPU driver) in the :vita process
// and writes the answer to a file the launcher reads when this activity finishes.
class VitaToolActivity : Activity() {
    private lateinit var label: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(80, 80, 80, 80)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        label = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
        }
        box.addView(label)
        setContentView(box)
        val action = intent.getStringExtra("action") ?: "list"
        val path = intent.getStringExtra("path") ?: ""
        val title = intent.getStringExtra("title") ?: ""
        label.text = when (action) {
            "install_vpk" -> "Installing $title…"
            "install_pup" -> "Installing firmware…"
            "install_driver" -> "Installing GPU driver…"
            "remove_driver" -> "Removing GPU driver…"
            else -> "Reading PS Vita games…"
        }
        Thread {
            val out = JSONObject()
            var ready = false
            try {
                ready = initVita(applicationContext)
                if (!ready) {
                    out.put("ok", false).put("msg", "PS Vita core could not start")
                } else {
                    applyVitaSettings(applicationContext)
                    when (action) {
                        "install_vpk" -> {
                            val vpkErr = validateGameFile(path, "vita")
                            if (vpkErr != null) {
                                out.put("ok", false).put("msg", vpkErr)
                            } else {
                            val cb = object : InstallCallback {
                                override fun onProgress(percent: Int, status: String) {
                                    runOnUiThread { label.text = "Installing $title… $percent%" }
                                }
                            }
                            val ok = File(path).isFile && NativeLib.installArchive(path, cb, false)
                            out.put("ok", ok).put("msg",
                                if (ok) "Installed: $title" else "Install failed. Check the file and install the PS Vita firmware first")
                            }
                        }
                        "install_pup" -> {
                            val cb = object : InstallCallback {
                                override fun onProgress(percent: Int, status: String) {
                                    runOnUiThread { label.text = "Installing firmware… $percent%" }
                                }
                            }
                            val ver = if (File(path).isFile) NativeLib.installFirmware(path, cb) else ""
                            out.put("ok", ver.isNotEmpty()).put("msg",
                                if (ver.isNotEmpty()) "Firmware installed: $ver" else "This file is not a valid PS Vita firmware (PUP)")
                            File(path).delete()
                        }
                        "install_driver" -> {
                            val name = if (File(path).isFile) NativeLib.installCustomDriver(path) else ""
                            File(path).delete()
                            out.put("ok", name.isNotEmpty()).put("msg",
                                if (name.isNotEmpty()) "GPU driver installed: $name" else "Install failed. Choose a valid GPU driver ZIP")
                        }
                        "remove_driver" -> {
                            val ok = title.isNotEmpty() && NativeLib.removeCustomDriver(title)
                            out.put("ok", ok).put("removed", title).put("msg",
                                if (ok) "GPU driver removed: $title" else "Could not remove the GPU driver")
                        }
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.e("RAKI", "Vita tool failed", t)
                try { out.put("ok", false).put("msg", "Failed: " + (t.message ?: t.javaClass.simpleName)) } catch (e: Exception) { }
            }
            try {
                if (ready) {
                    out.put("fw", vitaFirmwareMask())
                    out.put("games", vitaGamesJson())
                    try {
                        val drivers = JSONArray()
                        for (n in NativeLib.getInstalledCustomDrivers()) drivers.put(n)
                        out.put("drivers", drivers)
                    } catch (t: Throwable) { }
                }
            } catch (t: Throwable) { }
            try { File(cacheDir, "vita_result.json").writeText(out.toString()) } catch (t: Throwable) { }
            runOnUiThread {
                setResult(RESULT_OK)
                finish()
            }
        }.start()
    }
}
