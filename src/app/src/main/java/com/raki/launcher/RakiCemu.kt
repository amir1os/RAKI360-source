package com.raki.launcher

import android.content.Context
import info.cemu.cemu.nativeinterface.NativeActiveSettings
import info.cemu.cemu.nativeinterface.NativeEmulation
import info.cemu.cemu.nativeinterface.NativeGameTitles
import info.cemu.cemu.nativeinterface.NativeGraphicPacks
import info.cemu.cemu.nativeinterface.NativeSettings
import info.cemu.cemu.nativeinterface.NativeSwkbd
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

// ---- Cemu core, embedded in RAKI 360 (no separate Cemu app) ----
// The native library (libCemuAndroid.so) and its data files come unmodified from the official
// Cemu for Android release (SapphireRhodonite/Cemu, MPL-2.0) and are added by the Gradle task fetchCemu.

fun wiiuOpt(c: Context, key: String, def: String): String = wiiuPrefs(c).getString(key, def) ?: def
fun wiiuOptInt(c: Context, key: String, def: Int): Int = wiiuOpt(c, key, def.toString()).toIntOrNull() ?: def
fun wiiuOptBool(c: Context, key: String, def: Boolean): Boolean = wiiuOpt(c, key, def.toString()) == "true"

// Every Cemu path lives in the app's external files folder, so uninstalling RAKI removes it cleanly.
fun cemuUserDir(c: Context): File = File(c.getExternalFilesDir(null) ?: c.filesDir, "cemu")
fun cemuDataDir(c: Context): File = File(cemuUserDir(c), "data")

// Graphic pack presets written by the launcher: they only touch the Cemu settings listed here.
val WIIU_PRESETS = mapOf(
    "speed" to mapOf("async" to "true", "vsync" to "0", "filter" to "0", "down" to "0", "scale" to "0", "barriers" to "false", "hud" to "0"),
    "balanced" to mapOf("async" to "true", "vsync" to "1", "filter" to "0", "down" to "0", "scale" to "0", "barriers" to "true", "hud" to "0"),
    "quality" to mapOf("async" to "true", "vsync" to "2", "filter" to "1", "down" to "0", "scale" to "0", "barriers" to "true", "hud" to "0"),
)

private var cemuLoaded = false
private var cemuReady = false

// Loads the Cemu core and prepares its folders. Runs once per process (the game has its own process).
@Synchronized
fun initCemu(c: Context) {
    if (cemuReady) return
    if (!cemuLoaded) {
        System.loadLibrary("CemuAndroid")
        cemuLoaded = true
    }
    val user = cemuUserDir(c).apply { mkdirs() }
    val data = cemuDataDir(c).apply { mkdirs() }
    NativeEmulation.setDPI(c.resources.displayMetrics.density)
    NativeActiveSettings.initializeActiveSettings(user.path, user.path, data.path, user.path)
    NativeActiveSettings.setNativeLibDir(c.applicationInfo.nativeLibraryDir)
    NativeActiveSettings.setInternalDir(c.applicationInfo.dataDir)
    NativeEmulation.initializeEmulation()
    NativeSwkbd.initializeSwkbd()
    copyCemuData(c, data)
    NativeGraphicPacks.refreshGraphicPacks()
    cemuReady = true
}

// Copies the Cemu data files (game profiles, shared fonts) into data/ when their hash changes.
private fun copyCemuData(c: Context, data: File) {
    val newHash = try { c.assets.open("cemu/hash.txt").use { it.reader().readText().trim() } } catch (e: Exception) { return }
    val hashFile = File(data, "hash.txt")
    val oldHash = if (hashFile.isFile) hashFile.readText().trim() else ""
    if (oldHash == newHash && File(data, "gameProfiles").isDirectory && File(data, "resources").isDirectory) return
    File(data, "gameProfiles").deleteRecursively()
    File(data, "resources").deleteRecursively()
    try {
        copyAsset(c, "cemu/gameProfiles", File(data, "gameProfiles"))
        copyAsset(c, "cemu/resources", File(data, "resources"))
        hashFile.writeText(newHash)
    } catch (e: Exception) {
        android.util.Log.e("RAKI", "Cemu data copy failed", e)
    }
}

private fun copyAsset(c: Context, from: String, to: File) {
    val children = c.assets.list(from) ?: return
    if (children.isEmpty()) {
        to.parentFile?.mkdirs()
        c.assets.open(from).use { i -> FileOutputStream(to).use { o -> i.copyTo(o) } }
    } else {
        to.mkdirs()
        for (name in children) copyAsset(c, "$from/$name", File(to, name))
    }
}

