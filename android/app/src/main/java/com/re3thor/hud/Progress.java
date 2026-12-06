package com.re3thor.hud;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the player has explored: rooms entered and floor cells walked on (per room).
 * Saved to the app's own storage. Cleared by itself when a new game starts (see newGame);
 * long-press the screen twice to clear it by hand.
 *
 * Each time the game saves, a copy is kept under the saved game's fingerprint (see
 * GameState.fingerprint); loading that save brings the copy back, so an older save shows
 * what had been explored when it was made.
 */
final class Progress {
    static final int CELL = 600;
    /** Copies kept for saves; the oldest go first. */
    private static final int MAX_COPIES = 200;

    final Set<String> visited = new HashSet<>();
    final Map<String, Set<Long>> trail = new HashMap<>();
    private final File file, copies;
    private boolean dirty;
    /** Items have been picked up in the game being tracked (the "#picked 1" line; files without it are older). */
    private boolean picked;

    Progress(File dir) {
        file = new File(dir, "progress.txt");
        copies = new File(dir, "saves");
        String text = read(file);
        if (text != null) parse(text);
    }

    /** Returns true if this changed anything. */
    synchronized boolean record(String room, int x, int z) {
        boolean changed = visited.add(room);
        long cell = ((long) Math.floorDiv(x, CELL) << 32) ^ (Math.floorDiv(z, CELL) & 0xFFFFFFFFL);
        changed |= trail.computeIfAbsent(room, k -> new HashSet<>()).add(cell);
        dirty |= changed;
        return changed;
    }

    /**
     * A new game starts with no item pickup flags set; a loaded save (nearly always) has some.
     * So when the game is in stage 1 with none set after items were picked up in the game being
     * tracked, it's a new game: clear. Returns true if it cleared.
     */
    synchronized boolean newGame(int pickups, int stage) {
        if (pickups < 0) return false;
        if (pickups > 0) {
            if (!picked) { picked = true; dirty = true; }
            return false;
        }
        if (!picked || stage != 0) return false;
        picked = false;
        clear();
        return true;
    }

    /** The game just saved, in the state with this fingerprint: keep a copy of the map. */
    synchronized void keepFor(String fingerprint) {
        if (fingerprint == null) return;
        copies.mkdirs();
        write(new File(copies, fingerprint + ".txt"), text());
        File[] all = copies.listFiles();
        if (all != null && all.length > MAX_COPIES) {
            Arrays.sort(all, Comparator.comparingLong(File::lastModified));
            for (int i = 0; i < all.length - MAX_COPIES; i++) all[i].delete();
        }
    }

    /** A save was loaded: bring back the map kept when it was made. False if there is none. */
    synchronized boolean restoreFor(String fingerprint) {
        if (fingerprint == null) return false;
        File f = new File(copies, fingerprint + ".txt");
        String text = read(f);
        if (text == null) return false;
        visited.clear();
        trail.clear();
        parse(text);
        f.setLastModified(System.currentTimeMillis());       // in use: keep it longest
        dirty = true;
        save();
        return true;
    }

    static int cellX(long c) { return (int) (c >> 32); }
    static int cellZ(long c) { return (int) c; }

    synchronized void clear() {
        visited.clear();
        trail.clear();
        dirty = true;
        save();
    }

    synchronized void save() {
        if (!dirty) return;
        if (write(file, text())) dirty = false;
    }

    private String text() {
        StringBuilder sb = new StringBuilder(picked ? "#picked 1\n" : "#picked 0\n");
        for (String r : visited) {
            sb.append(r);
            Set<Long> cells = trail.get(r);
            if (cells != null) for (long c : cells) sb.append(' ').append(cellX(c)).append(',').append(cellZ(c));
            sb.append('\n');
        }
        return sb.toString();
    }

    private void parse(String text) {
        try {
            picked = !text.startsWith("#") && text.trim().length() > 0;   // older file: a game in progress
            for (String line : text.split("\n")) {
                String[] parts = line.trim().split(" ");
                if (parts[0].isEmpty()) continue;
                if (parts[0].equals("#picked")) { picked = parts.length > 1 && parts[1].equals("1"); continue; }
                visited.add(parts[0]);
                Set<Long> cells = trail.computeIfAbsent(parts[0], k -> new HashSet<>());
                for (int i = 1; i < parts.length; i++) {
                    String[] xz = parts[i].split(",");
                    cells.add(((long) Integer.parseInt(xz[0]) << 32) ^ (Integer.parseInt(xz[1]) & 0xFFFFFFFFL));
                }
            }
        } catch (Exception ignored) { }
    }

    private static String read(File f) {
        if (!f.isFile()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            return new String(Io.readAll(in), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean write(File f, String text) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
