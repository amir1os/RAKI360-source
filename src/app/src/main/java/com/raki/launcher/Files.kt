package com.raki.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

// in-app file manager: nothing is copied or moved, a game is remembered by its path
// Supported game file extensions per console.
// Wii: .iso and .rvz (Dolphin libretro core).
// PSP: .iso only (PPSSPP libretro core).
// PS Vita: .psv and .vpk (Vita3K core).
val GAME_EXT = listOf("iso")
val WII_EXT = listOf("iso", "rvz")
val VITA_EXT = listOf("psv", "vpk")
val WIIU_EXT = listOf("wud", "wux", "wua", "rpx")
private val IMAGE_EXT = listOf("png", "jpg", "jpeg", "webp")

// Validates a game file's extension for a given console.
// Returns null if valid, or an error message if invalid.
fun validateGameFile(path: String, console: String): String? {
    val ext = path.substringAfterLast('.').lowercase()
    val allowed = when (console.lowercase()) {
        "wii" -> WII_EXT
        "psp" -> GAME_EXT // .iso only
        "vita" -> VITA_EXT
        "wiiu" -> WIIU_EXT
        else -> return "Unknown console: $console"
    }
    if (ext !in allowed) {
        return "Unsupported file format '.$ext' for ${console.uppercase()}. Supported: ${allowed.joinToString(", ") { ".$it" }}"
    }
    val f = java.io.File(path)
    if (!f.exists()) return "File not found: $path"
    if (!f.canRead()) return "File not readable: $path"
    if (f.length() == 0L) return "File is empty: $path"
    return null
}

// Validates and returns a list of valid files for a given console.
fun filterValidFiles(paths: List<String>, console: String): Pair<List<String>, List<String>> {
    val valid = mutableListOf<String>()
    val errors = mutableListOf<String>()
    paths.forEach { p ->
        val err = validateGameFile(p, console)
        if (err == null) valid.add(p)
        else errors.add(err)
    }
    return valid to errors
}

fun canReadFiles(c: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

private fun roots(c: Context): List<Pair<String, File>> {
    val out = mutableListOf("Internal storage" to Environment.getExternalStorageDirectory())
    c.getExternalFilesDirs(null).drop(1).filterNotNull().forEach {
        val root = File(it.absolutePath.substringBefore("/Android/"))
        out.add("SD / USB (${root.name})" to root)
    }
    return out
}

fun listDir(c: Context, path: String, mode: String): String {
    val items = JSONArray()
    fun item(name: String, f: File) = items.put(JSONObject().put("name", name).put("path", f.absolutePath)
        .put("dir", f.isDirectory).put("size", if (f.isFile) f.length() else 0L))
    val result = JSONObject().put("path", path).put("items", items)
    if (path.isEmpty()) roots(c).forEach { item(it.first, it.second) }
    else {
        val dir = File(path)
        val wanted = when (mode) { "image" -> IMAGE_EXT; "wii" -> WII_EXT; "wiiu" -> WIIU_EXT; "vita" -> VITA_EXT; else -> GAME_EXT }
        dir.listFiles()?.filter { !it.name.startsWith(".") && (it.isDirectory || it.extension.lowercase() in wanted) }
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            ?.forEach { item(it.name, it) }
        result.put("parent", if (roots(c).any { it.second.absolutePath == path }) "" else dir.parent ?: "")
    }
    return result.toString()
}

private fun set(c: Context, key: String) = HashSet(pspPrefs(c).getStringSet(key, emptySet())!!)

// a file, or every game in a folder (two levels deep); returns how many were added
fun importPath(c: Context, path: String): Int {
    val found = File(path).walkTopDown().maxDepth(3).filter { it.isFile && it.extension.lowercase() in GAME_EXT }.toList()
    // Validate each file: reject unsupported extensions and empty files.
    val validated = found.filter { f ->
        val err = validateGameFile(f.absolutePath, "psp")
        if (err != null) {
            android.util.Log.w("RAKI", "Rejected file: $err")
            false
        } else true
    }
    val imports = set(c, "imports")
    val hidden = set(c, "hidden")
    var added = 0
    validated.forEach {
        val back = hidden.remove(android.net.Uri.fromFile(it).toString().let { u -> "psp:$u" })
        if (imports.add(it.absolutePath) || back) added++
    }
    pspPrefs(c).edit().putStringSet("imports", imports).putStringSet("hidden", hidden).apply()
    return added
}

// removes a game from the list only; the file itself stays
fun removeGame(c: Context, key: String) {
    val imports = set(c, "imports")
    val uri = android.net.Uri.parse(key.removePrefix("psp:"))
    if (uri.scheme == "file") imports.remove(uri.path)
    val e = pspPrefs(c).edit().putStringSet("imports", imports)
    if (uri.scheme != "file") e.putStringSet("hidden", set(c, "hidden").apply { add(key) })
    e.apply()
}

fun readImage(path: String, max: Int): String {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > max * 2) sample *= 2
    var b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return ""
    val s = minOf(1f, max.toFloat() / maxOf(b.width, b.height))
    if (s < 1f) b = Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
    val png = max <= 320
    val o = ByteArrayOutputStream()
    b.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, o)
    return "data:image/" + (if (png) "png" else "jpeg") + ";base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
}

// graphics options are kept in files because the game runs in its own process
fun userOptions(c: Context): JSONObject {
    val f = File(c.filesDir, "user_options.json")
    if (f.exists()) try { return JSONObject(f.readText()) } catch (e: Exception) { }
    val old = JSONObject()
    c.getSharedPreferences("pspopt", Context.MODE_PRIVATE).all.forEach { (k, v) -> old.put(k, v.toString()) }
    return old
}

fun saveUserOptions(c: Context, o: JSONObject) = File(c.filesDir, "user_options.json").writeText(o.toString())

fun coreOptions(c: Context): String {
    val f = File(c.filesDir, "core_options.json")
    return if (f.exists()) f.readText() else "[]"
}
