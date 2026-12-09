package com.re3thor.hud;

import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.view.Display;
import android.view.WindowManager;

import java.io.File;

/**
 * The tracker on the Thor's bottom screen: the companion app's map view, fed by the Tracker
 * from the game's memory. A Presentation owned by the game's activity, never focusable, so the
 * controller stays with the game. Drag and pinch the map; double-tap (or the corner button) to
 * have the map fill the screen; long-press twice to clear the explored rooms.
 */
public final class HudPresentation extends Presentation {
    private final Tracker tracker;
    private HudView view;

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

    public HudPresentation(Context outer, Display display, Tracker tracker) {
        super(outer, display);
        this.tracker = tracker;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new HudView(getContext(), tracker.progress);
        view.setOnLongClickListener(v -> { tracker.longPress(); return true; });
        setContentView(view);
        File items = new File(tracker.gameDir(), "items");
        items.mkdirs();                                     // made by the app, so adb can push into it
        view.setItemDir(items);
    }

    @Override
    protected void onStart() {
        super.onStart();
        tracker.attach(view);
    }

    @Override
    protected void onStop() {
        tracker.detach(view);
        super.onStop();
    }
}
