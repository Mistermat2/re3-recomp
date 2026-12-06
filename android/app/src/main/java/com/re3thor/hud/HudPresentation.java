package com.re3thor.hud;

import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.WindowManager;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

/**
 * The tracker on the Thor's bottom screen: the companion app's map view, fed straight from the
 * game's memory. A Presentation owned by the game's activity, never focusable, so the controller
 * stays with the game.
 *
 * Map files come from the game folder (the app's external files folder, next to bio3.ini):
 * mapdata.json, gamemap.json and items/ (made on the PC by re3-thor-companion's tools from the
 * user's own game files). Explored rooms clear by themselves when a new game starts (Progress);
 * long-press twice to clear them by hand. Each save the game writes gets a copy of the map, and
 * loading it brings that copy back (Progress.keepFor / restoreFor). Drag and pinch the map; double-tap (or the corner
 * button) to have the map fill the screen.
 */
public final class HudPresentation extends Presentation {
    private static final long POLL_MS = 66, AUTOSAVE_MS = 10_000, RESET_WINDOW_MS = 3_000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final File gameDir;
    private Progress progress;
    private HudView view;
    private long lastSave, resetArmed;
    private long saveStamp;
    /** The fingerprint last looked up, and the one a copy was last kept or brought back for. */
    private String lastFp, settledFp;
    /** The last state seen in play (the game saves from its typewriter screen). */
    private GameState lastPlay;

    /** Changes whenever the game writes a save (saves/*.sav: times and sizes). */
    private long saveStamp() {
        File[] files = new File(gameDir, "saves").listFiles();
        long h = 0;
        if (files != null) for (File f : files)
            if (f.getName().endsWith(".sav")) h = h * 31 + f.lastModified() * 7 + f.length();
        return h;
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            GameState s = NativeState.read();
            if (s != null) {
                // The attract demo is not the player's: nothing it does is recorded.
                if (s.inPlay() && !s.demo) {
                    // Whenever the state changes: if it is exactly the state a save was made in
                    // (a load just put it back), bring back the map kept then. Not tied to leaving
                    // the title: after a game over the game may not show as out of play.
                    String fp = s.fingerprint();
                    if (fp != null && !fp.equals(lastFp)) {
                        lastFp = fp;
                        if (!fp.equals(settledFp) && progress.restoreFor(fp)) {
                            settledFp = fp;
                            view.invalidate();
                        }
                    }
                    if (progress.newGame(s.pickups, s.stage)) view.invalidate();
                    progress.record(s.roomId(), s.x, s.z);
                    lastPlay = s;
                }
                long stamp = saveStamp();
                if (stamp != saveStamp && lastPlay != null) {
                    settledFp = lastPlay.fingerprint();
                    progress.keepFor(settledFp);
                }
                saveStamp = stamp;
                view.setConnected(s.game);
                view.setState(s);
                if (!view.hasHeartbeat()) view.setHeartbeat(NativeState.readHeartbeat());
            } else {
                view.setConnected(false);
            }
            long now = SystemClock.uptimeMillis();
            if (now - lastSave > AUTOSAVE_MS) { progress.save(); lastSave = now; }
            if (resetArmed != 0 && now - resetArmed > RESET_WINDOW_MS) { resetArmed = 0; view.setMessage(null); }
            ui.postDelayed(this, POLL_MS);
        }
    };

    /** The bottom screen (a presentation display other than the one the game is on), or null.
     *  Not another app's private or switched-off display (an emulator may keep a hidden one). */
    public static Display findDisplay(Context ctx, Display gameDisplay) {
        DisplayManager dm = ctx.getSystemService(DisplayManager.class);
        Display fallback = null;
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (gameDisplay != null && d.getDisplayId() == gameDisplay.getDisplayId()) continue;
            if ((d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
            if (d.getState() == Display.STATE_ON) return d;
            if (fallback == null) fallback = d;
        }
        return fallback;
    }

    public HudPresentation(Context outer, Display display, File gameDir) {
        super(outer, display);
        this.gameDir = gameDir;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        progress = new Progress(getContext().getFilesDir());
        view = new HudView(getContext(), progress);
        view.setOnLongClickListener(v -> { longPress(); return true; });
        setContentView(view);
        File items = new File(gameDir, "items");
        items.mkdirs();                                     // made by the app, so adb can push into it
        view.setItemDir(items);
        saveStamp = saveStamp();                            // saves made before now aren't ours
        loadMaps();
    }

    @Override
    protected void onStart() {
        super.onStart();
        ui.post(poll);
    }

    @Override
    protected void onStop() {
        ui.removeCallbacks(poll);
        if (progress != null) progress.save();
        super.onStop();
    }

    private void loadMaps() {
        String md = readText(new File(gameDir, "mapdata.json"));
        String gm = readText(new File(gameDir, "gamemap.json"));
        try {
            view.setMap(md != null ? MapData.parse(md) : null);
            if (md == null) view.setMessage("Copy mapdata.json and gamemap.json to the game folder");
        } catch (Exception e) {
            view.setMessage("mapdata.json couldn't be read");
        }
        try {
            view.setGameMap(gm != null ? GameMap.parse(gm) : null);
        } catch (Exception e) {
            view.setGameMap(null);
        }
    }

    /** First long-press asks, a second one within 3 s clears the explored rooms. */
    private void longPress() {
        long now = SystemClock.uptimeMillis();
        if (resetArmed != 0 && now - resetArmed <= RESET_WINDOW_MS) {
            resetArmed = 0;
            progress.clear();
            view.setMessage(null);
            view.invalidate();
        } else {
            resetArmed = now;
            view.setMessage("Long-press again to clear explored rooms (new game)");
        }
    }

    private static String readText(File f) {
        if (!f.isFile()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            return new String(Io.readAll(in), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