// Pushes RAKI's settings into the Cemu core. Call before prepareTitle (the renderer reads them at start).
fun applyCemuSettings(c: Context) {
    val preset = WIIU_PRESETS[wiiuOpt(c, "gfx", "balanced")] ?: emptyMap()
    fun v(key: String, def: String): String = wiiuPrefs(c).getString(key, null) ?: preset[key] ?: def
    NativeSettings.setAsyncShaderCompile(v("async", "true") == "true")
    NativeSettings.setVsyncMode(v("vsync", "1").toIntOrNull()?.coerceIn(0, 2) ?: 1)
    NativeSettings.setFullscreenScaling(v("scale", "0").toIntOrNull()?.coerceIn(0, 1) ?: 0)
    NativeSettings.setUpscalingFilter(v("filter", "0").toIntOrNull()?.coerceIn(0, 3) ?: 0)
    NativeSettings.setDownscalingFilter(v("down", "0").toIntOrNull()?.coerceIn(0, 3) ?: 0)
    NativeSettings.setAccurateBarriers(v("barriers", "true") == "true")
    // TV sound only, so the GamePad audio stream is not mixed on top of it.
    NativeSettings.setAudioDeviceEnabled(true, true)
    NativeSettings.setAudioDeviceChannels(v("channels", "1").toIntOrNull()?.coerceIn(0, 2) ?: 1, true)
    NativeSettings.setAudioDeviceVolume((wiiuOpt(c, "volume", "100").toIntOrNull() ?: 100).coerceIn(0, 100), true)
    if (wiiuPrefs(c).contains("audiolatency")) {
        v("audiolatency", "0").toIntOrNull()?.let { NativeSettings.setAudioLatency(it.coerceIn(0, 276)) }
    }
    NativeSettings.setAudioDeviceEnabled(false, false)
    // Performance overlay: 0 off, 1 FPS, 2 full (FPS, draw calls, CPU, RAM, VRAM)
    val hud = v("hud", "0").toIntOrNull() ?: 0
    NativeSettings.setOverlayPosition(if (hud > 0) NativeSettings.OverlayScreenPosition.TOP_LEFT else NativeSettings.OverlayScreenPosition.DISABLED)
    NativeSettings.setOverlayTextScalePercentage(100)
    NativeSettings.setOverlayFPSEnabled(hud > 0)
    NativeSettings.setOverlayDrawCallsPerFrameEnabled(hud > 1)
    NativeSettings.setOverlayCPUUsageEnabled(hud > 1)
    NativeSettings.setOverlayRAMUsageEnabled(hud > 1)
    NativeSettings.setOverlayVRAMUsageEnabled(hud > 1)
    NativeSettings.setOverlayDebugEnabled(false)
    NativeSettings.setNotificationsPosition(NativeSettings.OverlayScreenPosition.DISABLED)
    try { NativeSettings.saveSettings() } catch (e: Throwable) { android.util.Log.e("RAKI", "Cemu settings save failed", e) }
}

// ---- Graphic packs (resolution, FPS++, shadows...) from the official cemu_graphic_packs releases ----

fun graphicPacksDir(c: Context): File = File(cemuUserDir(c), "graphicPacks/downloadedGraphicPacks")

fun downloadGraphicPacks(c: Context): String {
    return try {
        val api = URL("https://api.github.com/repos/cemu-project/cemu_graphic_packs/releases/latest")
        val conn = (api.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000; readTimeout = 30000
            setRequestProperty("User-Agent", "RAKI360")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val json = try { conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
        val release = JSONObject(json)
        val version = release.optString("name").ifEmpty { release.optString("tag_name") }
        val asset = release.getJSONArray("assets").getJSONObject(0)
        val url = asset.getString("browser_download_url")
        val tmp = File(c.cacheDir, "wiiu-packs.zip")
        val dconn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000; readTimeout = 120000
            setRequestProperty("User-Agent", "RAKI360")
            instanceFollowRedirects = true
        }
        dconn.inputStream.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } }
        dconn.disconnect()
        val dir = graphicPacksDir(c)
        dir.deleteRecursively()
        dir.mkdirs()
        val root = dir.canonicalFile
        ZipInputStream(tmp.inputStream().buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val out = File(root, e.name)
                if (!out.canonicalPath.startsWith(root.path + File.separator)) continue
                if (e.isDirectory) out.mkdirs()
                else { out.parentFile?.mkdirs(); FileOutputStream(out).use { o -> zip.copyTo(o) } }
            }
        }
        tmp.delete()
        File(dir, "version.txt").writeText(version)
        try { NativeGraphicPacks.refreshGraphicPacks() } catch (e: Throwable) { }
        "Graphic packs installed: $version"
    } catch (e: Exception) {
        android.util.Log.e("RAKI", "Graphic pack download failed", e)
        "error: ${e.message ?: e.javaClass.simpleName}"
    }
}

// Per-game options chosen in the launcher's Wii U settings page or in the in-game menu.
// They are stored as strings ("pg:<game path>:<option>") so the launcher and the game process share them.
// Call after prepareTitle (the title id is known then) and before initializeSystems.
fun applyPerGamePrefs(c: Context, path: String, titleId: Long) {
    if (titleId == 0L) return
    val p = wiiuPrefs(c)
    val pre = "pg:$path:"
    fun v(k: String): String? = p.all[pre + k]?.toString()
    try { v("cpu")?.toIntOrNull()?.let { NativeGameTitles.setCpuModeForTitle(titleId, it) } } catch (t: Throwable) { android.util.Log.e("RAKI", "per-game cpu option failed", t) }
    try { v("quantum")?.toIntOrNull()?.let { NativeGameTitles.setThreadQuantumForTitle(titleId, it) } } catch (t: Throwable) { android.util.Log.e("RAKI", "per-game quantum option failed", t) }
    try { v("smath")?.let { NativeGameTitles.setShaderMultiplicationAccuracyForTitleEnabled(titleId, it == "true") } } catch (t: Throwable) { android.util.Log.e("RAKI", "per-game shader option failed", t) }
    try { v("libs")?.let { NativeGameTitles.setLoadingSharedLibrariesForTitleEnabled(titleId, it == "true") } } catch (t: Throwable) { android.util.Log.e("RAKI", "per-game shared library option failed", t) }
    if (v("clear") == "true") {
        try { NativeGameTitles.removeShaderCacheFilesForTitle(titleId) } catch (t: Throwable) { android.util.Log.e("RAKI", "shader cache clear failed", t) }
        p.edit().remove(pre + "clear").apply()
    }
    try { NativeSettings.saveSettings() } catch (t: Throwable) { }
}

// Title id of a prepared game (base title), used for per-game options and graphic packs.
fun currentBaseTitleId(): Long = try {
    NativeGameTitles.getInstalledGamesTitleIds().firstOrNull { (it ushr 32) == 0x00050000L } ?: 0L
} catch (e: Throwable) { 0L }
