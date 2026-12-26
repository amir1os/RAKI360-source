package com.raki.launcher

import android.content.*
import android.net.Uri
import android.provider.DocumentsContract as D
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

fun pspPrefs(c: Context) = c.getSharedPreferences("psp", Context.MODE_PRIVATE)

// "PS4 controller support": lets a physical controller (PS4, PS5, Xbox, Wii U Pro and so on)
// play in every system (launcher, PSP, Wii U, PS Vita). On by default.
fun gamepadEnabled(c: Context): Boolean = pspPrefs(c).getBoolean("ps4pad", true)

fun isGamepadDevice(d: android.view.InputDevice?): Boolean {
    if (d == null || d.isVirtual) return false
    val s = d.sources
    return (s and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD ||
        (s and android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK
}

fun scanPsp(c: Context): String {
    val out = JSONArray()
    val prefs = pspPrefs(c)
    val hidden = prefs.getStringSet("hidden", emptySet())!!
    val names = HashSet<String>()
    fun add(file: String, uri: Uri) {
        if ("psp:$uri" in hidden || !names.add(file.lowercase())) return
        val game = JSONObject().put("name", file.substringBeforeLast('.')).put("pkg", "psp:$uri")
        if (file.substringAfterLast('.').lowercase() == "iso") try { art(c, uri, game) } catch (e: Exception) { }
        out.put(game)
    }
    // games imported with the in-app file manager
    prefs.getStringSet("imports", emptySet())!!.sorted().map { java.io.File(it) }.filter { it.isFile }
        .forEach { add(it.name, Uri.fromFile(it)) }
    // a folder chosen in an older version keeps working
    val tree = prefs.getString("tree", null)?.let { Uri.parse(it) }
    if (tree != null) try {
        fun walk(dir: String, depth: Int) {
            val cols = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE)
            c.contentResolver.query(D.buildChildDocumentsUriUsingTree(tree, dir), cols, null, null, null)?.use {
                while (it.moveToNext()) {
                    val id = it.getString(0); val name = it.getString(1)
                    if (it.getString(2) == D.Document.MIME_TYPE_DIR) { if (depth < 2) walk(id, depth + 1) }
                    else if (name.substringAfterLast('.').lowercase() in GAME_EXT) add(name, D.buildDocumentUriUsingTree(tree, id))
                }
            }
        }
        walk(D.getTreeDocumentId(tree), 0)
    } catch (e: Exception) { }
    return out.toString()
}

// reads ICON0.PNG and PIC1.PNG from the PSP_GAME folder of an ISO image
private fun art(c: Context, uri: Uri, game: JSONObject) {
    c.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
        val ch: FileChannel = FileInputStream(fd.fileDescriptor).channel
        fun read(pos: Long, len: Int): ByteBuffer {
            val b = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
            while (b.hasRemaining() && ch.read(b, pos + b.position()) >= 0) { }
            return b
        }
        fun list(sector: Int, size: Int): Map<String, Pair<Int, Int>> {
            val b = read(sector * 2048L, size.coerceAtMost(65536))
            val found = HashMap<String, Pair<Int, Int>>()
            var p = 0
            while (p < b.capacity() - 33) {
                val len = b.get(p).toInt() and 255
                if (len == 0) { p = (p / 2048 + 1) * 2048; continue }
                val n = String(b.array(), p + 33, b.get(p + 32).toInt() and 255).substringBefore(';')
                found[n] = b.getInt(p + 2) to b.getInt(p + 10)
                p += len
            }
            return found
        }
        val pvd = read(16 * 2048L, 2048)
        val dir = list(pvd.getInt(158), pvd.getInt(166))["PSP_GAME"] ?: return
        val files = list(dir.first, dir.second)
        fun put(file: String, key: String) {
            val f = files[file] ?: return
            if (f.second in 1..1_500_000) game.put(key, "data:image/png;base64," +
                Base64.encodeToString(read(f.first * 2048L, f.second).array(), Base64.NO_WRAP))
        }
        put("ICON0.PNG", "icon")
        put("PIC1.PNG", "bg")
    }
}

// runs the game inside RAKI 360; returns false when the separate PPSSPP app should be used
private fun openInside(c: Context, uri: Uri): Boolean {
    if (!pspPrefs(c).getBoolean("inside", true) || android.os.Build.VERSION.SDK_INT < 30) return false
    val id = D.getDocumentId(uri)
    val volume = id.substringBefore(':')
    val root = if (volume == "primary") "/storage/emulated/0" else "/storage/$volume"
    if (!android.os.Environment.isExternalStorageManager()) {
        android.widget.Toast.makeText(c, "Allow file access, then press Start again", android.widget.Toast.LENGTH_LONG).show()
        c.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:" + c.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
    val path = "$root/${id.substringAfter(':')}"
    if (!java.io.File(path).canRead()) return false
    c.startActivity(Intent(c, GameActivity::class.java).putExtra("path", path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return true
}

fun openPsp(c: Context, uri: Uri) {
    // Validate file extension for PSP: .iso only.
    if (uri.scheme == "file") {
        val path = uri.path!!
        val err = validateGameFile(path, "psp")
        if (err != null) {
            android.widget.Toast.makeText(c, err, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (!java.io.File(path).canRead()) {
            android.widget.Toast.makeText(c, "File not readable: $path", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        try {
            c.startActivity(Intent(c, GameActivity::class.java).putExtra("path", path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Throwable) {
            android.util.Log.e("RAKI", "PSP launch failed", e)
            android.widget.Toast.makeText(c, "Could not start the PSP game: ${e.message ?: e.javaClass.simpleName}", android.widget.Toast.LENGTH_LONG).show()
        }
        return
    }
    if (openInside(c, uri)) return
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/octet-stream")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    intent.clipData = ClipData.newRawUri("game", uri)
    try {
        c.startActivity(intent.setClassName("org.ppsspp.ppsspp", "org.ppsspp.ppsspp.PpssppActivity"))
    } catch (e: ActivityNotFoundException) {
        c.startActivity(intent.setClassName("org.ppsspp.ppssppgold", "org.ppsspp.ppsspp.PpssppActivity"))
    }
}
