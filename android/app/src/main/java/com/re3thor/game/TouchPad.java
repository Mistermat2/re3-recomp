package com.re3thor.game;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

/**
 * On-screen touch controls, over the game, for devices without a controller: a stick (the
 * d-pad) and buttons that hold the same pad buttons a controller would (the native side maps
 * them to the game's keys, as for a real pad). A combo button holds one set of buttons at
 * once and taps another while it is held, such as aim, then fire.
 *
 * The layout can be changed in the game: the gear at the top opens the editor, where each
 * control can be dragged and made bigger or smaller. It is kept per game (GameFiles.prefs).
 *
 * TOUCH on the start screen: AUTO shows the controls while no controller is connected (a
 * touch brings them back, a controller button hides them), ON always, OFF never.
 */
public final class TouchPad extends View {
    /** The pad buttons, as the native side numbers them (re*_pad.c's B_*). */
    public static final int A = 0, B = 1, X = 2, Y = 3, LB = 4, RB = 5, BACK = 6, START = 7,
            LS = 8, RS = 9, L2 = 10, R2 = 11, UP = 12, DOWN = 13, LEFT = 14, RIGHT = 15;

    public static final String MODE_AUTO = "auto", MODE_ON = "on", MODE_OFF = "off";
    public static final String[] MODES = { MODE_AUTO, MODE_ON, MODE_OFF };
    public static final String PREF_MODE = "touch";
    private static final String PREFS = "touch", PREF_LAYOUT = "layout";

    /** How long a combo holds its first buttons before it taps the others, and the tap's beat. */
    private static final long COMBO_DELAY_MS = 280, COMBO_TAP_MS = 110;

    private static native void nativeHold(int bits);

    /** One control: the stick, or a button. Places are fractions of the view, its size a
     *  fraction of the view's height (the diameter). */
    public static final class Control {
        final String id, label;
        final int bits, tapBits;
        final float x0, y0, size0;
        final boolean stick;
        float x, y, size;

        private Control(String id, String label, int bits, int tapBits, float x, float y, float size, boolean stick) {
            this.id = id; this.label = label; this.bits = bits; this.tapBits = tapBits;
            this.x0 = this.x = x; this.y0 = this.y = y; this.size0 = this.size = size; this.stick = stick;
        }

        public static Control stick(float x, float y, float size) {
            return new Control("stick", "", 0, 0, x, y, size, true);
        }

        public static Control button(String id, String label, int bits, float x, float y, float size) {
            return new Control(id, label, bits, 0, x, y, size, false);
        }

        /** Holds bits, and while held taps tapBits (after COMBO_DELAY_MS). */
        public static Control combo(String id, String label, int bits, int tapBits, float x, float y, float size) {
            return new Control(id, label, bits, tapBits, x, y, size, false);
        }

        float radius(View v) { return size * v.getHeight() / 2f; }
        float cx(View v) { return x * v.getWidth(); }
        float cy(View v) { return y * v.getHeight(); }
    }

    public static int bit(int button) { return 1 << button; }

    private final Control[] controls;
    private final SharedPreferences prefs;
    private final String mode;
    private final Control gear = Control.button("gear", "", 0, 0.5f, 0.07f, 0.1f);

    /** Which control each finger holds (pointer id → control), and the stick's direction. */
    private final android.util.SparseArray<Control> fingers = new android.util.SparseArray<>();
    private final android.util.SparseLongArray since = new android.util.SparseLongArray();
    private int stickBits;
    private float knobX, knobY;
    private int sent = -1;
    private boolean shown, editing, linked = true;

    /** The editor: the control being moved or resized, and where the finger took it. */
    private Control picked;
    private float grabX, grabY;
    private final String[] tools = { "SMALLER", "BIGGER", "RESET", "DONE" };
    private final RectF[] toolRects = { new RectF(), new RectF(), new RectF(), new RectF() };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Runnable tick = this::tick;

