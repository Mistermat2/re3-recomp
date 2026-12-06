package com.re3thor.hud;

/** The game's state as re3hud's JSON line, read from the running game's memory by libmain.so
 *  (runtime/host/re3_hud.c). */
final class NativeState {
    private NativeState() { }

    static native String snapshot();

    /** The game's heartbeat tables (re3_hud.c): 6 x 6 colour bytes, then 6 x 148 waveform bytes. */
    static native byte[] heartbeat();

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
