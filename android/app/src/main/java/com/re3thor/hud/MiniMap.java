package com.re3thor.hud;

import android.content.Context;
import android.view.View;

/**
 * The tracker's map over the game, for a device with one screen (or when asked for): see
 * HudView's mini-map. A view the size of the game's, fed by the same Tracker as the bottom
 * screen, so both show (and record) one game.
 */
public final class MiniMap {
    private MiniMap() { }

    /** A new mini-map, fed by tracker until release(). */
    public static View create(Context c, Tracker tracker) {
        HudView v = new HudView(c, tracker.progress, true);
        tracker.attach(v);
        return v;
    }

    public static void release(Tracker tracker, View v) {
        if (v instanceof HudView) tracker.detach((HudView) v);
    }
}
