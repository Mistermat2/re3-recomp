package com.re3thor.hud;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** mapdata.json from tools/export_mapdata.py. All coordinates are room-local game units. */
final class MapData {
    static final class Door {
        int[] rect; String target;
        /** Lock number (flag group 9) when the door has a lock, else -1; what opens it: an item id,
         *  0xFE (unlocks from this side), 0xFF (locked from the other side), 0 (an event). */
        int lock = -1, key;
        /** Script conditions for the door to be set, as for items. */
        int[][] when = new int[0][];
    }
    static final class Item {
        int[] rect; int flag;
        /** Script conditions for the item to be placed: per if/else block {else ? 1 : 0, group, flag, value, ...}. */
        int[][] when = new int[0][];
    }
    static final class Room {
        String id;
        int stage, group, offX, offZ;
        List<int[]> floor = new ArrayList<>();
        List<Door> doors = new ArrayList<>();
        List<Item> items = new ArrayList<>();
        /** Item spots: alternatives (story branch) share a spot and a pickup flag. */
        List<List<Item>> spots = new ArrayList<>();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        void grow(int[] r) {
            minX = Math.min(minX, r[0]); minZ = Math.min(minZ, r[1]);
            maxX = Math.max(maxX, r[2]); maxZ = Math.max(maxZ, r[3]);
        }
        boolean hasBounds() { return minX <= maxX; }
    }

    final Map<String, Room> rooms = new HashMap<>();

    static MapData parse(String json) throws Exception {
        MapData m = new MapData();
        JSONArray arr = new JSONObject(json).getJSONArray("rooms");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Room r = new Room();
            r.id = o.getString("id");
            r.stage = o.getInt("stage");
            r.group = o.optInt("group", -1);
            JSONArray off = o.optJSONArray("offset");
            if (off != null) { r.offX = off.getInt(0); r.offZ = off.getInt(1); }
            JSONArray fl = o.optJSONArray("floor");
            for (int j = 0; fl != null && j < fl.length(); j++) {
                int[] rc = rect(fl.getJSONArray(j));
                r.floor.add(rc);
                r.grow(rc);
            }
            JSONArray ds = o.getJSONArray("doors");
            for (int j = 0; j < ds.length(); j++) {
                JSONObject d = ds.getJSONObject(j);
                Door door = new Door();
                door.rect = rect(d.getJSONArray("rect"));
                door.target = d.getString("target");
                door.lock = d.optInt("lock", -1);
                door.key = d.optInt("key", 0);
                JSONArray dw = d.optJSONArray("when");
                if (dw != null) door.when = parseWhen(dw);
                r.doors.add(door);
            }
            JSONArray its = o.getJSONArray("items");
            Map<String, List<Item>> spots = new HashMap<>();
            for (int j = 0; j < its.length(); j++) {
                JSONObject it = its.getJSONObject(j);
                Item item = new Item();
                item.rect = rect(it.getJSONArray("rect"));
                item.flag = it.getInt("flag");
                JSONArray when = it.optJSONArray("when");
                if (when != null) item.when = parseWhen(when);
                r.items.add(item);
                // "spot" groups alternatives (same pickup flag), including items a scene hands
                // over (no area); older exports only had the shared area to go by.
                String key = it.has("spot") ? "s" + it.getInt("spot")
                        : item.rect[0] + "," + item.rect[1] + "," + item.rect[2] + "," + item.rect[3];
                spots.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
            }
            r.spots.addAll(spots.values());
            m.rooms.put(r.id, r);
        }
        return m;
    }

    private static int[] rect(JSONArray a) throws Exception {
        return new int[]{a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3)};
    }

    private static int[][] parseWhen(JSONArray when) throws Exception {
        int[][] out = new int[when.length()][];
        for (int i = 0; i < out.length; i++) {
            JSONObject b = when.getJSONObject(i);
            JSONArray ck = b.getJSONArray("ck");
            int[] v = new int[1 + ck.length() * 3];
            v[0] = b.optBoolean("else") ? 1 : 0;
            for (int k = 0; k < ck.length(); k++)
                for (int j = 0; j < 3; j++) v[1 + k * 3 + j] = ck.getJSONArray(k).getInt(j);
            out[i] = v;
        }
        return out;
    }

    /** False when the room script would not place the item now; unknown flags count as placed. */
    static boolean placed(Item it, GameState s) { return placed(it.when, s); }

    static final int DOOR_PLAIN = 0, DOOR_LOCKED = 1, DOOR_UNLOCKED = 2, DOOR_ABSENT = 3;

    /** The door as the game would treat it now: no lock, locked, unlocked, or not set up at all
     *  (its script conditions are false). A lock not yet known counts as no lock. */
    static int doorState(Door d, GameState s) {
        if (!placed(d.when, s)) return DOOR_ABSENT;
        if (d.lock < 0) return DOOR_PLAIN;
        Boolean open = s.flag(9, d.lock);
        if (open == null) return DOOR_PLAIN;
        return open ? DOOR_UNLOCKED : DOOR_LOCKED;
    }

    private static boolean placed(int[][] when, GameState s) {
        for (int[] b : when) {
            boolean all = true, known = true;
            for (int k = 1; k + 2 < b.length; k += 3) {
                Boolean bit = s.flag(b[k], b[k + 1]);
                if (bit == null) { known = false; break; }
                if (bit != (b[k + 2] != 0)) all = false;
            }
            if (known && all == (b[0] != 0)) return false;
        }
        return true;
    }

    /** Number of item spots in the room that still hold an item. */
    static int itemsLeft(Room r, GameState s) {
        int left = 0;
        for (List<Item> spot : r.spots) {
            if (s.itemTaken(spot.get(0).flag)) continue;
            for (Item it : spot) if (placed(it, s)) { left++; break; }
        }
        return left;
    }
}
