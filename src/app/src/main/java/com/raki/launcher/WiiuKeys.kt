package com.raki.launcher

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

// ---- Wii U disc keys (keys.txt) ----
// Cemu reads keys.txt with these rules (src/Cafe/Filesystem/FST/KeyCache.cpp):
//  * the text after '#' or ';' is a comment,
//  * spaces, tabs, '-' and '_' are removed,
//  * the rest must be hexadecimal and exactly 32 characters (one AES-128 disc key),
//  * any other line is skipped (48 characters = title id + key is NOT read by Cemu),
//  * Cemu tries every key against the disc image, so the order does not matter and a key for
//    another region gives the "needs its disc key" error.
// RAKI parses the file with the same rules, converts "title id + key" lines (the format of some
// key lists on the web) to the Cemu format, and writes a clean keys.txt.

private const val MAX_KEY_FILE = 8 * 1024 * 1024
private const val DISC_KEY_OFFSET = 0x18000L + 0x100L   // same offset Cemu reads in FSTVolume::FindDiscKey
private const val DISC_HEADER_LEN = 48                   // 16 byte IV + 32 byte encrypted zeros

data class ParsedKeys(
    val keys: List<Pair<String, String>>,   // key (lowercase hex), comment from the file
    val fromTitleIdFormat: Int,
    val duplicates: Int,
    val skipped: Int,
    val problems: List<String>
) {
    val count: Int get() = keys.size
}

fun cemuKeysFile(c: Context) = File(cemuUserDir(c), "keys.txt")

private fun isHexText(s: String) = s.isNotEmpty() && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

internal fun readAtMost(input: InputStream, max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val n = input.read(buf)
        if (n <= 0) break
        out.write(buf, 0, n)
        total += n
        if (total >= max) break
    }
    return out.toByteArray()
}

// Text files saved by Windows/macOS/Android editors: UTF-8 with or without BOM, or UTF-16.
fun decodeKeyFile(bytes: ByteArray): String {
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    // UTF-16 without BOM ("Unicode" in Notepad): about half of the bytes in the header are zero
    val head = bytes.copyOfRange(0, minOf(bytes.size, 400))
    val zeros = head.count { it == 0.toByte() }
    if (head.size >= 8 && zeros > head.size / 3) return String(bytes, Charsets.UTF_16LE)
    return String(bytes, Charsets.UTF_8)
}

fun parseKeys(text: String): ParsedKeys {
    val keys = ArrayList<Pair<String, String>>()
    val seen = HashSet<String>()
    val problems = ArrayList<String>()
    var titleIdFormat = 0
    var duplicates = 0
    var skipped = 0
    var lineNo = 0
    for (raw in text.split('\n')) {
        lineNo++
        val line = raw.trimEnd('\r')
        var head = line
        var comment = ""
        val cut = line.indexOfFirst { it == '#' || it == ';' }
        if (cut >= 0) {
            head = line.substring(0, cut)
            comment = line.substring(cut + 1).trim()
        }
        val hex = head.filterNot { it == ' ' || it == '\t' || it == '-' || it == '_' }.trim()
        if (hex.isEmpty()) continue
        if (!isHexText(hex)) {
            skipped++
            if (problems.size < 4) problems.add("line $lineNo is not hexadecimal")
            continue
        }
        val key: String
        when (hex.length) {
            32 -> key = hex.lowercase()
            48 -> {
                // "title id + key" list (e.g. 0005000010101900<TAB>5C6C...): Cemu skips these lines
                val titleId = hex.substring(0, 16).lowercase()
                if (comment.isEmpty()) comment = "title id $titleId"
                titleIdFormat++
                key = hex.substring(16).lowercase()
            }
            else -> {
                skipped++
                if (problems.size < 4) problems.add("line $lineNo has ${hex.length} hex characters (a key has 32)")
                continue
            }
        }
        if (!seen.add(key)) { duplicates++; continue }
        keys.add(key to comment)
    }
    return ParsedKeys(keys, titleIdFormat, duplicates, skipped, problems)
}

