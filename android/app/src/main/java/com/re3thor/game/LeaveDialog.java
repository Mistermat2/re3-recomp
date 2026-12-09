package com.re3thor.game;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.libsdl.app.SDLActivity;

/**
 * Back (the device's Back key or gesture) in the game: a panel over it, with the game paused,
 * asking whether to go back to the app's menu. KEEP PLAYING is chosen first; up and down (or a
 * tap) choose, A takes the choice, B or Back keeps playing. The game can't end and start again
 * in its process, so leaving ends the process (GameActivity.leave) and the app's menu comes up.
 */
final class LeaveDialog extends Dialog {
    private static final int RED = 0xFFC0141C, GLOW = 0xFFE0101A, DIM = 0xFF7E7A76, PALE = 0xFFD2CEC8;
    private static final Typeface SERIF = Typeface.create(Typeface.SERIF, Typeface.BOLD);

    private final Runnable leave;
    private final Activity owner;
    /** The keys pressed while the panel is up (only their releases are the panel's). */
    private final java.util.Set<Integer> pressed = new java.util.HashSet<>();
    private final TextView[] options = new TextView[2];
    private int sel = 1;                         // 0 leave, 1 keep playing
    private long lastMove;

    LeaveDialog(Activity a, Runnable leave) {
        super(a, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        this.leave = leave;
        this.owner = a;
        float dp = a.getResources().getDisplayMetrics().density;

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding((int) (40 * dp), (int) (24 * dp), (int) (40 * dp), (int) (20 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEE101114);
        bg.setCornerRadius(10 * dp);
        bg.setStroke(Math.max(1, (int) dp), 0x55FFFFFF);
        panel.setBackground(bg);

        TextView title = text(a, 22, RED);
        title.setTypeface(SERIF);
        title.setLetterSpacing(0.22f);
        title.setText("LEAVE THE GAME?");
        panel.addView(title);
        TextView note = text(a, 13, PALE);
        note.setText("Anything since your last save is lost.");
        note.setPadding(0, (int) (6 * dp), 0, (int) (14 * dp));
        panel.addView(note);

        String[] labels = { "BACK TO THE MENU", "KEEP PLAYING" };
        for (int i = 0; i < 2; i++) {
            TextView t = text(a, 18, DIM);
            t.setTypeface(SERIF);
            t.setLetterSpacing(0.2f);
            t.setText(labels[i]);
            t.setPadding((int) (20 * dp), (int) (4 * dp), (int) (20 * dp), (int) (4 * dp));
            int n = i;
            t.setOnClickListener(v -> { select(n); take(); });
            options[i] = t;
            panel.addView(t);
        }
        // The whole screen, darkened, with the panel in the middle (a dialog's own window would
        // be too narrow for the lines); a tap beside the panel keeps playing.
        android.widget.FrameLayout screen = new android.widget.FrameLayout(a);
        screen.setBackgroundColor(0x8C000000);
        screen.setOnClickListener(v -> { sel = 1; take(); });
        panel.setClickable(true);
        // the panel draws its own choice: no focus outline from Android (the keys come to
        // dispatchKeyEvent whatever has the focus)
        for (android.view.View v : new android.view.View[] { screen, panel, options[0], options[1] }) {
            v.setFocusable(false);
            v.setDefaultFocusHighlightEnabled(false);
        }
        screen.addView(panel, new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(screen);
        if (getWindow() != null) {
            getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            // over the bars' places too, as the game is
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        setOnShowListener(d -> {
            // full screen, as the game is
            if (getWindow() != null && getWindow().getInsetsController() != null)
                getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());
        });
        select(1);
    }

    private static TextView text(Activity a, int sp, int color) {
        TextView t = new TextView(a);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        return t;
    }

    private void select(int i) {
        sel = i;
        float dp = getContext().getResources().getDisplayMetrics().density;
        for (int j = 0; j < 2; j++) {
            boolean on = j == sel;
            options[j].setTextColor(on ? Color.WHITE : DIM);
            options[j].setShadowLayer(on ? 14 * dp : 4 * dp, 0, 0, on ? GLOW : 0xFF000000);
        }
    }

    private void take() {
        dismiss();
        if (sel == 0) leave.run();
    }

    /** Pauses the game (as when the app goes to the background) and shows the panel. */
    @Override
    public void show() {
        SDLActivity.mNextNativeState = SDLActivity.NativeState.PAUSED;
        SDLActivity.handleNativeState();
        super.show();
    }

    /** The game carries on once its window has the focus again (SDLActivity does that). */
    @Override
    public void dismiss() {
        super.dismiss();
        SDLActivity.mNextNativeState = SDLActivity.NativeState.RESUMED;
        SDLActivity.handleNativeState();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        boolean up = e.getAction() == KeyEvent.ACTION_UP;
        int k = e.getKeyCode();
        // A button held as the panel came up (Select + Start bring it up) is let go here: that
        // release is the game's, so it doesn't stay held there, and it doesn't choose anything.
        if (!isDpad(k)) {
            if (!up) { if (e.getRepeatCount() == 0) pressed.add(k); }   // a held key repeats: not a new press
            else if (!pressed.remove(k)) { owner.dispatchKeyEvent(e); return true; }
        }
        switch (k) {
            // on press and release alike: Android eats the first press that takes the window
            // out of touch mode, and choosing twice does no harm
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_LEFT:
                select(0);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                select(1);
                return true;
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (up) take();
                return true;
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (up) { sel = 1; take(); }
                return true;
            default:
                return true;                 // nothing else reaches the paused game
        }
    }

    private static boolean isDpad(int k) {
        return k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    /** A stick or a hat (a controller whose d-pad isn't keys) moves the choice too. */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK)
            return super.dispatchGenericMotionEvent(e);
        float y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        if (Math.abs(y) < 0.5f) y = e.getAxisValue(MotionEvent.AXIS_Y);
        long now = android.os.SystemClock.uptimeMillis();
        if (Math.abs(y) >= 0.5f && now - lastMove > 200) {
            lastMove = now;
            select(y < 0 ? 0 : 1);
        }
        return true;
    }
}