    public TouchPad(Context c, Control[] controls) {
        super(c);
        this.controls = controls;
        this.prefs = c.getSharedPreferences(GameFiles.prefs(PREFS), Context.MODE_PRIVATE);
        this.mode = mode(c);
        line.setStyle(Paint.Style.STROKE);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setLetterSpacing(0.08f);
        load();
        shown = MODE_ON.equals(mode) || (MODE_AUTO.equals(mode) && !controllerConnected(c));
        setVisibility(MODE_OFF.equals(mode) ? GONE : VISIBLE);
    }

    /** The start screen's TOUCH setting. */
    public static String mode(Context c) {
        String m = c.getSharedPreferences(GameFiles.prefs(GameActivity.PREFS), Context.MODE_PRIVATE)
                .getString(PREF_MODE, MODE_AUTO);
        for (String s : MODES) if (s.equals(m)) return s;
        return MODE_AUTO;
    }

    /** A controller (not the touch screen or a keyboard) is connected. */
    public static boolean controllerConnected(Context c) {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            int s = d.getSources();
            if ((s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return true;
        }
        return false;
    }

    /** A controller was used: in AUTO the touch controls step aside. */
    public void controllerUsed() {
        if (!MODE_AUTO.equals(mode) || !shown || editing) return;
        shown = false;
        releaseAll();
        invalidate();
    }

    // --- layout -------------------------------------------------------------------------

    private void load() {
        String s = prefs.getString(PREF_LAYOUT, "");
        for (String part : s.split(";")) {
            String[] kv = part.split(":");
            if (kv.length != 2) continue;
            String[] v = kv[1].split(",");
            if (v.length != 3) continue;
            for (Control c : controls) {
                if (!c.id.equals(kv[0])) continue;
                try {
                    c.x = clamp(Float.parseFloat(v[0]), 0, 1);
                    c.y = clamp(Float.parseFloat(v[1]), 0, 1);
                    c.size = clamp(Float.parseFloat(v[2]), 0.06f, 0.6f);
                } catch (NumberFormatException e) {
                    c.x = c.x0; c.y = c.y0; c.size = c.size0;
                }
            }
        }
    }

    private void save() {
        StringBuilder b = new StringBuilder();
        for (Control c : controls)
            b.append(c.id).append(':').append(c.x).append(',').append(c.y).append(',').append(c.size).append(';');
        prefs.edit().putString(PREF_LAYOUT, b.toString()).apply();
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    // --- touch --------------------------------------------------------------------------

    private Control at(float px, float py, boolean withGear) {
        Control best = null;
        float bestD = Float.MAX_VALUE;
        for (Control c : controls) {
            float r = c.radius(this) * (c.stick ? 1.4f : 1.15f);
            float d = (float) Math.hypot(px - c.cx(this), py - c.cy(this));
            if (d <= r && d / r < bestD) { best = c; bestD = d / r; }
        }
        if (best == null && withGear) {
            float d = (float) Math.hypot(px - gear.cx(this), py - gear.cy(this));
            if (d <= gear.radius(this) * 1.3f) best = gear;
        }
        return best;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!shown) {
            // AUTO with the controls stepped aside: a touch brings them back.
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && MODE_AUTO.equals(mode)) {
                shown = true;
                invalidate();
            }
            return MODE_AUTO.equals(mode);
        }
        if (editing) return edit(e);
        int i = e.getActionIndex(), id = e.getPointerId(i);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                Control c = at(e.getX(i), e.getY(i), true);
                if (c == gear) { startEditing(); return true; }
                if (c == null) return e.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN;
                fingers.put(id, c);
                since.put(id, SystemClock.uptimeMillis());
                if (c.stick) steer(e.getX(i), e.getY(i), c);
                break;
            }
            case MotionEvent.ACTION_MOVE:
                for (int p = 0; p < e.getPointerCount(); p++) {
                    int pid = e.getPointerId(p);
                    Control c = fingers.get(pid);
                    if (c == null) continue;
                    if (c.stick) { steer(e.getX(p), e.getY(p), c); continue; }
                    // A finger may slide from one button to the next.
                    Control now = at(e.getX(p), e.getY(p), false);
                    if (now != null && now != c && !now.stick) {
                        fingers.put(pid, now);
                        since.put(pid, SystemClock.uptimeMillis());
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                Control c = fingers.get(id);
                fingers.remove(id);
                since.delete(id);
                if (c != null && c.stick) stickBits = 0;
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                fingers.clear();
                since.clear();
                stickBits = 0;
                break;
        }
        tick();
        return true;
    }