// Writes a clean keys.txt in the exact format Cemu parses. The old file is kept as keys.txt.bak.
private fun writeKeys(c: Context, parsed: ParsedKeys): Boolean {
    return try {
        val file = cemuKeysFile(c).apply { parentFile?.mkdirs() }
        if (file.isFile) file.copyTo(File(file.parentFile, "keys.txt.bak"), overwrite = true)
        val sb = StringBuilder()
        sb.append("# keys.txt written by RAKI 360\n")
        sb.append("# Cemu format: one 32 character hex disc key per line, text after '#' is a comment\n")
        for ((key, comment) in parsed.keys) {
            sb.append(key)
            if (comment.isNotEmpty()) sb.append(" # ").append(comment)
            sb.append('\n')
        }
        val tmp = File(file.parentFile, "keys.txt.tmp")
        tmp.writeText(sb.toString())
        tmp.renameTo(file) || run {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
            true
        }
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "keys.txt write failed", t)
        false
    }
}

private fun hexToBytes(hex: String) = ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
private fun bytesToHex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

private fun looksLikeRawKey(bytes: ByteArray, name: String): Boolean {
    if (bytes.size != 16) return false
    val ext = name.substringAfterLast('.', "").lowercase()
    if (ext == "key" || ext == "dkey" || ext == "bin") return true
    return bytes.any { it < 0x20 || it > 0x7e }   // a binary file, not a text key list
}

private fun resultText(p: ParsedKeys): String {
    val parts = ArrayList<String>()
    parts.add(if (p.count == 1) "1 key" else "${p.count} keys")
    if (p.fromTitleIdFormat > 0) parts.add("${p.fromTitleIdFormat} converted from the title id format")
    if (p.duplicates > 0) parts.add("${p.duplicates} duplicate line(s) removed")
    if (p.skipped > 0) parts.add("${p.skipped} line(s) skipped")
    return "keys.txt saved: " + parts.joinToString(", ")
}

fun importKeysBytes(c: Context, bytes: ByteArray, fileName: String = ""): String {
    if (bytes.isEmpty()) return "error: the file is empty"
    if (looksLikeRawKey(bytes, fileName)) {
        val key = bytesToHex(bytes)
        return importKeysText(c, "$key # from ${fileName.ifEmpty { "a .key file" }}")
    }
    return importKeysText(c, decodeKeyFile(bytes))
}

fun importKeysText(c: Context, text: String): String {
    val parsed = parseKeys(text)
    if (parsed.count == 0) {
        val why = if (parsed.problems.isEmpty()) "no key line found" else parsed.problems.joinToString("; ")
        return "error: no 32 character hex key in this file ($why)"
    }
    if (!writeKeys(c, parsed)) return "error: could not write keys.txt"
    return resultText(parsed)
}

fun importKeysFile(c: Context, file: File): String {
    return try {
        if (!file.isFile) return "error: file not found"
        importKeysBytes(c, file.inputStream().use { readAtMost(it, MAX_KEY_FILE) }, file.name)
    } catch (t: Throwable) {
        "error: ${t.message ?: t.javaClass.simpleName}"
    }
}

fun importKeysUri(c: Context, uri: Uri): String {
    return try {
        val stream = c.contentResolver.openInputStream(uri) ?: return "error: cannot read this file"
        val bytes = stream.use { readAtMost(it, MAX_KEY_FILE) }
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: ""
        importKeysBytes(c, bytes, name)
    } catch (t: Throwable) {
        "error: ${t.message ?: t.javaClass.simpleName}"
    }
}

// Number of usable keys in keys.txt (the settings row shows it).
fun keyCount(c: Context): Int {
    return try {
        val f = cemuKeysFile(c)
        if (!f.isFile) 0 else parseKeys(decodeKeyFile(f.inputStream().use { readAtMost(it, MAX_KEY_FILE) })).count
    } catch (t: Throwable) {
        0
    }
}

