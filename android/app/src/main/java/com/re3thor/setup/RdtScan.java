package com.re3thor.setup;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Doors and items from a room's (RDT) init script; a port of the companion's
 * tools/rdt_scan.py (opcode sizes and layouts after IntelOrca/biohazard-utils, MIT).
 * Results are maps and lists shaped like the Python's dicts, for MapExport.
 */
final class RdtScan {
    private static final int[] SIZES = {
        1, 2, 1, 2, 4, 2, 4, 4, 2, 1, 3, 1, 1, 6, 4, 2,
        4, 2, 4, 2, 4, 6, 2, 2, 6, 2, 4, 2, 1, 4, 4, 4,
        6, 4, 4, 1, 2, 4, 6, 1, 1, 8, 6, 2, 4, 4, 6, 2,
        6, 6, 6, 4, 10, 6, 3, 2, 2, 16, 16, 3, 1, 2, 2, 3,
        4, 3, 3, 6, 6, 4, 11, 3, 4, 1, 1, 1, 4, 4, 6, 1,
        2, 1, 2, 3, 4, 8, 8, 6, 6, 8, 2, 6, 2, 1, 3, 2,
        22, 32, 40, 20, 28, 10, 2, 22, 30, 14, 16, 2, 4, 4, 4, 2,
        16, 18, 22, 24, 5, 2, 3, 12, 6, 4, 2, 6, 1, 24, 2, 40,
        4, 8, 10, 1, 4, 2, 1, 1, 4, 2, 1, 1, 1, 1, 4, 2,
    };
    private static final int DOOR = 0x61, DOOR4P = 0x62, ITEM = 0x67, ITEM4P = 0x68;
    private static final int IF = 0x06, ELSE = 0x07, CK = 0x4c;
    /** Ops seen right after an `if`: its condition. Only ck can be checked from flag memory. */
    private static final Set<Integer> CONDITIONS = new HashSet<>(Arrays.asList(CK, 0x4e, 0x43, 0x1d, 0x35, 0x27, 0x6b, 0x6c, 0x36));

    /** An if/else block being read: where it ends, its ck conditions (null: not all ck), else? */
    private static final class Block {
        final int end; final List<Object> ck; final boolean isElse;
        Block(int end, List<Object> ck, boolean isElse) { this.end = end; this.ck = ck; this.isElse = isElse; }
    }

    static final class Result {
        final List<Map<String, Object>> doors = new ArrayList<>(), items = new ArrayList<>();
    }

    private RdtScan() {}

    static int offset(byte[] d, int i) { return Le.s32(d, 8 + 4 * i); }

