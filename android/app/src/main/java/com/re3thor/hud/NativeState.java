package com.re3thor.hud;

/** The game's state as re3hud's JSON line, read from the running game's memory by libmain.so
 *  (runtime/host/re3_hud.c). */
final class NativeState {
    private NativeState() { }

    static native String snapshot();

    /** The game's heartbeat tables (re3_hud.c): 6 x 6 colour bytes, then 6 x 148 waveform bytes. */
    static native byte[] heartbeat();

    /** Asks the game to use what is in an inventory slot (equip a weapon, use a healing item),
     *  between two frames (re3_hud.c); returns the request's number, reported back in GameState.act. */
    static native int use(int slot);

    /** Asks the game to combine the item in slot src with the one in slot dst (src dragged onto
     *  dst); with no recipe for the pair, or dst empty, the two slots swap instead.
     *  choice answers GameState.ACT_CHOOSE: 0 not asked yet, 1 the first item, 2 the second. */
    static native int combine(int src, int dst, int choice);

    /** Asks the game to sort Jill's slots (weapons, ammo, healing, gunpowder, the rest). */
    static native int sort();

    /** {@link #sort}, or -1 when the game library isn't loaded. */
    static int requestSort() {
        try {
            return sort();
        } catch (UnsatisfiedLinkError e) {
            return -1;
        }
    }

    /** The game's own name for an item (as its status screen shows it), or null. */
    static native String itemName(int item);

    /** {@link #itemName}, or null when the game library isn't loaded. */
    static String nameOf(int item) {
        try {
            return itemName(item);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    /** {@link #combine}, or -1 when the game library isn't loaded. */
    static int requestCombine(int src, int dst, int choice) {
        try {
            return combine(src, dst, choice);
        } catch (UnsatisfiedLinkError e) {
            return -1;
        }
    }

    /** {@link #use}, or -1 when the game library isn't loaded. */
    static int requestUse(int slot) {
        try {
            return use(slot);
        } catch (UnsatisfiedLinkError e) {
            return -1;
        }
    }

    /** The heartbeat tables, or null before the game has booted. */
    static byte[] readHeartbeat() {
        try {
            return heartbeat();
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    /** The current state, or null when the game library isn't loaded. */
    static GameState read() {
        try {
            return GameState.parse(snapshot());
        } catch (UnsatisfiedLinkError | Exception e) {
            return null;
        }
    }
}
