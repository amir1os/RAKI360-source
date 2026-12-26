package com.raki.launcher

import android.content.Context
import android.content.Intent
import android.widget.Toast
import org.json.JSONObject
import java.io.File

// ---- Nintendo Wii games ----
// Wii games run inside RAKI 360 with the Dolphin libretro core (libdolphin.so), the same way
// PSP games run with the PPSSPP core. The game is drawn in RAKI's own fullscreen activity, so the
// RAKI touch controller and a physical controller (PS4 and others) work inside the game.

fun wiiPrefs(c: Context) = c.getSharedPreferences("wii", Context.MODE_PRIVATE)

fun wiiGet(c: Context, key: String, def: String): String =
    wiiPrefs(c).all[key]?.toString()?.takeIf { it.isNotEmpty() } ?: def

// The player's own core choices (in-game menu) are kept in a file, because the game runs in its own process.
// The Dolphin core option names are the keys.
fun wiiUserOptions(c: Context): JSONObject {
    val f = File(c.filesDir, "wii_user_options.json")
    if (f.exists()) try { return JSONObject(f.readText()) } catch (e: Exception) { }
    return JSONObject()
}

fun saveWiiUserOptions(c: Context, o: JSONObject) =
    File(c.filesDir, "wii_user_options.json").writeText(o.toString())

// Core options that keep the Dolphin core stable on Android phones.
// Fastmem and async shaders are the two known causes of a crash on Adreno GLES, so they stay off
// unless the player turns them on in the settings page.
fun wiiOptions(c: Context): Map<String, String> {
    val res = wiiGet(c, "res", "1")
    val v = mutableMapOf(
        "dolphin_renderer" to if (wiiGet(c, "renderer", "hardware") == "software") "Software" else "Hardware",
        "dolphin_efb_scale" to res,
        "dolphin_widescreen" to if (wiiGet(c, "wide", "true") == "true") "ON" else "OFF",
        "dolphin_progressive_scan" to "ON",
        "dolphin_pal60" to "ON",
        "dolphin_efb_to_texture" to "ON",
        "dolphin_efb_scaled_copy" to "ON",
        "dolphin_skip_dupe_frames" to "OFF",
        "dolphin_texture_cache_accuracy" to wiiGet(c, "accuracy", "Fast"),
        "dolphin_shader_compilation_mode" to if (wiiGet(c, "shadermode", "sync") == "async") "a-sync Skip Rendering" else "sync",
        "dolphin_fastmem" to if (wiiGet(c, "fastmem", "false") == "true") "ON" else "OFF",
        "dolphin_cpu_core" to wiiGet(c, "cpu", "JITARM64"),
        "dolphin_mixer_rate" to wiiGet(c, "rate", "48000"),
        "dolphin_dsp_hle" to "ON",
        "dolphin_dsp_jit" to "ON",
        "dolphin_ir_mode" to when (wiiGet(c, "ir", "relative")) {
            "absolute" -> "Right Stick controls pointer (absolute)"
            "mouse" -> "Mouse controls pointer"
            else -> "Right Stick controls pointer (relative)"
        },
        "dolphin_sensor_bar_position" to "Bottom",
        "dolphin_osd_enabled" to "OFF",
        "dolphin_cheats_enabled" to "OFF",
        "dolphin_log_level" to "Info"
    )
    val own = wiiUserOptions(c)   // the player's own choices win
    own.keys().asSequence().forEach { k: String -> v[k] = own.getString(k) }
    return v
}

fun openWii(c: Context, path: String) {
    // Support Storage Access Framework content URIs: take persistable permission and copy to cache.
    val resolvedPath: String = if (path.startsWith("content://")) {
        try { c.contentResolver.takePersistableUriPermission(android.net.Uri.parse(path), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
        val uri = android.net.Uri.parse(path)
        val name = (uri.lastPathSegment ?: "game").substringAfterLast('/').ifBlank { "game.iso" }
        val dst = java.io.File(c.cacheDir, name)
        if (!dst.exists() || dst.length() == 0L) {
            try { c.contentResolver.openInputStream(uri)?.use { i -> dst.outputStream().use { i.copyTo(it) } } }
            catch (e: Exception) {
                android.util.Log.e("RAKI", "Wii copy failed", e)
                Toast.makeText(c, "Could not read the game file: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                return
            }
        }
        dst.absolutePath
    } else path
    val err = validateGameFile(resolvedPath, "wii")
    if (err != null) {
        Toast.makeText(c, err, Toast.LENGTH_LONG).show()
        return
    }
    val file = java.io.File(resolvedPath)
    try {
        c.startActivity(Intent(c, WiiGameActivity::class.java).putExtra("path", file.absolutePath)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Throwable) {
        android.util.Log.e("RAKI", "Wii launch failed", e)
        Toast.makeText(c, "Could not start the Wii game: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
    }
}