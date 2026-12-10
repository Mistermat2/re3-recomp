package com.re3thor.game;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

import java.util.Locale;

/**
 * OPTIONS > PERFORMANCE: the frame rate over the game, in its top-right corner (beside the
 * picture, where the screen is wider than the game). Twice a second it shows the frames a
 * second, the average and longest time between frames, and the time spent drawing a frame
 * (re3_perf.c). The game runs at 30 frames a second: 33 ms a frame. A "draw" time near that
 * means drawing is what holds the device back; a low one with a low frame rate points to the
 * game's own work or the device slowing down.
 */
final class PerfOverlay extends TextView {
    /** { frames a second, average ms, longest ms, drawing ms a frame } since the last call. */
    static native float[] nativeTake();

    private static final long EVERY_MS = 500;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private boolean broken;

    PerfOverlay(Context c) {
        super(c);
        float dp = c.getResources().getDisplayMetrics().density;
        setTypeface(Typeface.MONOSPACE);
        setTextSize(12);
        setTextColor(0xFFE8E8E8);
        setShadowLayer(3 * dp, 0, 0, Color.BLACK);
        setGravity(Gravity.END);
        setPadding((int) (8 * dp), (int) (6 * dp), (int) (10 * dp), (int) (6 * dp));
        setClickable(false);
        setFocusable(false);
        setText("-- FPS");
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        take();                                          // starts the count
        ui.postDelayed(tick, EVERY_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        ui.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    private float[] take() {
        if (broken) return null;
        try {
            return nativeTake();
        } catch (UnsatisfiedLinkError e) {               // a game library from before the counter
            Log.w("game", "no frame counter in this build", e);
            broken = true;
            setText("");
            return null;
        }
    }

    private void tick() {
        float[] v = take();
        if (v == null) return;
        // No colours: movies play at their own rate (15 a second in RE2), which is not slowness.
        setText(v[0] <= 0 ? "-- FPS" : String.format(Locale.ROOT, "%.0f FPS\n%.1f ms\nworst %.0f\ndraw %.1f",
                v[0], v[1], v[2], v[3]));
        ui.postDelayed(tick, EVERY_MS);
    }
}
