package com.raki.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// ---- Wii U games, played by the Cemu core inside RAKI 360 (no separate app) ----

fun wiiuPrefs(c: Context) = c.getSharedPreferences("wiiu", Context.MODE_PRIVATE)

// key = "wiiu:<absolute path of the game file>"
fun openWiiU(c: Context, path: String) {
    if (android.os.Build.VERSION.SDK_INT < 30) {
        Toast.makeText(c, "Wii U games need Android 11 or newer", Toast.LENGTH_LONG).show()
        return
    }
    val file = File(path)
    if (!file.isFile && !file.isDirectory) {
        Toast.makeText(c, "File not found: $path", Toast.LENGTH_LONG).show()
        return
    }
    if (!Environment.isExternalStorageManager()) {
        Toast.makeText(c, "Allow file access, then press Start again", Toast.LENGTH_LONG).show()
        c.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:" + c.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return
    }
    try {
        c.startActivity(Intent(c, WiiUGameActivity::class.java).putExtra("path", file.absolutePath)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Throwable) {
        android.util.Log.e("RAKI", "Wii U launch failed", e)
        Toast.makeText(c, "Could not start the Wii U game: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
    }
}

// Reads the user's key file (keys.txt or a single .key), checks it and writes a clean
// <files>/cemu/keys.txt in the exact format the Cemu core parses. See WiiuKeys.kt.
fun importCemuKeys(c: Context, src: String): String = importKeysFile(c, File(src))

// ---- Save data backup / restore and game log export (Wii U settings page) ----

fun cemuSaveDir(c: Context): File = File(cemuUserDir(c), "mlc01/usr/save")

fun wiiuSaveSizeBytes(c: Context): Long {
    var total = 0L
    val root = cemuSaveDir(c)
    if (!root.isDirectory) return 0L
    try { root.walkTopDown().forEach { if (it.isFile) total += it.length() } } catch (e: Exception) { }
    return total
}

// Packs everything under mlc01/usr/save into a zip, keeping that folder path inside the zip.
fun backupWiiUSaves(c: Context, uri: Uri): String {
    return try {
        val root = cemuSaveDir(c)
        val files = if (root.isDirectory) root.walkTopDown().filter { it.isFile }.toList() else emptyList()
        if (files.isEmpty()) return "No save data to back up yet"
        val out = c.contentResolver.openOutputStream(uri) ?: return "Could not write the backup file"
        ZipOutputStream(out.buffered()).use { zip ->
            for (f in files) {
                val name = "mlc01/usr/save/" + f.relativeTo(root).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        "Save data backed up (${files.size} files)"
    } catch (e: Exception) {
        android.util.Log.e("RAKI", "Wii U save backup failed", e)
        "Backup failed: ${e.message ?: e.javaClass.simpleName}"
    }
}

// Reads a backup zip into a temp folder first, checks every entry, then replaces the saves.
fun restoreWiiUSaves(c: Context, uri: Uri): String {
    return try {
        val cemu = cemuUserDir(c)
        val tmp = File(c.cacheDir, "wiiu-saves-restore")
        tmp.deleteRecursively(); tmp.mkdirs()
        var files = 0
        val input = c.contentResolver.openInputStream(uri) ?: return "Could not open the backup file"
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name.replace('\\', '/')
                if (!name.startsWith("mlc01/usr/save/") || name.contains("..")) continue
                val out = File(tmp, name)
                if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) continue
                out.parentFile?.mkdirs()
                out.outputStream().use { zip.copyTo(it) }
                files++
            }
        }
        if (files == 0) { tmp.deleteRecursively(); return "This file is not a RAKI Wii U save backup" }
        val dest = File(cemu, "mlc01/usr/save")
        dest.deleteRecursively()
        File(tmp, "mlc01/usr/save").copyRecursively(dest, overwrite = true)
        tmp.deleteRecursively()
        "Saves restored ($files files). Start the game again"
    } catch (e: Exception) {
        android.util.Log.e("RAKI", "Wii U save restore failed", e)
        "Restore failed: ${e.message ?: e.javaClass.simpleName}"
    }
}

// Copies the Cemu log (it also holds the crash report) to the file the player picked.
fun exportWiiULog(c: Context, uri: Uri): String {
    return try {
        val log = File(cemuUserDir(c), "log.txt")
        if (!log.isFile) return "No game log yet. Start a game first, then export it"
        val text = log.readText()
        c.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } ?: return "Could not write the log file"
        "Game log saved (${text.length} characters)"
    } catch (e: Exception) {
        android.util.Log.e("RAKI", "Wii U log export failed", e)
        "Log export failed: ${e.message ?: e.javaClass.simpleName}"
    }
}
