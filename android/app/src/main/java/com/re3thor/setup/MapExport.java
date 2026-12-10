package com.re3thor.setup;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * The tracker's map files, made from the user's own game files: mapdata.json (rooms, doors,
 * items; Rofs13.dat), gamemap.json (the game's own map, MAP_U.MAP in Rofs4.dat) and items/
 * (the item pictures, ITEMG.PIX in Rofs3.dat). A port of the companion's export_mapdata.py,
 * export_gamemap.py and export_items.py; pure Java, so `main` also runs on the PC to check
 * it against them. Room names (from evilresource.com, PC only) are not made here.
 */
public final class MapExport {
    private MapExport() {}

    /** Writes the three into outDir, reading Rofs3/4/13.dat from gameDir. */
    public static void exportAll(File gameDir, File outDir, Map<String, Object> keepNames) throws IOException {
        Map<String, Object> md = mapdata(readFile(new File(gameDir, "Rofs13.dat")), "Rofs13.dat");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rooms = (List<Map<String, Object>>) md.get("rooms");
        byte[] rofs4 = readFile(new File(gameDir, "Rofs4.dat"));
        Map<String, Object> gm = gamemap(rofs4, rooms);
        if (keepNames != null) gm.putAll(keepNames);
        Map<String, byte[]> pics = items(readFile(new File(gameDir, "Rofs3.dat")));
        pics.putAll(faces(rofs4));
        File itemDir = new File(outDir, "items");
        itemDir.mkdirs();
        for (Map.Entry<String, byte[]> e : pics.entrySet()) writeFile(new File(itemDir, e.getKey()), e.getValue());
        writeFile(new File(outDir, "mapdata.json"), Json.write(md).getBytes(StandardCharsets.UTF_8));
        writeFile(new File(outDir, "gamemap.json"), Json.write(gm).getBytes(StandardCharsets.UTF_8));
    }

    /** PC check: java ... MapExport <game folder> <out folder> */
    public static void main(String[] args) throws IOException {
        File out = new File(args[1]);
        out.mkdirs();
        exportAll(new File(args[0]), out, null);
        System.out.println("wrote " + out);
    }

    // ---------------------------------------------------------------- mapdata.json

    private static final int WALL_TYPE = 0x0F, CELL = 300, SNAP = 8;

    static Map<String, Object> mapdata(byte[] arc, String source) {
        Map<String, Map<String, Object>> rooms = new LinkedHashMap<>();
        for (Rofs.Entry e : Rofs.directory(arc)) {
            if (!e.name.toUpperCase().endsWith(".RDT")) continue;
            byte[] d = Rofs.readFile(arc, e.offset);
            RdtScan.Result sc = RdtScan.scan(d);
            String rid = e.name.substring(1, 4).toUpperCase();
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", rid);
            r.put("stage", Integer.parseInt(rid.substring(0, 1), 16) - 1);
            r.put("room", Integer.parseInt(rid.substring(1), 16));
            r.put("walls", walls(d));
            List<Object> doors = new ArrayList<>();
            for (Map<String, Object> dr : sc.doors) if (i(dr, "w") != 0) doors.add(doorEntry(dr));
            r.put("doors", doors);
            r.put("items", itemSpots(sc.items));
            rooms.put(rid, r);
        }
        // Floor shapes: seeded from the arrival points of every door that leads into the room.
        Map<String, List<int[]>> seeds = new LinkedHashMap<>();
        for (String k : rooms.keySet()) seeds.put(k, new ArrayList<>());
        for (Map<String, Object> r : rooms.values())
            for (Map<String, Object> dr : maps(r.get("doors"))) {
                List<Integer> a = ints(dr.get("arrive"));
                List<int[]> s = seeds.get((String) dr.get("target"));
                if (s != null) s.add(new int[]{a.get(0), a.get(1)});
            }
        for (Map.Entry<String, Map<String, Object>> e : rooms.entrySet()) {
            Map<String, Object> r = e.getValue();
            List<double[]> near = new ArrayList<>();
            for (Map<String, Object> dr : maps(r.get("doors"))) near.add(centre(ints(dr.get("rect"))));
            for (Map<String, Object> it : maps(r.get("items")))
                if ((Boolean) it.get("placed")) near.add(centre(ints(it.get("rect"))));
            r.put("floor", floorRects(lists(r.get("walls")), seeds.get(e.getKey()), near));
        }
        // Lay out each stage: BFS over doors inside the stage; each new component starts at 0,0.
        int comp = 0;
        for (String rid : new TreeMap<>(rooms).keySet()) {
            Map<String, Object> r = rooms.get(rid);
            if (r.containsKey("offset")) continue;
            r.put("offset", list(0, 0));
            r.put("group", comp);
            ArrayDeque<String> q = new ArrayDeque<>();
            q.add(rid);
            while (!q.isEmpty()) {
                Map<String, Object> cur = rooms.get(q.poll());
                List<Integer> o = ints(cur.get("offset"));
                for (Map<String, Object> dr : maps(cur.get("doors"))) {
                    Map<String, Object> t = rooms.get((String) dr.get("target"));
                    if (t == null || t.containsKey("offset") || i(t, "stage") != i(cur, "stage")) continue;
                    List<Integer> rc = ints(dr.get("rect")), ar = ints(dr.get("arrive"));
                    double cx = (rc.get(0) + rc.get(2)) / 2.0, cz = (rc.get(1) + rc.get(3)) / 2.0;
                    t.put("offset", list((int) Math.rint(o.get(0) + cx - ar.get(0)), (int) Math.rint(o.get(1) + cz - ar.get(1))));
                    t.put("group", comp);
                    q.add((String) t.get("id"));
                }
            }
            comp++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", 1);
        out.put("source", source);
        out.put("units", "room-local game units; z up");
        out.put("rooms", new ArrayList<Object>(new TreeMap<>(rooms).values()));
        return out;
    }

    private static List<Object> walls(byte[] d) {
        int base = RdtScan.offset(d, 6);
        int n = Le.s32(d, base);
        List<Object> out = new ArrayList<>();
        for (int k = 0; k < n - 1; k++) {
            int p = base + 16 + k * 16;
            int x1 = Le.s16(d, p), z1 = Le.s16(d, p + 2), x2 = Le.s16(d, p + 4), z2 = Le.s16(d, p + 6);
            int t2 = Le.u16(d, p + 10);
            if ((t2 >> 8) == WALL_TYPE)
                out.add(list(Math.min(x1, x2), Math.min(z1, z2), Math.max(x1, x2), Math.max(z1, z2)));
        }
        return out;
    }

    private static Map<String, Object> doorEntry(Map<String, Object> dr) {
        Map<String, Object> e = new LinkedHashMap<>();
        int x = i(dr, "x"), z = i(dr, "z");
        e.put("rect", list(x, z, x + i(dr, "w"), z + i(dr, "d")));
        e.put("target", roomId(i(dr, "stage"), i(dr, "room")));
        e.put("arrive", list(i(dr, "nx"), i(dr, "nz")));
        Object lock = dr.get("lock");
        if (lock != null && ((Integer) lock & 0x80) != 0) {
            e.put("lock", (Integer) lock & 0x3F);
            e.put("key", dr.get("key"));
        }
        if (!((List<?>) dr.get("when")).isEmpty()) e.put("when", dr.get("when"));
        return e;
    }

    private static List<Object> itemSpots(List<Map<String, Object>> items) {
        Map<Integer, Integer> spots = new LinkedHashMap<>();
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> it : items) {
            Map<String, Object> o = new LinkedHashMap<>();
            int x = i(it, "x"), z = i(it, "z"), flag = i(it, "flag");
            o.put("rect", list(x, z, x + i(it, "w"), z + i(it, "d")));
            o.put("flag", flag);
            o.put("type", it.get("type"));
            o.put("amount", it.get("amount"));
            o.put("placed", i(it, "w") != 0);
            if (!spots.containsKey(flag)) spots.put(flag, spots.size());
            o.put("spot", spots.get(flag));
            if (!((List<?>) it.get("when")).isEmpty()) o.put("when", it.get("when"));
            out.add(o);
        }
        return out;
    }

    static String roomId(int stage, int room) { return String.format("%X%02X", stage + 1, room); }

    /** Walkable floor as merged rectangles, flood-filled from seed points (see export_mapdata.py). */
    private static List<Object> floorRects(List<List<Integer>> walls, List<int[]> seeds, List<double[]> near) {
        List<Object> rects = new ArrayList<>();
        if (walls.isEmpty() || (seeds.isEmpty() && near.isEmpty())) return rects;
        List<List<Integer>> blocked = new ArrayList<>();
        for (List<Integer> w : walls) {
            boolean raised = false;
            for (int[] s : seeds)
                if (w.get(0) <= s[0] && s[0] <= w.get(2) && w.get(1) <= s[1] && s[1] <= w.get(3)) { raised = true; break; }
            if (!raised) blocked.add(w);
        }
        int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (List<Integer> w : walls) {
            x0 = Math.min(x0, w.get(0)); z0 = Math.min(z0, w.get(1));
            x1 = Math.max(x1, w.get(2)); z1 = Math.max(z1, w.get(3));
        }
        int W = Math.floorDiv(x1 - x0, CELL) + 1, H = Math.floorDiv(z1 - z0, CELL) + 1;
        boolean[] wall = new boolean[W * H];
        for (List<Integer> b : blocked) {
            int c0 = Math.max(0, -Math.floorDiv(-(b.get(0) - x0 - CELL / 2), CELL));
            int c1 = Math.min(W - 1, Math.floorDiv(b.get(2) - x0 - CELL / 2, CELL));
            int r0 = Math.max(0, -Math.floorDiv(-(b.get(1) - z0 - CELL / 2), CELL));
            int r1 = Math.min(H - 1, Math.floorDiv(b.get(3) - z0 - CELL / 2, CELL));
            for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) wall[r * W + c] = true;
        }
        boolean[] floor = new boolean[W * H];
        ArrayDeque<int[]> q = new ArrayDeque<>();
        for (int[] s : seeds) {
            int c = Math.floorDiv(s[0] - x0, CELL), r = Math.floorDiv(s[1] - z0, CELL);
            if (0 <= c && c < W && 0 <= r && r < H && !floor[r * W + c]) {
                floor[r * W + c] = true;
                q.add(new int[]{r, c});
            }
        }
        for (double[] p : near) {
            int c = (int) Math.floor((p[0] - x0) / CELL), r = (int) Math.floor((p[1] - z0) / CELL);
            int[] best = null;
            for (int dr = -SNAP; dr <= SNAP; dr++)
                for (int dc = -SNAP; dc <= SNAP; dc++) {
                    int nr = r + dr, nc = c + dc;
                    if (0 <= nr && nr < H && 0 <= nc && nc < W && !wall[nr * W + nc]) {
                        int dd = dr * dr + dc * dc;
                        if (best == null || dd < best[0]) best = new int[]{dd, nr, nc};
                    }
                }
            if (best != null && !floor[best[1] * W + best[2]]) {
                floor[best[1] * W + best[2]] = true;
                q.add(new int[]{best[1], best[2]});
            }
        }
        while (!q.isEmpty()) {
            int[] rc = q.poll();
            int[][] nb = {{rc[0] + 1, rc[1]}, {rc[0] - 1, rc[1]}, {rc[0], rc[1] + 1}, {rc[0], rc[1] - 1}};
            for (int[] n : nb)
                if (0 <= n[0] && n[0] < H && 0 <= n[1] && n[1] < W && !floor[n[0] * W + n[1]] && !wall[n[0] * W + n[1]]) {
                    floor[n[0] * W + n[1]] = true;
                    q.add(n);
                }
        }
        // merge: horizontal runs per row, then stack identical runs vertically
        Map<Long, Integer> open = new LinkedHashMap<>();       // run (start << 32 | end) -> first row
        for (int r = 0; r <= H; r++) {
            Set<Long> runs = new java.util.TreeSet<>();
            if (r < H) {
                int c = 0;
                while (c < W) {
                    if (floor[r * W + c]) {
                        int s = c;
                        while (c < W && floor[r * W + c]) c++;
                        runs.add((long) s << 32 | c);
                    } else c++;
                }
            }
            for (Long run : new ArrayList<>(open.keySet()))
                if (!runs.contains(run)) {
                    int rs = open.remove(run);
                    int a = (int) (run >> 32), b = (int) (long) run;
                    rects.add(list(x0 + a * CELL, z0 + rs * CELL, x0 + b * CELL, z0 + r * CELL));
                }
            for (Long run : runs) if (!open.containsKey(run)) open.put(run, r);
        }
        return rects;
    }

    // ---------------------------------------------------------------- gamemap.json

    private static final int SCALE = 461;                  // game units per map pixel
    private static final double MAX_DOOR_ERR = 6, DIRECT_DOOR_ERR = 4.5, MIN_FLOOR_FIT = 0.4;
    private static final int ROOM_ENTRIES = 0x29;
    /** gamemap.json's version: 2 added each room's floor ("level") in sets with several, 3 the
     *  fitted anchor of 200/700's street and its stray block left out. An
     *  older file is made again at the next start (SetupActivity.mapsReady). */
    public static final int GAMEMAP_VERSION = 3;
    /** Pieces at least this tall (sheet pixels) are the map's frame. A set with several floors
     *  in one picture (the police station's 1F and 2F) carries the frame in the first room of
     *  each floor, so a frame starts a new floor. */
    private static final int FRAME_HEIGHT = 150;

    private static boolean isFrame(Piece p) { return p.v1 - p.v0 >= FRAME_HEIGHT; }

    /** Each room entry's floor (0 the first), or null when the set has one floor. */
    private static int[] levels(List<List<Piece>> ents) {
        int n = Math.min(ents.size(), ROOM_ENTRIES), floors = 0;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            boolean frame = false;
            for (Piece p : ents.get(i)) frame |= isFrame(p);
            if (frame && ++floors > 1) for (int k = i; k < n; k++) out[k]++;
        }
        return floors < 2 ? null : out;
    }

    /** The map sheet: 4bpp, each pixel packs two 2-bit images (low: palettes 0-7, high: 8-15). */
    private static final class Sheet {
        final byte[] px; final int base, stride;
        Sheet(byte[] d, int s) {
            int t = s + Le.s32(d, s + 4 * 5);
            if (Le.s32(d, t) != 0x10 || Le.s32(d, t + 4) != 8) throw new IllegalStateException("map sheet is not a 4bpp TIM");
            int p = t + 8;
            p += Le.s32(d, p);                              // skip palettes
            int iw = Le.u16(d, p + 8);
            px = d; base = p + 12; stride = iw * 2;
        }
        int pix(int x, int y, boolean upper) {
            int v = ((px[base + y * stride + (x >> 1)] & 0xFF) >> (4 * (x & 1))) & 15;
            return upper ? v >> 2 : v & 3;
        }
    }

    /** One 12-byte piece of a map entry: <u8 u0, v0, u1, v1, s16 x, y, u16 flags, u16>. */
    private static final class Piece {
        final int u0, v0, u1, v1, x, y, fl;
        Piece(byte[] d, int p) {
            u0 = Le.u8(d, p); v0 = Le.u8(d, p + 1); u1 = Le.u8(d, p + 2); v1 = Le.u8(d, p + 3);
            x = Le.s16(d, p + 4); y = Le.s16(d, p + 6); fl = Le.u16(d, p + 8);
        }
    }

    private static List<List<Piece>> entries(byte[] d, int s) {
        int base = s + 0x24;
        int n = Le.s32(d, base);
        List<List<Piece>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int off = Le.s32(d, base + 4 + i * 8), a = Le.u16(d, base + 8 + i * 8), b = Le.u16(d, base + 10 + i * 8);
            List<Piece> ps = new ArrayList<>();
            for (int k = 0; k < a + b; k++) ps.add(new Piece(d, base + off + k * 12));
            out.add(ps);
        }
        return out;
    }

    private static Map<Integer, List<Integer>> anchors(byte[] d, int s) {
        int c1 = s + Le.s32(d, s + 4 * 3);
        int o = c1 + Le.s32(d, c1);
        Map<Integer, List<Integer>> out = new LinkedHashMap<>();
        for (int i = 0; ; i++, o += 8) {
            int mx = Le.u16(d, o), my = Le.u16(d, o + 2), wx = Le.s16(d, o + 4), wz = Le.s16(d, o + 6);
            if (mx == 0xFFFF) return out;
            if (mx != 0 || my != 0 || wx != 0 || wz != 0) out.put(i, list(mx, my, wx, wz));
        }
    }

    private static long key(int x, int y) { return (long) x << 32 | (y & 0xFFFFFFFFL); }
    private static int kx(long k) { return (int) (k >> 32); }
    private static int ky(long k) { return (int) k; }

    /** Pixels of an entry's pieces: (x, y) -> value, later pieces on top (insertion order kept). */
    private static Map<Long, Integer> paint(Sheet pix, List<Piece> items) {
        Map<Long, Integer> out = new LinkedHashMap<>();
        for (Piece p : items) {
            if ((p.fl & 4) != 0) continue;
            int uo = (p.fl & 0x200) != 0 ? 256 : 0;
            boolean up = (p.fl & 0x100) != 0;
            for (int yy = 0; yy < p.v1 - p.v0 + 1; yy++)
                for (int xx = 0; xx < p.u1 - p.u0 + 1; xx++) {
                    int v = pix.pix(uo + p.u0 + xx, p.v0 + yy, up);
                    if (v != 0) out.put(key(p.x + xx, p.y + yy), v);
                }
        }
        return out;
    }

    /** Merge a pixel set into rectangles [x, y, w, h, ...] (row runs, then stacked runs). */
    private static List<Object> rects(List<Long> points) {
        Map<Integer, List<Integer>> rows = new LinkedHashMap<>();
        for (long p : points) rows.computeIfAbsent(ky(p), k -> new ArrayList<>()).add(kx(p));
        Map<Long, List<Integer>> runs = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<Integer>> e : rows.entrySet()) {
            List<Integer> xs = e.getValue();
            xs.sort(null);
            int start = xs.get(0), prev = xs.get(0);
            for (int i = 1; i <= xs.size(); i++) {
                Integer x = i < xs.size() ? xs.get(i) : null;
                if (x == null || x != prev + 1) {
                    runs.computeIfAbsent(key(start, prev), k -> new ArrayList<>()).add(e.getKey());
                    if (x != null) start = x;
                }
                if (x != null) prev = x;
            }
        }
        List<Object> out = new ArrayList<>();
        for (Map.Entry<Long, List<Integer>> e : runs.entrySet()) {
            int a = kx(e.getKey()), b = ky(e.getKey());
            List<Integer> ys = e.getValue();
            ys.sort(null);
            int start = ys.get(0), prev = ys.get(0);
            for (int i = 1; i <= ys.size(); i++) {
                Integer y = i < ys.size() ? ys.get(i) : null;
                if (y == null || y != prev + 1) {
                    out.add(a); out.add(start); out.add(b - a + 1); out.add(prev - start + 1);
                    if (y != null) start = y;
                }
                if (y != null) prev = y;
            }
        }
        return out;
    }

    private static List<Long> withValue(Map<Long, Integer> px, int... values) {
        List<Long> out = new ArrayList<>();
        for (Map.Entry<Long, Integer> e : px.entrySet())
            for (int v : values) if (e.getValue() == v) { out.add(e.getKey()); break; }
        return out;
    }

    private static List<Object> doorIcons(Sheet pix, List<Piece> items) {
        List<Object> out = new ArrayList<>();
        for (Piece p : items) {
            if ((p.fl & 4) == 0 || p.v0 < 240) continue;
            int uo = (p.fl & 0x200) != 0 ? 256 : 0;
            boolean up = (p.fl & 0x100) != 0;
            List<Long> pts = new ArrayList<>();
            for (int yy = 0; yy < p.v1 - p.v0 + 1; yy++)
                for (int xx = 0; xx < p.u1 - p.u0 + 1; xx++)
                    if (pix.pix(uo + p.u0 + xx, p.v0 + yy, up) != 0) pts.add(key(p.x + xx, p.y + yy));
            if (!pts.isEmpty()) out.add(rects(pts));
        }
        return out;
    }

    private static List<Object> doors(List<Piece> items) {
        List<Object> out = new ArrayList<>();
        for (Piece p : items)
            if ((p.fl & 4) != 0 && p.v0 >= 240)
                out.add(list(p.x + Math.floorDiv(p.u1 - p.u0, 2), p.y + Math.floorDiv(p.v1 - p.v0, 2)));
        return out;
    }

    private static Map<String, Object> exportSet(byte[] d, int s, int index) {
        return exportSet(d, s, index, null);
    }

    /** drop: entry -> indices of its pieces left out (see strayPieces). */
    private static Map<String, Object> exportSet(byte[] d, int s, int index, Map<Integer, Set<Integer>> drop) {
        Sheet pix = new Sheet(d, s);
        List<List<Piece>> ents = entries(d, s);
        Map<Integer, List<Integer>> anc = anchors(d, s);
        Map<String, Object> rooms = new LinkedHashMap<>();
        Map<Long, Integer> backdrop = new LinkedHashMap<>();
        int[] lv = levels(ents);
        for (int i = 0; i < ents.size(); i++) {
            List<Piece> items = ents.get(i);
            Set<Integer> gone = drop != null ? drop.get(i) : null;
            if (gone != null) {
                List<Piece> keep = new ArrayList<>();
                for (int k = 0; k < items.size(); k++) if (!gone.contains(k)) keep.add(items.get(k));
                items = keep;
            }
            if (lv != null && i < ROOM_ENTRIES) {                // the frame isn't the room
                items = new ArrayList<>(items);
                items.removeIf(MapExport::isFrame);
            }
            Map<Long, Integer> px = paint(pix, items);
            if (i >= ROOM_ENTRIES) { backdrop.putAll(px); continue; }
            if (px.isEmpty() && !anc.containsKey(i)) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("anchor", anc.get(i));
            r.put("floor", rects(withValue(px, 2)));
            r.put("edge", rects(withValue(px, 1)));
            r.put("detail", rects(withValue(px, 3)));
            r.put("doors", doors(ents.get(i)));
            r.put("door_icons", doorIcons(pix, ents.get(i)));
            if (lv != null) r.put("level", lv[i]);
            rooms.put(String.format("%02X", i), r);
        }
        int bx0 = Integer.MAX_VALUE, by0 = Integer.MAX_VALUE, bx1 = Integer.MIN_VALUE, by1 = Integer.MIN_VALUE;
        List<int[]> allpx = new ArrayList<>();
        for (long k : backdrop.keySet()) allpx.add(new int[]{kx(k), ky(k)});
        for (Object o : rooms.values())
            for (String f : new String[]{"floor", "edge"}) {
                List<Integer> r = ints(((Map<?, ?>) o).get(f));
                for (int k = 0; k < r.size(); k += 4) allpx.add(new int[]{r.get(k), r.get(k + 1)});
            }
        for (int[] p : allpx) {
            bx0 = Math.min(bx0, p[0]); by0 = Math.min(by0, p[1]);
            bx1 = Math.max(bx1, p[0]); by1 = Math.max(by1, p[1]);
        }
        Map<String, Object> set = new LinkedHashMap<>();
        set.put("set", index);
        set.put("scale", SCALE);
        set.put("bounds", list(bx0, by0, bx1 + 1, by1 + 1));
        set.put("backdrop", rects(withValue(backdrop, 1, 2)));
        set.put("rooms", rooms);
        return set;
    }

    private static double[] toMap(List<Integer> anchor, double x, double z) {
        return new double[]{anchor.get(0) + (x - anchor.get(2)) / SCALE, anchor.get(1) - (z - anchor.get(3)) / SCALE};
    }

    private static double nearestIcon(Map<String, Object> entry, double px, double py) {
        double best = Double.MAX_VALUE;
        for (List<Integer> ic : lists(entry.get("doors"))) best = Math.min(best, Math.hypot(px - ic.get(0), py - ic.get(1)));
        return best;
    }

    private static int doorHits(Map<String, Object> room, Map<String, Object> entry) {
        List<Integer> a = ints(entry.get("anchor"));
        if (a == null || lists(entry.get("doors")).isEmpty()) return 0;
        int n = 0;
        for (Map<String, Object> dr : maps(room.get("doors"))) {
            double[] c = centre(ints(dr.get("rect")));
            double[] p = toMap(a, c[0], c[1]);
            if (nearestIcon(entry, p[0], p[1]) < MAX_DOOR_ERR) n++;
        }
        return n;
    }

    private static Double floorFit(Map<String, Object> room, Map<String, Object> entry) {
        List<Integer> rs = new ArrayList<>();
        rs.addAll(ints(entry.get("floor"))); rs.addAll(ints(entry.get("edge"))); rs.addAll(ints(entry.get("detail")));
        List<Integer> a = ints(entry.get("anchor"));
        List<List<Integer>> fl = lists(room.get("floor"));
        if (a == null || rs.isEmpty() || fl == null || fl.isEmpty()) return null;
        int n = 0, hit = 0;
        double[] fs = {0.25, 0.5, 0.75};
        for (List<Integer> f : fl)
            for (double fx : fs)
                for (double fz : fs) {
                    double[] p = toMap(a, f.get(0) + (f.get(2) - f.get(0)) * fx, f.get(1) + (f.get(3) - f.get(1)) * fz);
                    n++;
                    for (int k = 0; k < rs.size(); k += 4)
                        if (rs.get(k) - 1.5 <= p[0] && p[0] <= rs.get(k) + rs.get(k + 2) + 1.5
                                && rs.get(k + 1) - 1.5 <= p[1] && p[1] <= rs.get(k + 1) + rs.get(k + 3) + 1.5) { hit++; break; }
                }
        return (double) hit / n;
    }

    private static Double doorError(Map<String, Object> room, Map<String, Object> entry) {
        List<Integer> a = ints(entry.get("anchor"));
        List<Map<String, Object>> doors = maps(room.get("doors"));
        if (a == null || lists(entry.get("doors")).isEmpty() || doors.isEmpty()) return null;
        double sum = 0;
        for (Map<String, Object> dr : doors) {
            List<Integer> rc = ints(dr.get("rect"));
            double x = (rc.get(0) + rc.get(2)) / 2.0, z = (rc.get(1) + rc.get(3)) / 2.0;
            double px = a.get(0) + (x - a.get(2)) / SCALE, py = a.get(1) - (z - a.get(3)) / SCALE;
            sum += nearestIcon(entry, px, py);
        }
        return sum / doors.size();
    }

    /** An anchor for an entry the game gives none (200/700's street), from the room's own doors:
     *  the shift that puts the most doors on the entry's door icons (at least two), averaged
     *  over those doors; null if no shift does. As export_gamemap.py's fit_anchor. */
    private static List<Integer> fitAnchor(Map<String, Object> room, Map<String, Object> entry) {
        List<List<Integer>> icons = lists(entry.get("doors"));
        List<Map<String, Object>> drs = maps(room.get("doors"));
        if (icons.isEmpty() || drs.isEmpty()) return null;
        List<double[]> pts = new ArrayList<>();
        for (Map<String, Object> dr : drs) {
            List<Integer> rc = ints(dr.get("rect"));
            pts.add(new double[]{(rc.get(0) + rc.get(2)) / 2.0 / SCALE, -((rc.get(1) + rc.get(3)) / 2.0) / SCALE});
        }
        int bestN = -1;
        double bestErr = 0;
        List<double[]> best = null;                          // {px, py, icon x, icon y}
        for (double[] q : pts)
            for (List<Integer> ic : icons) {
                double tx = ic.get(0) - q[0], ty = ic.get(1) - q[1], err = 0;
                List<double[]> pairs = new ArrayList<>();
                for (double[] r : pts) {
                    double e = Double.MAX_VALUE;
                    List<Integer> near = null;
                    for (List<Integer> j : icons) {
                        double v = Math.hypot(r[0] + tx - j.get(0), r[1] + ty - j.get(1));
                        if (v < e) { e = v; near = j; }
                    }
                    if (e < MAX_DOOR_ERR) { pairs.add(new double[]{r[0], r[1], near.get(0), near.get(1)}); err += e; }
                }
                if (pairs.size() > bestN || (pairs.size() == bestN && err < bestErr)) {
                    bestN = pairs.size(); bestErr = err; best = pairs;
                }
            }
        if (bestN < 2) return null;
        double tx = 0, ty = 0;
        for (double[] pr : best) { tx += pr[2] - pr[0]; ty += pr[3] - pr[1]; }
        tx /= best.size(); ty /= best.size();
        int mx = (int) Math.rint(tx), my = (int) Math.rint(ty);  // map pixel (mx, my) is world (wx, wz)
        return list(mx, my, (int) Math.rint((mx - tx) * SCALE), (int) Math.rint((ty - my) * SCALE));
    }

    /** A piece this big (sheet pixels) that no linked room's floor reaches is left out. */
    private static final int STRAY_AREA = 1500;

    /** Indices of an entry's big pieces none of its rooms' floors reach (room 200's entry also
     *  holds a 284x102 block far from the street). floors: the linked rooms' floor rectangles. */
    private static Set<Integer> strayPieces(byte[] d, int s, Map<String, Object> entry, int idx, List<List<Integer>> floors) {
        Set<Integer> out = new java.util.TreeSet<>();
        List<Integer> a = ints(entry.get("anchor"));
        if (a == null || floors.isEmpty()) return out;
        double[] fs = {0.1, 0.3, 0.5, 0.7, 0.9};
        List<double[]> pts = new ArrayList<>();
        for (List<Integer> f : floors)
            for (double fx : fs)
                for (double fz : fs)
                    pts.add(toMap(a, f.get(0) + (f.get(2) - f.get(0)) * fx, f.get(1) + (f.get(3) - f.get(1)) * fz));
        List<Piece> items = entries(d, s).get(idx);
        for (int k = 0; k < items.size(); k++) {
            Piece p = items.get(k);
            int w = p.u1 - p.u0 + 1, h = p.v1 - p.v0 + 1;
            if ((p.fl & 4) != 0 || w * h < STRAY_AREA) continue;
            boolean hit = false;
            for (double[] q : pts)
                if (p.x - 2 <= q[0] && q[0] <= p.x + w + 2 && p.y - 2 <= q[1] && q[1] <= p.y + h + 2) { hit = true; break; }
            if (!hit) out.add(k);
        }
        return out;
    }

    /** Lexicographic compare of (a0, a1) against (b0, b1). */
    private static boolean less(double a0, double a1, double b0, double b1) {
        return a0 < b0 || (a0 == b0 && a1 < b1);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> gamemap(byte[] arc, List<Map<String, Object>> roomList) {
        byte[] d = Rofs.read(arc, "MAP_U.MAP");
        if (d == null) throw new IllegalStateException("no MAP_U.MAP");
        Map<String, Map<String, Object>> rdt = new LinkedHashMap<>();
        for (Map<String, Object> r : roomList) rdt.put((String) r.get("id"), r);
        List<Map<String, Object>> sets = new ArrayList<>();
        List<Integer> offs = new ArrayList<>();
        for (int o = 0; o < d.length - 8; o += 0x800)
            if (Le.s32(d, o) == 4 && Le.s32(d, o + 4) == 0x24) { sets.add(exportSet(d, o, offs.size())); offs.add(o); }
        // score every set against every stage and index shift, then link each room
        Map<List<Integer>, Double> score = new LinkedHashMap<>();
        for (Map<String, Object> st : sets) {
            Map<String, Object> entries = (Map<String, Object>) st.get("rooms");
            for (int stage = 1; stage < 8; stage++)
                for (int shift = -0x20; shift < 0x30; shift++) {
                    List<Double> errs = new ArrayList<>();
                    for (Map.Entry<String, Object> e : entries.entrySet()) {
                        String rid = String.format("%X%02X", stage, Integer.parseInt(e.getKey(), 16) + shift);
                        Map<String, Object> room = rdt.get(rid);
                        if (room != null) {
                            Double v = doorError(room, (Map<String, Object>) e.getValue());
                            if (v != null) errs.add(v);
                        }
                    }
                    int good = 0;
                    for (double v : errs) if (v < MAX_DOOR_ERR) good++;
                    if (good >= 3 && (double) good / errs.size() >= 0.6)
                        score.put(list(i(st, "set"), stage, shift), (double) good / errs.size());
                }
        }
        Map<String, List<Object>> links = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> re : rdt.entrySet()) {
            String rid = re.getKey();
            int stage = Integer.parseInt(rid.substring(0, 1), 16), num = Integer.parseInt(rid.substring(1), 16);
            double[] bestKey = null;
            List<Object> best = null;
            for (Map.Entry<List<Integer>, Double> sc : score.entrySet()) {
                int k = sc.getKey().get(0), stg = sc.getKey().get(1), shift = sc.getKey().get(2);
                if (stg != stage) continue;
                String idx = String.format("%02X", num - shift);
                Map<String, Object> e = (Map<String, Object>) ((Map<String, Object>) sets.get(k).get("rooms")).get(idx);
                if (e == null) continue;
                Double err = doorError(re.getValue(), e);
                if (err != null && err >= MAX_DOOR_ERR) continue;
                double[] key = {err != null ? err : MAX_DOOR_ERR, -sc.getValue()};
                if (bestKey == null || less(key[0], key[1], bestKey[0], bestKey[1])) { bestKey = key; best = list(k, idx); }
            }
            if (best != null) links.put(rid, best);
        }
        // alternate versions of a room (same stage, same layout spot) share its map entry
        Map<List<Object>, String> spot = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> re : rdt.entrySet()) {
            Map<String, Object> room = re.getValue();
            if (links.containsKey(re.getKey()) && !lists(room.get("floor")).isEmpty())
                spot.putIfAbsent(list(room.get("stage"), room.get("offset"), room.get("floor")), re.getKey());
        }
        for (Map.Entry<String, Map<String, Object>> re : rdt.entrySet()) {
            Map<String, Object> room = re.getValue();
            String twin = spot.get(list(room.get("stage"), room.get("offset"), room.get("floor")));
            if (!links.containsKey(re.getKey()) && twin != null) links.put(re.getKey(), links.get(twin));
        }
        // rooms still unplaced: try every entry (two doors on icons, or one on a set that fits the stage)
        Map<Integer, Set<Integer>> family = new LinkedHashMap<>();
        for (List<Integer> k : score.keySet()) family.computeIfAbsent(k.get(1), x -> new HashSet<>()).add(k.get(0));
        for (Map.Entry<String, Map<String, Object>> re : rdt.entrySet()) {
            String rid = re.getKey();
            if (links.containsKey(rid)) continue;
            int stage = Integer.parseInt(rid.substring(0, 1), 16);
            Set<Integer> fam = family.getOrDefault(stage, new HashSet<>());
            double[] bestKey = null;
            List<Object> best = null;
            for (Map<String, Object> st : sets)
                for (Map.Entry<String, Object> e : ((Map<String, Object>) st.get("rooms")).entrySet()) {
                    Double err = doorError(re.getValue(), (Map<String, Object>) e.getValue());
                    if (err == null || err >= DIRECT_DOOR_ERR) continue;
                    if (maps(re.getValue().get("doors")).size() < 2 && !fam.contains(i(st, "set"))) continue;
                    double[] key = {fam.contains(i(st, "set")) ? 0 : 1, err};
                    if (bestKey == null || less(key[0], key[1], bestKey[0], bestKey[1])) { bestKey = key; best = list(i(st, "set"), e.getKey()); }
                }
            if (best != null) links.put(rid, best);
        }
        // a room with the same floor and walls as a placed room shares its entry and position
        Map<List<Object>, String> shape = new LinkedHashMap<>();
        for (String rid : new TreeMap<>(rdt).keySet()) {
            Map<String, Object> room = rdt.get(rid);
            if (links.containsKey(rid) && !lists(room.get("floor")).isEmpty())
                shape.putIfAbsent(list(room.get("floor"), room.get("walls")), rid);
        }
        for (Map.Entry<String, Map<String, Object>> re : rdt.entrySet()) {
            Map<String, Object> room = re.getValue();
            if (lists(room.get("floor")).isEmpty()) continue;
            String twin = shape.get(list(room.get("floor"), room.get("walls")));
            if (!links.containsKey(re.getKey()) && twin != null) links.put(re.getKey(), links.get(twin));
        }
        // last resort: the entry with the room's own number in a set that fits its stage
        List<Map.Entry<List<Integer>, Double>> byScore = new ArrayList<>(score.entrySet());
        byScore.sort((p, q) -> Double.compare(q.getValue(), p.getValue()));   // stable
        for (Map.Entry<String, Map<String, Object>> re : rdt.entrySet()) {
            String rid = re.getKey();
            if (links.containsKey(rid)) continue;
            int stage = Integer.parseInt(rid.substring(0, 1), 16), num = Integer.parseInt(rid.substring(1), 16);
            for (Map.Entry<List<Integer>, Double> sc : byScore) {
                int k = sc.getKey().get(0), stg = sc.getKey().get(1), shift = sc.getKey().get(2);
                String idx = String.format("%02X", num - shift);
                Map<String, Object> entries = (Map<String, Object>) sets.get(k).get("rooms");
                if (stg == stage && entries.containsKey(idx) && k != 7 && k != 8) {
                    Map<String, Object> e = (Map<String, Object>) entries.get(idx);
                    Double fit = floorFit(re.getValue(), e);
                    boolean placed = e.get("anchor") != null
                            && (doorHits(re.getValue(), e) > 0 || (fit != null && fit >= MIN_FLOOR_FIT));
                    links.put(rid, placed ? list(k, idx) : list(k, idx, 0));
                    break;
                }
            }
        }
        // an entry the game gives no anchor (200/700's street): fit one from a linked room's doors
        for (String rid : new java.util.TreeSet<>(links.keySet())) {
            List<Object> l = links.get(rid);
            Map<String, Object> e = (Map<String, Object>) ((Map<String, Object>) sets.get((Integer) l.get(0)).get("rooms")).get((String) l.get(1));
            if (e.get("anchor") == null) e.put("anchor", fitAnchor(rdt.get(rid), e));
        }
        // big pieces no linked room's floor reaches are not those rooms: draw the entries without
        Map<String, List<List<Integer>>> floors = new java.util.TreeMap<>();
        for (Map.Entry<String, List<Object>> le : links.entrySet()) {
            List<Object> l = le.getValue();
            List<List<Integer>> fl = lists(rdt.get(le.getKey()).get("floor"));
            List<List<Integer>> acc = floors.computeIfAbsent(String.format("%d:%s", (Integer) l.get(0), l.get(1)), x -> new ArrayList<>());
            if (fl != null) acc.addAll(fl);
        }
        Map<Integer, Map<Integer, Set<Integer>>> drops = new java.util.TreeMap<>();
        for (Map.Entry<String, List<List<Integer>>> fe : floors.entrySet()) {
            int k = Integer.parseInt(fe.getKey().substring(0, fe.getKey().indexOf(':')));
            String idx = fe.getKey().substring(fe.getKey().indexOf(':') + 1);
            Map<String, Object> e = (Map<String, Object>) ((Map<String, Object>) sets.get(k).get("rooms")).get(idx);
            Set<Integer> stray = strayPieces(d, offs.get(k), e, Integer.parseInt(idx, 16), fe.getValue());
            if (!stray.isEmpty()) drops.computeIfAbsent(k, x -> new LinkedHashMap<>()).put(Integer.parseInt(idx, 16), stray);
        }
        for (Map.Entry<Integer, Map<Integer, Set<Integer>>> de : drops.entrySet()) {
            int k = de.getKey();
            Map<String, Object> fresh = exportSet(d, offs.get(k), k, de.getValue());
            Map<String, Object> old = (Map<String, Object>) sets.get(k).get("rooms");
            Map<String, Object> rooms = (Map<String, Object>) fresh.get("rooms");
            for (Map.Entry<String, Object> re : rooms.entrySet())
                if (old.containsKey(re.getKey()))
                    ((Map<String, Object>) re.getValue()).put("anchor", ((Map<String, Object>) old.get(re.getKey())).get("anchor"));
            sets.set(k, fresh);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", GAMEMAP_VERSION);
        out.put("source", "MAP_U.MAP");
        out.put("sets", sets);
        out.put("links", links);
        return out;
    }

    // ---------------------------------------------------------------- items/

    /** The faces on the status screen's picture (STMAIN0U.TIM in Rofs4.dat, an 8-bit TIM with
     *  four colour tables, the faces in the third): Jill's and Carlos's, under their names in its
     *  bottom-left corner -> "face_jill.png", "face_carlos.png". */
    public static Map<String, byte[]> faces(byte[] rofs4) throws IOException {
        byte[] d = Rofs.read(rofs4, "STMAIN0U.TIM");
        if (d == null || Le.s32(d, 0) != 0x10 || Le.s32(d, 4) != 9) throw new IllegalStateException("no STMAIN0U.TIM");
        int q = 8;
        int size = Le.s32(d, q), cw = Le.u16(d, q + 8), ch = Le.u16(d, q + 10);
        if (cw * ch < 3 * 256) throw new IllegalStateException("STMAIN0U.TIM: " + cw * ch + " colours");
        int pal = q + 12 + 2 * 2 * 256;                         // the third table
        q += size;
        int w = Le.u16(d, q + 8) * 2, px = q + 12;
        int[][] cells = { { 0, 201, 40, 46 }, { 42, 201, 38, 46 } };
        String[] names = { "face_jill.png", "face_carlos.png" };
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (int k = 0; k < cells.length; k++) {
            int x0 = cells[k][0], y0 = cells[k][1], cw2 = cells[k][2], ch2 = cells[k][3];
            byte[] rgba = new byte[cw2 * ch2 * 4];
            for (int y = 0; y < ch2; y++)
                for (int x = 0; x < cw2; x++) {
                    int c = Le.u16(d, pal + 2 * (d[px + (y0 + y) * w + x0 + x] & 0xFF)), o = (y * cw2 + x) * 4;
                    rgba[o] = (byte) ((c & 31) * 255 / 31);
                    rgba[o + 1] = (byte) ((c >> 5 & 31) * 255 / 31);
                    rgba[o + 2] = (byte) ((c >> 10 & 31) * 255 / 31);
                    rgba[o + 3] = (byte) 255;
                }
            out.put(names[k], png(cw2, ch2, rgba));
        }
        return out;
    }

    /** Writes the faces into items/ if they aren't there (set-ups from before they were
     *  exported get them the first time the tracker opens). */
    public static void exportFaces(File gameDir, File itemDir) throws IOException {
        if (new File(itemDir, "face_jill.png").isFile()) return;
        itemDir.mkdirs();
        for (Map.Entry<String, byte[]> e : faces(readFile(new File(gameDir, "Rofs4.dat"))).entrySet())
            writeFile(new File(itemDir, e.getKey()), e.getValue());
    }

    private static final int FRAME = 2;

    /** ITEMG.PIX: one 8-bit TIM per item every 0x800 bytes, in item-id order -> "<id>.png". */
    static Map<String, byte[]> items(byte[] arc) throws IOException {
        byte[] d = Rofs.read(arc, "ITEMG.PIX");
        if (d == null) throw new IllegalStateException("no ITEMG.PIX");
        Map<String, byte[]> out = new LinkedHashMap<>();
        int item = 0;
        for (int p = 0; p < d.length - 8; p += 0x800) {
            if (Le.s32(d, p) != 0x10 || Le.s32(d, p + 4) != 9) continue;
            int q = p + 8;
            int size = Le.s32(d, q), cw = Le.u16(d, q + 8), ch = Le.u16(d, q + 10);
            int[] pal = new int[cw * ch];
            for (int k = 0; k < pal.length; k++) pal[k] = Le.u16(d, q + 12 + 2 * k);
            q += size;
            int w = Le.u16(d, q + 8) * 2, h = Le.u16(d, q + 10);
            int px = q + 12;
            int bg = d[px + FRAME * w + FRAME] & 0xFF;
            int ow = w - 2 * FRAME, oh = h - 2 * FRAME;
            byte[] rgba = new byte[ow * oh * 4];
            for (int y = 0; y < oh; y++)
                for (int x = 0; x < ow; x++) {
                    int i = d[px + (y + FRAME) * w + x + FRAME] & 0xFF, o = (y * ow + x) * 4;
                    if (i == bg) continue;                     // transparent
                    int c = pal[i];
                    rgba[o] = (byte) ((c & 31) * 255 / 31);
                    rgba[o + 1] = (byte) ((c >> 5 & 31) * 255 / 31);
                    rgba[o + 2] = (byte) ((c >> 10 & 31) * 255 / 31);
                    rgba[o + 3] = (byte) 255;
                }
            out.put(String.format("%02x.png", item++), png(ow, oh, rgba));
        }
        return out;
    }

    private static byte[] png(int w, int h, byte[] rgba) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DeflaterOutputStream z = new DeflaterOutputStream(raw, new Deflater(9))) {
            for (int y = 0; y < h; y++) {
                z.write(0);
                z.write(rgba, y * w * 4, w * 4);
            }
        }
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
        byte[] ihdr = new byte[13];
        be(ihdr, 0, w); be(ihdr, 4, h);
        ihdr[8] = 8; ihdr[9] = 6;
        chunk(f, "IHDR", ihdr);
        chunk(f, "IDAT", raw.toByteArray());
        chunk(f, "IEND", new byte[0]);
        return f.toByteArray();
    }

    private static void chunk(OutputStream f, String type, byte[] b) throws IOException {
        byte[] len = new byte[4], crc = new byte[4];
        be(len, 0, b.length);
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 c = new CRC32();
        c.update(t);
        c.update(b);
        be(crc, 0, (int) c.getValue());
        f.write(len); f.write(t); f.write(b); f.write(crc);
    }

    private static void be(byte[] a, int p, int v) {
        a[p] = (byte) (v >>> 24); a[p + 1] = (byte) (v >>> 16); a[p + 2] = (byte) (v >>> 8); a[p + 3] = (byte) v;
    }

    // ---------------------------------------------------------------- helpers

    static byte[] readFile(File f) throws IOException { return Files.readAllBytes(f.toPath()); }

    private static void writeFile(File f, byte[] b) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new IOException("can't write " + f);
        }
    }

    @SafeVarargs
    private static <T> List<T> list(T... v) { return new ArrayList<>(Arrays.asList(v)); }

    private static int i(Map<String, Object> m, String k) { return (Integer) m.get(k); }

    @SuppressWarnings("unchecked")
    private static List<Integer> ints(Object o) { return (List<Integer>) o; }

    @SuppressWarnings("unchecked")
    private static List<List<Integer>> lists(Object o) { return (List<List<Integer>>) o; }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object o) { return (List<Map<String, Object>>) o; }

    private static double[] centre(List<Integer> rc) {
        return new double[]{(rc.get(0) + rc.get(2)) / 2.0, (rc.get(1) + rc.get(3)) / 2.0};
    }
}
