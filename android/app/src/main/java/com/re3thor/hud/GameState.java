package com.re3thor.hud;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** One update from re3hud (see helper/re3hud.c for the JSON it sends). */
final class GameState {
    boolean game;
    int stage, room, camera, mode, hp, facing;
    int x, y, z;
    int[][] slots = new int[0][];
    /** Equipped inventory slot and item id, or -1 when re3hud didn't send them. */
    int equipSlot = -1, equipId = -1;
    /** Player flags at 0xA5CCC6 (0x200 = poison), or -1 when re3hud didn't send them. */
    long pflags = -1;
    /** The attract demo is playing (nothing it does is the player's). */
    boolean demo;
    /** Item pickup flags set, or -1 when not sent; 0 at the start of a new game. */
    int pickups = -1;
    byte[] itemFlags = new byte[0];
    /** The last tracker action the game carried out: its number and outcome (ACT_*). */
    int actSeq = -1, actResult;
    /** For ACT_CHOOSE: the two items the game could make (normal, enhanced rounds). */
    int actOption1, actOption2;
    static final int ACT_DONE = 1, ACT_BAD = 2, ACT_BUSY = 3, ACT_NONEED = 4, ACT_FULL = 5, ACT_MENU = 6,
            ACT_LOADED = 7, ACT_NOMIX = 8, ACT_CHOOSE = 9, ACT_MINES = 10;
    /** Script flag groups re3hud sends (0, 3, 4, 7, 48), raw bytes. */
    final Map<Integer, byte[]> flags = new HashMap<>();

    static GameState parse(String line) throws JSONException {
        JSONObject o = new JSONObject(line);
        GameState s = new GameState();
        s.game = o.optBoolean("game", o.has("hp"));
        if (!s.game) return s;
        s.stage = o.getInt("stage");
        s.room = o.getInt("room");
        s.camera = o.getInt("camera");
        s.mode = o.getInt("mode");
        s.hp = o.getInt("hp");
        s.facing = o.getInt("facing");
        JSONArray p = o.getJSONArray("pos");
        s.x = p.getInt(0);
        s.y = p.getInt(1);
        s.z = p.getInt(2);
        s.pflags = o.optLong("pflags", -1);
        s.demo = o.optBoolean("demo", false);
        s.pickups = o.optInt("pickups", -1);
        JSONArray act = o.optJSONArray("act");
        if (act != null) {
            s.actSeq = act.getInt(0);
            s.actResult = act.getInt(1);
            s.actOption1 = act.optInt(2);
            s.actOption2 = act.optInt(3);
        }
        JSONArray eq = o.optJSONArray("equip");
        if (eq != null) { s.equipSlot = eq.getInt(0); s.equipId = eq.getInt(1); }
        JSONArray sl = o.getJSONArray("slots");
        s.slots = new int[sl.length()][];
        for (int i = 0; i < sl.length(); i++) {
            JSONArray e = sl.getJSONArray(i);
            s.slots[i] = new int[]{e.getInt(0), e.getInt(1)};
        }
        String hex = o.optString("item_flags", "");
        s.itemFlags = bytes(hex);
        JSONObject fl = o.optJSONObject("flags");
        if (fl != null) for (Iterator<String> it = fl.keys(); it.hasNext(); ) {
            String g = it.next();
            s.flags.put(Integer.parseInt(g), bytes(fl.getString(g)));
        }
        return s;
    }

    private static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++)
            b[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    /**
     * What a save keeps and a load puts back unchanged: the room, Jill's exact position and
     * health, and the item pickup flags. Saved at a typewriter and loaded later, these match;
     * once she has moved or picked something up, they don't. (The inventory is left out: an ink
     * ribbon may be used up around the save.) Null outside play.
     */
    String fingerprint() {
        if (!inPlay() || demo) return null;
        StringBuilder b = new StringBuilder();
        b.append(stage).append(',').append(room).append(',').append(x).append(',').append(z)
                .append(',').append(hp).append(',').append(pickups).append(',');
        for (byte v : itemFlags) b.append(String.format("%02x", v & 0xFF));
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-1")
                    .digest(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder h = new StringBuilder();
            for (int i = 0; i < 10; i++) h.append(String.format("%02x", d[i] & 0xFF));
            return h.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return null;
        }
    }

    /** Room id as in mapdata.json, e.g. "10D". */
    String roomId() {
        return String.format("%X%02X", stage + 1, room & 0xFF);
    }

    /** The game's status screen, map or item box is open (0x01000000 in the game state at
     *  0xA5C880, flag group 0's first dword; one of re3_hud.c's game_paused tests). */
    boolean menuOpen() {
        byte[] f = flags.get(0);
        return f != null && f.length >= 4 && (f[3] & 0x01) != 0;
    }

    /** True when the player is in control (mode 0 = not in play; 1 and 4 both seen in play). */
    boolean inPlay() {
        return game && mode != 0;
    }

    /** Same bit order as the game: bit n is 0x80000000 >> (n & 31) in little-endian dword n >> 5. */
    /** The equipped weapon's slot {id, count}, or null with nothing equipped. Older helpers didn't
     *  send "equip": then the first weapon in the inventory. */
    int[] weapon() {
        if (equipSlot < 0) {
            for (int[] slot : slots) if (Weapons.isWeapon(slot[0])) return slot;
            return null;
        }
        if (equipSlot < slots.length && slots[equipSlot][0] == equipId && Weapons.isWeapon(equipId))
            return slots[equipSlot];
        return null;
    }

    static final int FINE = 0, CAUTION = 1, CAUTION_LOW = 2, DANGER = 3, POISON = 4, VIRUS = 5;

    /** Health status as the game's own status function (0x45E6D0) picks it: flag 0x100 is
     *  "virus" (the status screen's sixth label), 0x200 poison, then the health bands. */
    int status() {
        if (pflags >= 0 && (pflags & 0x100) != 0) return VIRUS;
        if (pflags >= 0 && (pflags & 0x200) != 0) return POISON;
        if (hp > 100) return FINE;
        if (hp > 40) return CAUTION;
        return hp > 20 ? CAUTION_LOW : DANGER;
    }

    boolean itemTaken(int flag) {
        return bit(itemFlags, flag) == Boolean.TRUE;
    }

    /** Flag n of a script flag group, or null when re3hud didn't send that group. */
    Boolean flag(int group, int n) {
        byte[] b = flags.get(group);
        return b == null ? null : bit(b, n);
    }

    private static Boolean bit(byte[] b, int n) {
        int i = (n >> 5) * 4;
        if (n < 0 || i + 3 >= b.length) return null;
        int v = (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8 | (b[i + 2] & 0xFF) << 16 | (b[i + 3] & 0xFF) << 24;
        return (v & (0x80000000 >>> (n & 31))) != 0;
    }
}