    static Result scan(byte[] d) {
        int base = offset(d, 16);
        int first = Le.u16(d, base);
        int nproc = first / 2;
        int[] table = new int[nproc];
        for (int i = 0; i < nproc; i++) table[i] = Le.u16(d, base + 2 * i);
        List<Integer> procs = new ArrayList<>(new TreeSet<Integer>() {{ for (int t : table) add(t); }});
        Result res = new Result();
        List<Map<String, Object>> items = new ArrayList<>();
        Map<Integer, Set<Integer>> calls = new LinkedHashMap<>();
        for (int start : procs) calls.put(start, new HashSet<>());
        for (int pi = 0; pi < procs.size(); pi++) {
            int start = procs.get(pi);
            int pos = base + start;
            int end = pi + 1 < procs.size() ? base + procs.get(pi + 1) : d.length;
            List<Block> blocks = new ArrayList<>();
            Block closed = null, reading = null;
            boolean stop = false;
            while (pos < end && !stop) {
                int op = d[pos] & 0xFF;
                while (!blocks.isEmpty() && pos >= blocks.get(blocks.size() - 1).end) {
                    Block b = blocks.remove(blocks.size() - 1);
                    closed = !b.isElse ? b : null;
                }
                if (op == 0x01 && pi + 1 == procs.size()) break;   // evt_end of the last procedure
                int size = op < SIZES.length ? SIZES[op] : 0;
                if (size == 0) break;                               // unknown opcode
                for (int k = pos; k < pos + size - 1; k++)
                    if ((d[k] & 0xFF) == 0x19) calls.get(start).add(d[k + 1] & 0xFF);
                if (reading != null && CONDITIONS.contains(op)) {
                    if (op == CK && reading.ck != null) {
                        reading.ck.add(new ArrayList<Object>(Arrays.asList(d[pos + 1] & 0xFF, d[pos + 2] & 0xFF, d[pos + 3] & 0xFF)));
                    } else if (op != CK) {
                        reading = new Block(reading.end, null, false);
                        blocks.set(blocks.size() - 1, reading);
                    }
                } else {
                    reading = null;
                }
                if (op == IF) {
                    reading = new Block(pos + Le.u16(d, pos + 2), new ArrayList<>(), false);
                    blocks.add(reading);
                } else if (op == ELSE) {
                    List<Object> ck = closed != null && closed.end == pos ? closed.ck : null;
                    blocks.add(new Block(pos + Le.u16(d, pos + 2), ck, true));
                }
                List<Object> when = new ArrayList<>();
                for (Block b : blocks)
                    if (b.ck != null && !b.ck.isEmpty()) {
                        Map<String, Object> w = new LinkedHashMap<>();
                        w.put("ck", b.ck);
                        w.put("else", b.isElse);
                        when.add(w);
                    }
                if (op == DOOR) {
                    Map<String, Object> dr = new LinkedHashMap<>();
                    dr.put("id", Le.u8(d, pos + 1));
                    dr.put("x", Le.s16(d, pos + 6)); dr.put("z", Le.s16(d, pos + 8));
                    dr.put("w", Le.u16(d, pos + 10)); dr.put("d", Le.u16(d, pos + 12));
                    dr.put("stage", Le.u8(d, pos + 22)); dr.put("room", Le.u8(d, pos + 23));
                    dr.put("nx", Le.s16(d, pos + 14)); dr.put("nz", Le.s16(d, pos + 18));
                    dr.put("floor", Le.u8(d, pos + 4));
                    dr.put("lock", Le.u8(d, pos + 29)); dr.put("key", Le.u8(d, pos + 30));
                    dr.put("when", when);
                    res.doors.add(dr);
                } else if (op == DOOR4P) {
                    // the same door data as DOOR after the four corners (lock byte at script+37)
                    int[] xs = new int[4], zs = new int[4];
                    for (int c = 0; c < 4; c++) { xs[c] = Le.s16(d, pos + 6 + 4 * c); zs[c] = Le.s16(d, pos + 8 + 4 * c); }
                    Map<String, Object> dr = new LinkedHashMap<>();
                    dr.put("id", Le.u8(d, pos + 1));
                    dr.put("x", min(xs)); dr.put("z", min(zs));
                    dr.put("w", max(xs) - min(xs)); dr.put("d", max(zs) - min(zs));
                    dr.put("stage", Le.u8(d, pos + 30)); dr.put("room", Le.u8(d, pos + 31));
                    dr.put("nx", Le.s16(d, pos + 22)); dr.put("nz", Le.s16(d, pos + 26));
                    dr.put("floor", Le.u8(d, pos + 4));
                    dr.put("lock", Le.u8(d, pos + 37)); dr.put("key", Le.u8(d, pos + 38));
                    dr.put("quad", true);
                    dr.put("when", when);
                    res.doors.add(dr);
                } else if (op == ITEM) {
                    Map<String, Object> it = new LinkedHashMap<>();
                    it.put("id", Le.u8(d, pos + 1));
                    it.put("x", Le.s16(d, pos + 6)); it.put("z", Le.s16(d, pos + 8));
                    it.put("w", Le.s16(d, pos + 10)); it.put("d", Le.s16(d, pos + 12));
                    it.put("type", Le.u16(d, pos + 14)); it.put("amount", Le.u16(d, pos + 16));
                    it.put("flag", Le.u16(d, pos + 18));
                    it.put("proc", start);
                    it.put("when", when);
                    items.add(it);
                } else if (op == ITEM4P) {
                    int[] xs = new int[4], zs = new int[4];
                    for (int c = 0; c < 4; c++) { xs[c] = Le.s16(d, pos + 6 + 4 * c); zs[c] = Le.s16(d, pos + 8 + 4 * c); }
                    Map<String, Object> it = new LinkedHashMap<>();
                    it.put("id", Le.u8(d, pos + 1));
                    it.put("x", min(xs)); it.put("z", min(zs));
                    it.put("w", max(xs) - min(xs)); it.put("d", max(zs) - min(zs));
                    it.put("type", Le.u16(d, pos + 22)); it.put("amount", Le.u16(d, pos + 24));
                    it.put("flag", Le.u16(d, pos + 26));
                    it.put("quad", true);
                    it.put("proc", start);
                    it.put("when", when);
                    items.add(it);
                }
                pos += size;
            }
        }
        // Items in procedures nothing calls are never placed. Procedures 0 and 1 run on their own.
        Set<Integer> used = new HashSet<>();
        List<Integer> todo = new ArrayList<>(Arrays.asList(0, 1));
        while (!todo.isEmpty()) {
            int i = todo.remove(todo.size() - 1);
            if (i < table.length && !used.contains(table[i])) {
                used.add(table[i]);
                todo.addAll(calls.get(table[i]));
            }
        }
        for (Map<String, Object> it : items) if (used.contains((Integer) it.get("proc"))) res.items.add(it);
        return res;
    }

    private static int min(int[] v) { int m = v[0]; for (int x : v) m = Math.min(m, x); return m; }
    private static int max(int[] v) { int m = v[0]; for (int x : v) m = Math.max(m, x); return m; }
}