    /** The stick: the finger's direction from its centre, as up/down/left/right (and diagonals). */
    private void steer(float px, float py, Control c) {
        float r = c.radius(this), dx = (px - c.cx(this)) / r, dy = (py - c.cy(this)) / r;
        float len = (float) Math.hypot(dx, dy);
        float k = len > 1 ? 1 / len : 1;
        knobX = dx * k;
        knobY = dy * k;
        int b = 0;
        if (len > 0.28f) {
            double a = Math.atan2(dy, dx);           // 0 right, +pi/2 down
            double s = Math.PI / 8;                  // eight sectors of 45 degrees
            if (a > -3 * s && a < 3 * s) b |= bit(RIGHT);
            if (a > 5 * s || a < -5 * s) b |= bit(LEFT);
            if (a > s && a < 7 * s) b |= bit(DOWN);
            if (a < -s && a > -7 * s) b |= bit(UP);
        }
        stickBits = b;
    }

    /** What the fingers hold now; sent to the game when it changes. A combo keeps ticking. */
    private void tick() {
        removeCallbacks(tick);
        long now = SystemClock.uptimeMillis();
        int bits = stickBits;
        boolean combo = false;
        for (int k = 0; k < fingers.size(); k++) {
            Control c = fingers.valueAt(k);
            if (c.stick) continue;
            bits |= c.bits;
            if (c.tapBits != 0) {
                combo = true;
                long t = now - since.get(fingers.keyAt(k)) - COMBO_DELAY_MS;
                if (t >= 0 && (t / COMBO_TAP_MS) % 2 == 0) bits |= c.tapBits;
            }
        }
        hold(bits);
        if (combo) postDelayed(tick, 16);
        invalidate();
    }

    private void hold(int bits) {
        if (bits == sent || !linked) return;
        sent = bits;
        try {
            nativeHold(bits);
        } catch (UnsatisfiedLinkError e) {
            // A game library made before the touch controls: they can't reach it.
            linked = false;
            Log.w("touch", "the game library has no touch input", e);
        }
    }

    private void releaseAll() {
        fingers.clear();
        since.clear();
        stickBits = 0;
        hold(0);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        releaseAll();
        super.onDetachedFromWindow();
    }

    // --- the editor ---------------------------------------------------------------------

    private void startEditing() {
        releaseAll();
        editing = true;
        picked = null;
        invalidate();
    }

