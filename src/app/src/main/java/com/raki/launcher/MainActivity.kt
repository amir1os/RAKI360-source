package com.raki.launcher

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.InputDevice
import android.view.inputmethod.InputMethodManager
import android.provider.Settings
import android.webkit.*
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var files: ValueCallback<Array<Uri>>? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Bridge(), "RakiNative")
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                files?.onReceiveValue(null)
                files = cb
                startActivityForResult(p.createIntent(), 1)
                return true
            }
        }
        val root = android.widget.FrameLayout(this)
        root.addView(web)
        pad = TouchPad(this, false, { a, c -> dispatchKeyEvent(KeyEvent(a, c)) })
        pad.visibility = if (pspPrefs(this).let { it.getBoolean("ltouch", it.getBoolean("touch", false)) }) View.VISIBLE else View.GONE
        root.addView(pad)
        setContentView(root)
        web.settings.textZoom = getSharedPreferences("ui", MODE_PRIVATE).getInt("zoom", 100)
        web.loadUrl("file:///android_asset/index.html")
        intent?.getStringExtra("relaunch_wiiu")?.let { if (it.isNotEmpty()) relaunchWiiU(it) }
    }

    // A Wii U game asks for a fresh :wiiu process after the player adds keys.txt (Cemu reads keys once per process).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("relaunch_wiiu")?.let { if (it.isNotEmpty()) relaunchWiiU(it) }
    }

    private fun relaunchWiiU(path: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try { openWiiU(this, path) } catch (e: Throwable) { android.util.Log.e("RAKI", "Wii U relaunch failed", e) }
        }, 900)
    }

    private var held = ""
    private var picMax = 320
    private lateinit var pad: TouchPad
    private fun pad(k: String) = web.evaluateJavascript("window.padKey&&padKey('$k')", null)

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (isGamepadDevice(e.device) && !gamepadEnabled(this)) return true
        val k = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"; KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_DPAD_UP -> "up"; KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> "a"
            KeyEvent.KEYCODE_BUTTON_B -> "b"; KeyEvent.KEYCODE_BUTTON_X -> "x"
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_MENU -> "start"
            KeyEvent.KEYCODE_BUTTON_Y -> "y"; KeyEvent.KEYCODE_BUTTON_L1 -> "l1"
            KeyEvent.KEYCODE_BUTTON_R1 -> "r1"
            else -> return super.dispatchKeyEvent(e)
        }
        if (e.action == KeyEvent.ACTION_DOWN && (e.repeatCount == 0 || k in listOf("left", "right", "up", "down"))) pad(k)
        return true
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK) return super.dispatchGenericMotionEvent(e)
        if (!gamepadEnabled(this)) return true
        val x = e.getAxisValue(MotionEvent.AXIS_HAT_X) + e.getAxisValue(MotionEvent.AXIS_X)
        val y = e.getAxisValue(MotionEvent.AXIS_HAT_Y) + e.getAxisValue(MotionEvent.AXIS_Y)
        val k = if (x < -0.6) "left" else if (x > 0.6) "right" else if (y < -0.6) "up" else if (y > 0.6) "down" else ""
        if (k != held) { held = k; if (k != "") pad(k) }
        return true
    }

    inner class Bridge {
        @JavascriptInterface fun pspSet(key: String, value: String) = runOnUiThread {
            val e = pspPrefs(this@MainActivity).edit()
            if (key == "touch") e.putBoolean(key, value == "true")
            else if (key == "ltouch") { e.putBoolean(key, value == "true"); pad.visibility = if (value == "true") View.VISIBLE else View.GONE }
            else if (key == "layout" || key == "layout_wii" || key == "layout_wii2" || key == "layout_wiiu" || key == "layout_vita" || key == "padsys") { e.putString(key, value).commit(); pad.load() }
            else if (key == "fps" || key == "ps4pad") e.putBoolean(key, value == "true")
            else if (key == "quality" || key == "shader") e.putString(key, value)
            // a new quality preset replaces the matching manual choices
            if (key == "quality") saveUserOptions(this@MainActivity, userOptions(this@MainActivity).apply {
                remove("ppsspp_internal_resolution"); remove("ppsspp_texture_anisotropic_filtering") })
            e.apply()
        }
        @JavascriptInterface fun scale(s: Float) = runOnUiThread {
            val box = web.parent as View
            box.post {
                web.layoutParams = web.layoutParams.apply { width = (box.width / s).toInt(); height = (box.height / s).toInt() }
                web.pivotX = 0f; web.pivotY = 0f; web.scaleX = s; web.scaleY = s
            }
        }
        @JavascriptInterface fun gallery(max: Int) = runOnUiThread {
            picMax = max
            try { startActivityForResult(Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI).setType("image/*"), 7) }
            catch (e: Exception) { Toast.makeText(this@MainActivity, "No gallery app found", Toast.LENGTH_SHORT).show() }
        }
        @JavascriptInterface fun canCover() = Settings.canDrawOverlays(this@MainActivity)
        @JavascriptInterface fun askCover() = runOnUiThread { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        @JavascriptInterface fun cover(data: String, title: String, full: Boolean, seconds: Int) = runOnUiThread { showCover(applicationContext, data, title, full, seconds) }
        @JavascriptInterface fun engine(inside: Boolean) = pspPrefs(this@MainActivity).edit().putBoolean("inside", inside).apply()
        @JavascriptInterface fun pspGames(): String = scanPsp(this@MainActivity)
        // Wii U disc keys: shows how many are saved and lets the player pick keys.txt
        @JavascriptInterface fun wiiuKeyCount(): Int = keyCount(this@MainActivity)
        @JavascriptInterface fun wiiuPickKeys() = runOnUiThread {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream"))
                }, 9)
            } catch (e: Exception) { Toast.makeText(this@MainActivity, "Could not open the file picker", Toast.LENGTH_LONG).show() }
        }
        // Wii U settings page in the launcher: reads and writes the settings Cemu uses when a game starts.
        @JavascriptInterface fun wiiuAll(): String {
            val o = org.json.JSONObject()
            for ((k, v) in wiiuPrefs(this@MainActivity).all) if (v != null) o.put(k, v.toString())
            return o.toString()
        }
        @JavascriptInterface fun wiiuSet(key: String, value: String) {
            val e = wiiuPrefs(this@MainActivity).edit()
            if (value.isEmpty()) e.remove(key) else e.putString(key, value)
            e.apply()
        }
        // Wii settings page in the launcher: reads and writes the Dolphin core options used when a game starts.
        @JavascriptInterface fun wiiAll(): String {
            val o = org.json.JSONObject()
            for ((k, v) in wiiPrefs(this@MainActivity).all) if (v != null) o.put(k, v.toString())
            return o.toString()
        }
        @JavascriptInterface fun wiiSet(key: String, value: String) {
            val e = wiiPrefs(this@MainActivity).edit()
            if (value.isEmpty()) e.remove(key) else e.putString(key, value)
            e.apply()
        }
        @JavascriptInterface fun wiiuSaveBytes(): Long = wiiuSaveSizeBytes(this@MainActivity)
        @JavascriptInterface fun wiiuBackupSaves() = runOnUiThread { pickWiiUFile(Intent.ACTION_CREATE_DOCUMENT, "application/zip",
            "RAKI-WiiU-saves-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".zip", 10) }
        @JavascriptInterface fun wiiuRestoreSaves() = runOnUiThread { pickWiiUFile(Intent.ACTION_OPEN_DOCUMENT, "*/*", null, 11) }
        @JavascriptInterface fun wiiuExportLog() = runOnUiThread { pickWiiUFile(Intent.ACTION_CREATE_DOCUMENT, "text/plain", "RAKI-WiiU-log.txt", 12) }
        @JavascriptInterface fun wiiuDownloadPacks() {
            Toast.makeText(this@MainActivity, "Downloading graphic packs…", Toast.LENGTH_SHORT).show()
            Thread {
                val r = downloadGraphicPacks(applicationContext)
                runOnUiThread {
                    Toast.makeText(this@MainActivity, r, Toast.LENGTH_LONG).show()
                    web.evaluateJavascript("window.wiiuMsg&&wiiuMsg(${org.json.JSONObject.quote(r)})", null)
                }
            }.start()
        }
        // PS Vita settings page in the launcher: reads and writes the settings Vita3K uses when a game starts.
        @JavascriptInterface fun vitaPrefs(): String {
            val o = org.json.JSONObject()
            for ((k, v) in vitaPrefs(this@MainActivity).all) if (v != null) o.put(k, v.toString())
            return o.toString()
        }
        @JavascriptInterface fun vitaSet(key: String, value: String) {
            val e = vitaPrefs(this@MainActivity).edit()
            if (value.isEmpty()) e.remove(key) else e.putString(key, value)
            e.apply()
        }
        @JavascriptInterface fun vitaList() = runOnUiThread { startVitaTool("list", "", "", 20) }
        @JavascriptInterface fun vitaInstallDriver() = runOnUiThread {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, 24)
            } catch (e: Exception) { Toast.makeText(this@MainActivity, "Could not open the file picker", Toast.LENGTH_LONG).show() }
        }
        @JavascriptInterface fun vitaRemoveDriver(name: String) = runOnUiThread { startVitaTool("remove_driver", name, name, 26) }
        // PS Vita on-screen controller editor: button positions are shared with the overlay in the game.
        @JavascriptInterface fun vitaPadGet(): String = vitaPadLayout(this@MainActivity)
        @JavascriptInterface fun vitaPadSave(id: Int, x: Float, y: Float) = vitaPadMove(this@MainActivity, id, x, y)
        @JavascriptInterface fun vitaPadReset() = vitaPadDefaults(this@MainActivity)
        @JavascriptInterface fun vitaInstall(path: String, title: String) = runOnUiThread { startVitaTool("install_vpk", path, title, 21) }
        @JavascriptInterface fun vitaPickPup() = runOnUiThread {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, 23)
            } catch (e: Exception) { Toast.makeText(this@MainActivity, "Could not open the file picker", Toast.LENGTH_LONG).show() }
        }
        // settings backup, so choices survive even if the web storage is cleared
        @JavascriptInterface fun save(key: String, value: String) = getSharedPreferences("ui", MODE_PRIVATE).edit().putString(key, value).apply()
        @JavascriptInterface fun load(key: String): String = getSharedPreferences("ui", MODE_PRIVATE).getString(key, "") ?: ""
        @JavascriptInterface fun fontSize(percent: Int) = runOnUiThread {
            web.settings.textZoom = percent
            getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("zoom", percent).apply()
        }
        @JavascriptInterface fun canFiles() = canReadFiles(this@MainActivity)
        @JavascriptInterface fun askFiles() = runOnUiThread {
            if (android.os.Build.VERSION.SDK_INT >= 30) startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            else requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 3)
        }
        @JavascriptInterface fun list(path: String, mode: String): String = listDir(this@MainActivity, path, mode)
        @JavascriptInterface fun validateFile(path: String, console: String): String {
            val err = validateGameFile(path, console)
            return if (err == null) "" else err
        }
        @JavascriptInterface fun importGames(path: String): Int = importPath(this@MainActivity, path)
        @JavascriptInterface fun remove(key: String) = removeGame(this@MainActivity, key)
        @JavascriptInterface fun image(path: String, max: Int): String = readImage(path, max)
        @JavascriptInterface fun graphics(): String = coreOptions(this@MainActivity)
        @JavascriptInterface fun userGraphics(): String = userOptions(this@MainActivity).toString()
        @JavascriptInterface fun setGraphic(key: String, value: String) = saveUserOptions(this@MainActivity, userOptions(this@MainActivity).put(key, value))
        @JavascriptInterface fun resetGraphics() = saveUserOptions(this@MainActivity, org.json.JSONObject())
        @JavascriptInterface fun homeSettings() = runOnUiThread { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        @JavascriptInterface fun keyboard() = runOnUiThread {
            web.requestFocus()
            getSystemService(InputMethodManager::class.java).showSoftInput(web, InputMethodManager.SHOW_IMPLICIT)
        }
        @JavascriptInterface fun getApps(): String = listApps(this@MainActivity)
        @JavascriptInterface fun launch(key: String) = runOnUiThread {
            try { open(this@MainActivity, key) }
            catch (e: Exception) { Toast.makeText(this@MainActivity, "Could not open: ${e.javaClass.simpleName} ${e.message}", Toast.LENGTH_LONG).show() }
        }
    }

    private fun pickWiiUFile(action: String, mime: String, title: String?, code: Int) {
        try {
            val i = Intent(action).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mime
                if (title != null) putExtra(Intent.EXTRA_TITLE, title)
            }
            startActivityForResult(i, code)
        } catch (e: Exception) { Toast.makeText(this, "Could not open the file picker", Toast.LENGTH_LONG).show() }
    }

    private fun startVitaTool(action: String, path: String, title: String, code: Int) {
        try {
            startActivityForResult(Intent(this, VitaToolActivity::class.java)
                .putExtra("action", action).putExtra("path", path).putExtra("title", title), code)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not start the PS Vita tool", Toast.LENGTH_LONG).show()
        }
    }

    private fun vitaResult(json: String) {
        try {
            val msg = org.json.JSONObject(json).optString("msg")
            if (msg.isNotEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        } catch (e: Exception) { }
        web.evaluateJavascript("window.vitaResult&&vitaResult(${org.json.JSONObject.quote(json)})", null)
    }

    private fun wiiuResult(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        web.evaluateJavascript("window.wiiuMsg&&wiiuMsg(${org.json.JSONObject.quote(msg)})", null)
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code == 10 || code == 12) {
            val uri = data?.data
            if (result != RESULT_OK || uri == null) return
            wiiuResult(try { if (code == 12) exportWiiULog(this, uri) else backupWiiUSaves(this, uri) }
                catch (e: Exception) { "Failed: ${e.message ?: e.javaClass.simpleName}" })
            return
        }
        if (code == 11) {
            val uri = data?.data
            if (result != RESULT_OK || uri == null) return
            android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Restore save data?")
                .setMessage("All current Wii U save data will be replaced by the saves in this backup file. This cannot be undone.")
                .setPositiveButton("Restore") { _, _ ->
                    Thread {
                        val msg = try { restoreWiiUSaves(applicationContext, uri) }
                            catch (e: Exception) { "Restore failed: ${e.message ?: e.javaClass.simpleName}" }
                        runOnUiThread { wiiuResult(msg) }
                    }.start()
                }
                .setNegativeButton("Cancel", null).show()
            return
        }
        if (code == 23) {
            val uri = data?.data
            if (result != RESULT_OK || uri == null) return
            Toast.makeText(this, "Copying the firmware file…", Toast.LENGTH_SHORT).show()
            Thread {
                val dst = java.io.File(cacheDir, "vita-fw.pup")
                val msg = try {
                    contentResolver.openInputStream(uri)!!.use { i -> dst.outputStream().use { i.copyTo(it) } }
                    ""
                } catch (e: Exception) { "Could not read the firmware file: ${e.message ?: e.javaClass.simpleName}" }
                runOnUiThread {
                    if (msg.isEmpty()) startVitaTool("install_pup", dst.absolutePath, "", 22)
                    else { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); vitaResult(org.json.JSONObject().put("msg", msg).toString()) }
                }
            }.start()
            return
        }
        if (code == 24) {
            val uri = data?.data
            if (result != RESULT_OK || uri == null) return
            Toast.makeText(this, "Copying the GPU driver…", Toast.LENGTH_SHORT).show()
            Thread {
                val dst = java.io.File(cacheDir, "vita-driver.zip")
                val msg = try {
                    contentResolver.openInputStream(uri)!!.use { i -> dst.outputStream().use { i.copyTo(it) } }
                    ""
                } catch (e: Exception) { "Could not read the GPU driver file: ${e.message ?: e.javaClass.simpleName}" }
                runOnUiThread {
                    if (msg.isEmpty()) startVitaTool("install_driver", dst.absolutePath, "GPU driver", 25)
                    else { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); vitaResult(org.json.JSONObject().put("msg", msg).toString()) }
                }
            }.start()
            return
        }
        if (code == 20 || code == 21 || code == 22 || code == 25 || code == 26) {
            if (result != RESULT_OK) return
            val f = java.io.File(cacheDir, "vita_result.json")
            vitaResult(if (f.isFile) f.readText() else "{}")
            return
        }
        if (code == 9) {
            val uri = data?.data
            // Only a file with at least one 32 character hex key is saved; a bad file says why.
            val r = if (result != RESULT_OK || uri == null) "error: no key file chosen"
                else try { importKeysUri(this, uri) } catch (e: Exception) { "error: ${e.message ?: e.javaClass.simpleName}" }
            val shown = if (r.startsWith("error")) r.removePrefix("error:").trim() else r
            Toast.makeText(this, shown, Toast.LENGTH_LONG).show()
            web.evaluateJavascript("window.wiiuKeysDone&&wiiuKeysDone(${org.json.JSONObject.quote(shown)})", null)
            return
        }
        if (code == 7) {
            val uri = data?.data ?: return
            val out = try {
                val tmp = java.io.File(cacheDir, "pick")
                contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                readImage(tmp.path, picMax)
            } catch (e: Exception) { "" }
            web.evaluateJavascript("window.galleryDone&&galleryDone('$out')", null)
            return
        }
        files?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data))
        files = null
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    override fun onPause() { web.evaluateJavascript("window.pauseMusic&&pauseMusic()", null); super.onPause() }
    override fun onResume() { super.onResume(); web.evaluateJavascript("window.resumeMusic&&resumeMusic();window.fmRefresh&&fmRefresh();if(typeof ac!=='undefined'&&ac)ac.resume()", null) }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        web.evaluateJavascript("window.fmRefresh&&fmRefresh()", null)
    }

    @Deprecated("launcher stays open") override fun onBackPressed() {}
}
