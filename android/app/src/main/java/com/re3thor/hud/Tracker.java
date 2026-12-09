package com.re3thor.hud;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The tracker itself, apart from where it is shown: it reads the game's state from memory,
 * records the rooms explored (Progress) and feeds the views that show it, the bottom screen's
 * (HudPresentation) and the mini-map over the game (MiniMap). One per game, so the two never
 * keep two records.
 *
 * Map files come from the game folder (the app's external files folder, next to bio3.ini):
 * mapdata.json, gamemap.json and items/. Explored rooms clear by themselves when a new game
 * starts (Progress); long-press the map twice to clear them by hand. Each save the game writes
 * gets a copy of the map, and loading it brings that copy back (Progress.keepFor / restoreFor).
 */
public final class Tracker {
    private static final long POLL_MS = 66, AUTOSAVE_MS = 10_000, RESET_WINDOW_MS = 3_000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final File gameDir;
    final Progress progress;
    private final List<HudView> views = new ArrayList<>();
    private MapData map;
    private GameMap gameMap;
    private String message;
    private boolean running;
    private long lastSave, resetArmed;
    private long saveStamp;
    /** The fingerprint last looked up, and the one a copy was last kept or brought back for. */
    private String lastFp, settledFp;
    /** The last state seen in play (the game saves from its typewriter screen). */
    private GameState lastPlay;

    public Tracker(Context c, File gameDir) {
        this.gameDir = gameDir;
        progress = new Progress(c.getFilesDir());
        saveStamp = saveStamp();                            // saves made before now aren't ours
        loadMaps();
    }

    File gameDir() { return gameDir; }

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
                            for (HudView v : views) v.invalidate();
                        }
                    }
                    if (progress.newGame(s.pickups, s.stage)) for (HudView v : views) v.invalidate();
                    progress.record(s.roomId(), s.x, s.z);
                    lastPlay = s;
                }
                long stamp = saveStamp();
                if (stamp != saveStamp && lastPlay != null) {
                    settledFp = lastPlay.fingerprint();
                    progress.keepFor(settledFp);
                }
                saveStamp = stamp;
                for (HudView v : views) {
                    v.setConnected(s.game);
                    v.setState(s);
                    if (!v.hasHeartbeat()) v.setHeartbeat(NativeState.readHeartbeat());
                }
            } else {
                for (HudView v : views) v.setConnected(false);
            }
            long now = SystemClock.uptimeMillis();
            if (now - lastSave > AUTOSAVE_MS) { progress.save(); lastSave = now; }
            if (resetArmed != 0 && now - resetArmed > RESET_WINDOW_MS) { resetArmed = 0; say(null); }
            ui.postDelayed(this, POLL_MS);
        }
    };

    public void start() {
        if (running) return;
        running = true;
        ui.post(poll);
    }

    public void stop() {
        ui.removeCallbacks(poll);
        running = false;
        progress.save();
    }

    /** A view to feed: it gets the maps now and the game's state from the next poll on. */
    void attach(HudView v) {
        views.add(v);
        v.setMap(map);
        v.setGameMap(gameMap);
        v.setMessage(message);
    }

    void detach(HudView v) { views.remove(v); }

    private void say(String msg) {
        message = msg;
        for (HudView v : views) v.setMessage(msg);
    }

    private void loadMaps() {
        String md = readText(new File(gameDir, "mapdata.json"));
        String gm = readText(new File(gameDir, "gamemap.json"));
        try {
            map = md != null ? MapData.parse(md) : null;
            if (md == null) message = "Copy mapdata.json and gamemap.json to the game folder";
        } catch (Exception e) {
            map = null;
            message = "mapdata.json couldn't be read";
        }
        try {
            gameMap = gm != null ? GameMap.parse(gm) : null;
        } catch (Exception e) {
            gameMap = null;
        }
    }

    /** First long-press asks, a second one within 3 s clears the explored rooms. */
    void longPress() {
        long now = SystemClock.uptimeMillis();
        if (resetArmed != 0 && now - resetArmed <= RESET_WINDOW_MS) {
            resetArmed = 0;
            progress.clear();
            say(null);
            for (HudView v : views) v.invalidate();
        } else {
            resetArmed = now;
            say("Long-press again to clear explored rooms (new game)");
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
