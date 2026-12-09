package com.re3thor.game;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import com.re3thor.hud.HudPresentation;

import org.libsdl.app.SDLActivity;

/** Runs the lifted game (libmain.so) on SDL2. The game files are the user's own GOG copy,
 *  copied to this app's external files folder. The tracker goes on the Thor's bottom screen. */
public class GameActivity extends SDLActivity {
    /** How long Select + Start are held for a soft reset. */
    private static final long RESET_HOLD_MS = 2000;
    /** How long the window gets to draw its first frame, and how many restarts that may take. */
    private static final long FIRST_FRAME_MS = 5000;
    private static final int FIRST_FRAME_TRIES = 2;
    static final String EXTRA_TRIES = "tries";
    /** Which game: ResidentEvil3.exe (the default) or RE3_MERCE.exe, The Mercenaries. */
    public static final String EXTRA_EXE = "exe";
    public static final String EXE_RE3 = "ResidentEvil3.exe", EXE_MERCE = "RE3_MERCE.exe";

    private HudPresentation hud;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable reset = this::softReset;
    private final Runnable drawCheck = this::checkDrawn;
    private final Window.OnFrameMetricsAvailableListener frames = (w, metrics, dropped) -> ui.post(this::firstFrame);
    private boolean selectDown, startDown, resetArmed, drewFrame, started;

    /** Watches for Select + Start held together (the game still gets every key). */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BUTTON_SELECT || k == KeyEvent.KEYCODE_BUTTON_START) {
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            if (k == KeyEvent.KEYCODE_BUTTON_SELECT) selectDown = down; else startDown = down;
            if (selectDown && startDown) {
                if (!resetArmed) { resetArmed = true; ui.postDelayed(reset, RESET_HOLD_MS); }
            } else if (resetArmed) {
                resetArmed = false;
                ui.removeCallbacks(reset);
            }
        }
        return super.dispatchKeyEvent(e);
    }

    /**
     * Soft reset: back to the title screen without dying. The game has no way back of its own
     * short of a game over, so the app starts again: the tracker stores its map (closing it
     * saves), a small activity in another process is started to relaunch the game, and this
     * process ends. Saves are untouched.
     */
    private void softReset() {
        resetArmed = false;
        Log.i("re3", "soft reset");
        restart(0);
    }

    private void restart(int tries) {
        if (hud != null) hud.dismiss();
        startActivity(new Intent(this, RestartActivity.class)
                .putExtra(RestartActivity.EXTRA_PID, Process.myPid())
                .putExtra(EXTRA_TRIES, tries)
                .putExtra(EXTRA_EXE, exe())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Process.killProcess(Process.myPid());
    }

    /**
     * Now and then the window's first frame fails to draw (the graphics driver can't map its
     * buffer); Android then keeps the game's picture hidden for as long as the app runs: a black
     * top screen with the game going on behind it. Nothing brings that window back, so the app
     * starts again, as for a soft reset: at this point the game is still at its opening.
     */
    private void checkDrawn() {
        if (drewFrame) return;
        if (!hasWindowFocus()) { ui.postDelayed(drawCheck, FIRST_FRAME_MS); return; }
        int tries = getIntent().getIntExtra(EXTRA_TRIES, 0);
        if (tries >= FIRST_FRAME_TRIES) {
            Log.w("re3", "the window has not drawn; giving up restarting");
            showHud();
            return;
        }
        Log.w("re3", "the window has not drawn: restarting");
        restart(tries + 1);
    }

    private void firstFrame() {
        if (drewFrame) return;
        drewFrame = true;
        ui.removeCallbacks(drawCheck);
        getWindow().removeOnFrameMetricsAvailableListener(frames);
        if (started) showHud();
    }

    private String exe() {
        String e = getIntent().getStringExtra(EXTRA_EXE);
        return EXE_MERCE.equals(e) ? EXE_MERCE : EXE_RE3;
    }

    /** libmain.so is Resident Evil 3, libmerce.so The Mercenaries: each its own lifted exe. */
    public static String library(String exe) { return EXE_MERCE.equals(exe) ? "merce" : "main"; }

    @Override
    protected String[] getLibraries() {
        return new String[] { "SDL2", library(exe()) };
    }

    /** The exe the host runs (re3_main.c). */
    @Override
    protected String[] getArguments() {
        return new String[] { exe() };
    }

    /** The public APK (ON_DEVICE) runs the library the setup screen made on this device. */
    private String builtGame() { return getFilesDir() + "/game/lib" + library(exe()) + ".so"; }

    @Override
    public void loadLibraries() {
        if (!BuildConfig.ON_DEVICE) { super.loadLibraries(); return; }
        org.libsdl.app.SDL.loadLibrary("SDL2", this);
        System.load(builtGame());
    }

    @Override
    protected String getMainSharedObject() {
        return BuildConfig.ON_DEVICE ? builtGame() : super.getMainSharedObject();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // The game's folder, for the native side: set before SDL starts the game's thread.
        try {
            android.system.Os.setenv(GameFiles.ENV_DIR, String.valueOf(GameFiles.dir(this)), true);
        } catch (android.system.ErrnoException e) {
            Log.w("game", "cannot set " + GameFiles.ENV_DIR, e);
        }
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Only frames the window really drew are reported.
        getWindow().addOnFrameMetricsAvailableListener(frames, ui);
        hideBars();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        // The tracker opens once the game's window has drawn, so the two don't start together.
        if (drewFrame) showHud();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!drewFrame) { ui.removeCallbacks(drawCheck); ui.postDelayed(drawCheck, FIRST_FRAME_MS); }
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(drawCheck);
        super.onPause();
    }

    @Override
    protected void onStop() {
        started = false;
        if (hud != null) hud.dismiss();
        hud = null;
        super.onStop();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    private void showHud() {
        if (hud != null) return;
        Display bottom = HudPresentation.findDisplay(this, getDisplay());
        if (bottom == null) { Log.i("re3", "no second screen: no tracker"); return; }
        try {
            hud = new HudPresentation(this, bottom, GameFiles.dir(this));
            hud.setOnDismissListener(d -> { if (hud == d) hud = null; });
            hud.show();
            if (!trackerShown(this)) hide(hud);
        } catch (WindowManager.InvalidDisplayException e) {
            Log.w("re3", "tracker could not open on display " + bottom.getDisplayId(), e);
            hud = null;
        }
    }

    /** The start screen's settings (SharedPreferences "start", GameFiles.prefs) and its TRACKER
     *  setting: off leaves the bottom screen black. */
    public static final String PREFS = "start", PREF_TRACKER = "tracker";

    public static boolean trackerShown(android.content.Context c) {
        return c.getSharedPreferences(GameFiles.prefs(PREFS), MODE_PRIVATE).getBoolean(PREF_TRACKER, true);
    }

    /** The tracker unseen: a black screen. It still follows the game, so what it keeps (the rooms
     *  explored) stays up to date for when it is shown again. */
    private static void hide(android.app.Presentation p) {
        p.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK));
        android.view.ViewGroup content = p.findViewById(android.R.id.content);
        if (content != null) for (int i = 0; i < content.getChildCount(); i++)
            content.getChildAt(i).setVisibility(android.view.View.INVISIBLE);
    }

    /** Full screen: the status and navigation bars away, back for a swipe from the edge. */
    private void hideBars() {
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }
}
