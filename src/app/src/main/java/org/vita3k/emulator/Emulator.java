package org.vita3k.emulator;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.Keep;

import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLSurface;
import org.vita3k.emulator.overlay.InputOverlay;

import com.raki.launcher.PspKt;
import com.raki.launcher.VitaKt;

// Runs one PS Vita game with the Vita3K core inside RAKI 360 (own process, freed on exit).
// Trimmed version of Vita3K's Android Emulator activity (GPL-2.0): only the parts a game needs.
public class Emulator extends SDLActivity implements InputManager.InputDeviceListener {
    public static final String EXTRA_TITLE_ID = "title_id";
    public static final String EXTRA_GAME_TITLE = "game_title";

    private EmuSurface mSurface;
    private String currentGameId = "";
    private boolean menuOpen = false;
    private InputManager mInputManager;

    @Override
    protected String[] getLibraries() {
        return new String[] { "Vita3K" };
    }

    @Override
    protected String[] getArguments() {
        Intent intent = getIntent();
        String titleId = intent != null ? intent.getStringExtra(EXTRA_TITLE_ID) : null;
        if (titleId != null && !titleId.isEmpty()) {
            return new String[] { "-r", titleId };
        }
        return new String[] {};
    }

    @Override
    protected SDLSurface createSDLSurface(Context context) {
        mSurface = new EmuSurface(context);
        mSurface.post(() -> {
            InputOverlay overlay = getmOverlay();
            if (overlay != null) {
                if (overlay.getParent() == null && mSurface.getParent() instanceof ViewGroup) {
                    ((ViewGroup) mSurface.getParent()).addView(overlay);
                }
                updateTouchControlsVisibility();
                // the virtual controller can only attach after SDL has started its gamepad subsystem
                overlay.postDelayed(() -> {
                    try {
                        overlay.rebindController();
                    } catch (Throwable ignored) {
                    }
                }, 2500);
            }
        });
        return mSurface;
    }

    public InputOverlay getmOverlay() {
        return mSurface != null ? mSurface.getmOverlay() : null;
    }

    // Any real controller (PS4 / PS5 / Xbox and so on) is detected here; the built-in SDL
    // gamepad layer feeds it to the Vita3K core as the emulated PlayStation controller.
    private boolean hasPhysicalGamepad() {
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(id);
                if (device == null || device.isVirtual()) {
                    continue;
                }
                int sources = device.getSources();
                if ((sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                        || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    // Shows the on-screen controls unless they are turned off, or a physical controller is
    // connected while "Hide touch controls with a controller" is enabled.
    private void updateTouchControlsVisibility() {
        InputOverlay overlay = getmOverlay();
        if (overlay == null) {
            return;
        }
        boolean enabled = VitaKt.vitaShowTouch(this);
        boolean hideForPad = VitaKt.vitaHidePadWithController(this) && hasPhysicalGamepad();
        if (enabled && !hideForPad) {
            overlay.setState(VitaKt.vitaOverlayMask(this));
            overlay.setAllowVirtualController(true);
            overlay.setVisibility(View.VISIBLE);
        } else {
            try {
                overlay.releaseAllInputs();
            } catch (Throwable ignored) {
            }
            overlay.setAllowVirtualController(false);
            overlay.setVisibility(View.GONE);
        }
    }

    @Override
    public void onInputDeviceAdded(int deviceId) {
        updateTouchControlsVisibility();
    }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        updateTouchControlsVisibility();
    }

    @Override
    public void onInputDeviceChanged(int deviceId) {
        updateTouchControlsVisibility();
    }

    @Keep
    public void setCurrentGameId(String gameId) {
        runOnUiThread(() -> {
            currentGameId = gameId != null ? gameId : "";
            InputOverlay overlay = getmOverlay();
            if (overlay != null) {
                overlay.refreshOverlayScope(currentGameId);
            }
        });
    }

    @Keep
    public int getNativeDisplayRotation() {
        return getWindowManager().getDefaultDisplay().getRotation();
    }

    private native void setNativeDisplayRotation(int rotation);

    public native void filedialogReturn(String result_path);

    public void openPauseMenuFromController() {
        runOnUiThread(this::showMenu);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!VitaKt.initVita(this)) {
            Toast.makeText(this, "PS Vita core could not start", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        // Apply the launcher's PS Vita settings and on-screen control choices before the core boots.
        VitaKt.applyVitaSettings(this);
        VitaKt.applyVitaOverlaySettings(this);
        super.onCreate(savedInstanceState);
        mInputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
        if (mInputManager != null) {
            mInputManager.registerInputDeviceListener(this, null);
        }
        View anchor = mSurface != null ? mSurface : getWindow().getDecorView();
        anchor.post(this::updateTouchControlsVisibility);
    }

    private void showMenu() {
        if (menuOpen || isFinishing()) {
            return;
        }
        menuOpen = true;
        String title = getIntent().getStringExtra(EXTRA_GAME_TITLE);
        if (title == null || title.isEmpty()) {
            title = currentGameId;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title.isEmpty() ? "RAKI 360" : title)
                .setItems(new String[] { "Continue", "Exit game" }, (d, which) -> {
                    if (which == 1) {
                        quitGame();
                    }
                })
                .setOnDismissListener(d -> menuOpen = false)
                .show();
    }

    private void quitGame() {
        try {
            NativeLib.INSTANCE.requestAppQuit();
        } catch (Throwable ignored) {
        }
        finish();
    }

    @Override
    protected void onPause() {
        try {
            if (NativeLib.INSTANCE.isAppRunning()) {
                NativeLib.INSTANCE.setPauseReasonEnabled(NativeLib.PAUSE_REASON_BACKGROUND, true);
            }
        } catch (Throwable ignored) {
        }
        InputOverlay overlay = getmOverlay();
        if (overlay != null) {
            try {
                overlay.releaseAllInputs();
            } catch (Throwable ignored) {
            }
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        final View anchor = mSurface != null ? mSurface : getWindow().getDecorView();
        anchor.post(() -> {
            try {
                if (NativeLib.INSTANCE.isAppRunning()) {
                    NativeLib.INSTANCE.setPauseReasonEnabled(NativeLib.PAUSE_REASON_BACKGROUND, false);
                }
            } catch (Throwable ignored) {
            }
            updateTouchControlsVisibility();
        });
    }

    private static boolean isGamepadEvent(int sources, InputDevice device) {
        if (device != null && !device.isVirtual()) {
            int ds = device.getSources();
            if ((ds & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (ds & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
                return true;
            }
        }
        return (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean pad = isGamepadEvent(event.getSource(), event.getDevice());
        boolean allowed = PspKt.gamepadEnabled(this);
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (pad && !allowed) return true;
            if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0) {
                showMenu();
            }
            return true;
        }
        if (pad && !allowed) return true;
        return super.dispatchKeyEvent(event);
    }

    // SDL reads the sticks from the view that has focus. Send gamepad sticks straight to SDL, so
    // they keep working even when the on-screen controls hold the focus.
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (isGamepadEvent(event.getSource(), null)) {
            if (!PspKt.gamepadEnabled(this)) return true;
            if (mSurface != null) {
                try {
                    if (mSurface.dispatchGenericMotionEvent(event)) return true;
                } catch (Throwable ignored) {
                }
            }
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    protected void onDestroy() {
        if (mInputManager != null) {
            try {
                mInputManager.unregisterInputDeviceListener(this);
            } catch (Throwable ignored) {
            }
            mInputManager = null;
        }
        super.onDestroy();
        if (isFinishing()) {
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }
}