// Cemu checks the encrypted partition header with every key in keys.txt, so RAKI can do the same
// test on an uncompressed image and say for sure whether a usable key is in the file.
// Returns 1 = a key matches, 0 = no key matches, 2 = the header is already decrypted, 3 = no test.
private fun discKeyState(file: File, keys: List<String>): Int {
    return try {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < DISC_KEY_OFFSET + DISC_HEADER_LEN) return 3
            val buf = ByteArray(DISC_HEADER_LEN)
            raf.seek(DISC_KEY_OFFSET)
            raf.readFully(buf)
            if (buf.copyOfRange(16, DISC_HEADER_LEN).all { it == 0.toByte() }) return 2
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            for (key in keys) {
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(hexToBytes(key), "AES"),
                    IvParameterSpec(buf.copyOfRange(0, 16)))
                if (cipher.doFinal(buf, 16, 32).all { it == 0.toByte() }) return 1
            }
            0
        }
    } catch (t: Throwable) {
        android.util.Log.e("RAKI", "disc key test failed", t)
        3
    }
}

private fun isDiscImage(path: String): Boolean {
    val ext = path.substringAfterLast('.', "").lowercase()
    return ext == "wud" || ext == "iso"
}

// Title id of a game folder (extracted / NUS title). A disc image hides it until it is decrypted.
fun folderTitleId(gamePath: String): String {
    val file = File(gamePath)
    val dir = if (file.isDirectory) file else file.parentFile ?: return ""
    val candidates = listOf(File(dir, "meta/meta.xml"), File(dir, "code/app.xml"), File(dir, "../meta/meta.xml"))
    for (f in candidates) {
        try {
            if (!f.isFile) continue
            val text = f.readText()
            val m = Regex("title_id\\s*=\\s*\"([0-9a-fA-F]{16})\"").find(text)
                ?: Regex("<title_id[^>]*>([0-9a-fA-F]{16})<").find(text)
            if (m != null) return m.groupValues[1].lowercase()
        } catch (t: Throwable) { }
    }
    return ""
}

// Clear answer for the "needs its disc key" dialog: what is in keys.txt and what is wrong.
fun diagnoseKeys(c: Context, gamePath: String): String {
    val file = cemuKeysFile(c)
    val parsed = try {
        if (file.isFile) parseKeys(decodeKeyFile(file.inputStream().use { readAtMost(it, MAX_KEY_FILE) })) else null
    } catch (t: Throwable) { null }
    val n = parsed?.count ?: 0
    val lines = ArrayList<String>()
    when {
        parsed == null || n == 0 -> {
            lines.add("No usable key in keys.txt yet.")
            lines.add("Pick the keys.txt file that has the disc key of this game (or a .key file).")
        }
        isDiscImage(gamePath) -> {
            lines.add("keys.txt: $n key(s).")
            when (discKeyState(File(gamePath), parsed.keys.map { it.first })) {
                1 -> lines.add("One key opens this image, but Cemu did not load it. Start the game again from the launcher.")
                2 -> lines.add("This image is already decrypted. Cemu needs the original encrypted .wud/.wux dump plus its disc key.")
                3 -> lines.add("No key matched, but this file is too short for the test. Cemu tries every key when the game starts.")
                else -> lines.add("No key in keys.txt opens this image. The game needs the disc key of this exact dump and region. A key for another region or another dump does not work.")
            }
        }
        gamePath.contains(".wux", ignoreCase = true) -> {
            lines.add("keys.txt: $n key(s).")
            lines.add("Cemu tries every key when the game starts. If the key is missing, add the disc key of this dump to keys.txt.")
        }
        else -> {
            lines.add("keys.txt: $n key(s).")
            val tid = folderTitleId(gamePath)
            if (tid.isNotEmpty()) lines.add("This game's title id is $tid.")
            lines.add("The key for this game is not in the file.")
        }
    }
    val sidecar = File(gamePath.substringBeforeLast('.') + ".key")
    if (!isDiscImage(gamePath) && sidecar.isFile) lines.add("A key file is next to the game: ${sidecar.name}")
    if (parsed != null && parsed.skipped > 0) lines.add("${parsed.skipped} line(s) of keys.txt are not a 32 character hex key.")
    return lines.joinToString("\n")
}