    private boolean edit(MotionEvent e) {
        float px = e.getX(), py = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                for (int t = 0; t < tools.length; t++)
                    if (toolRects[t].contains(px, py)) { tool(t); return true; }
                Control c = at(px, py, false);
                picked = c;
                if (c != null) { grabX = px - c.cx(this); grabY = py - c.cy(this); }
                break;
            }
            case MotionEvent.ACTION_MOVE:
                if (picked != null) {
                    picked.x = clamp((px - grabX) / getWidth(), 0.02f, 0.98f);
                    picked.y = clamp((py - grabY) / getHeight(), 0.03f, 0.97f);
                }
                break;
        }
        invalidate();
        return true;
    }

    private void tool(int t) {
        switch (t) {
            case 0: case 1: {
                float f = t == 0 ? 1 / 1.15f : 1.15f;
                if (picked != null) picked.size = clamp(picked.size * f, 0.06f, 0.6f);
                else for (Control c : controls) c.size = clamp(c.size * f, 0.06f, 0.6f);
                break;
            }
            case 2:
                for (Control c : controls) { c.x = c.x0; c.y = c.y0; c.size = c.size0; }
                picked = null;
                break;
            case 3:
                editing = false;
                picked = null;
                save();
                break;
        }
        invalidate();
    }

    // --- drawing ------------------------------------------------------------------------

    private boolean held(Control c) {
        for (int k = 0; k < fingers.size(); k++) if (fingers.valueAt(k) == c) return true;
        return false;
    }

    @Override
    protected void onDraw(Canvas g) {
        if (!shown) return;
        float h = getHeight();
        line.setStrokeWidth(Math.max(2f, h * 0.003f));
        for (Control c : controls) {
            float x = c.cx(this), y = c.cy(this), r = c.radius(this);
            boolean on = held(c);
            boolean sel = editing && c == picked;
            fill.setColor(on ? 0x66FFFFFF : 0x40000000);
            g.drawCircle(x, y, r, fill);
            line.setColor(sel ? 0xFFE04040 : editing ? 0xCCFFFFFF : on ? 0xCCFFFFFF : 0x80FFFFFF);
            g.drawCircle(x, y, r, line);
            if (c.stick) {
                float kx = x, ky = y;
                if (on) { kx += knobX * r * 0.55f; ky += knobY * r * 0.55f; }
                fill.setColor(on ? 0x99FFFFFF : 0x55FFFFFF);
                g.drawCircle(kx, ky, r * 0.42f, fill);
                continue;
            }
            text.setColor(on ? 0xFFFFFFFF : 0xCCFFFFFF);
            float ts = r * (c.label.length() > 5 ? 0.34f : c.label.length() > 3 ? 0.42f : 0.55f);
            text.setTextSize(ts);
            String[] lines = c.label.split("\n");
            float y0 = y - (lines.length - 1) * ts * 0.55f + ts * 0.35f;
            for (int l = 0; l < lines.length; l++) g.drawText(lines[l], x, y0 + l * ts * 1.1f, text);
        }
        drawGear(g);
        if (editing) drawEditor(g);
    }

    private void drawGear(Canvas g) {
        float x = gear.cx(this), y = gear.cy(this), r = gear.radius(this);
        fill.setColor(editing ? 0x80E04040 : 0x33000000);
        g.drawCircle(x, y, r, fill);
        line.setColor(0x80FFFFFF);
        g.drawCircle(x, y, r, line);
        // A cog: a ring with eight teeth.
        line.setStrokeWidth(r * 0.16f);
        g.drawCircle(x, y, r * 0.38f, line);
        for (int t = 0; t < 8; t++) {
            double a = t * Math.PI / 4;
            float c = (float) Math.cos(a), s = (float) Math.sin(a);
            g.drawLine(x + c * r * 0.46f, y + s * r * 0.46f, x + c * r * 0.68f, y + s * r * 0.68f, line);
        }
        line.setStrokeWidth(Math.max(2f, getHeight() * 0.003f));
    }

    private void drawEditor(Canvas g) {
        float w = getWidth(), h = getHeight();
        text.setTextSize(h * 0.034f);
        text.setColor(0xFFFFFFFF);
        g.drawText(picked == null ? "Drag a control to move it. SMALLER and BIGGER resize the one you touched, or all of them."
                : "Drag to move it. SMALLER and BIGGER resize it.", w / 2, h * 0.2f, text);
        float bw = w * 0.13f, bh = h * 0.085f, gap = w * 0.015f;
        float left = (w - tools.length * bw - (tools.length - 1) * gap) / 2, top = h * 0.24f;
        for (int t = 0; t < tools.length; t++) {
            RectF r = toolRects[t];
            r.set(left + t * (bw + gap), top, left + t * (bw + gap) + bw, top + bh);
            fill.setColor(t == 3 ? 0xCCA02020 : 0xB0202020);
            g.drawRoundRect(r, bh / 4, bh / 4, fill);
            line.setColor(0xCCFFFFFF);
            g.drawRoundRect(r, bh / 4, bh / 4, line);
            g.drawText(tools[t], r.centerX(), r.centerY() + h * 0.012f, text);
        }
    }
}
