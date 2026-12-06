package com.re3thor.setup;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * The setup and start screens' background: one of the game's screens (TitleArt) covering the
 * screen (cropped to fit, never stretched), a vignette, and optionally a dimming and a shade at
 * the bottom for the menu to sit on. A new picture fades in over the old one.
 */
final class Backdrop extends View {
    private final float dim;
    private final boolean shade;
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint bottom = new Paint(), vignette = new Paint();
    private final RectF rect = new RectF();
    private Bitmap under, over;
    private float mix = 1f;
    private ValueAnimator fade;

    /** dim: 0 (none) to 1 (black); shade: darken the lower part for a menu. */
    Backdrop(Context c, float dim, boolean shade) {
        super(c);
        this.dim = dim;
        this.shade = shade;
    }

    /** Shows bm (null: just black), fading it in over what was there when animate. */
    void show(Bitmap bm, boolean animate) {
        if (bm == over) return;
        if (fade != null) fade.cancel();
        under = mix >= 0.5f ? over : under;
        over = bm;
        if (!animate) {
            mix = 1f;
            invalidate();
            return;
        }
        mix = 0f;
        fade = ValueAnimator.ofFloat(0f, 1f).setDuration(under == null ? 900 : 450);
        fade.addUpdateListener(a -> { mix = (float) a.getAnimatedValue(); invalidate(); });
        fade.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        bottom.setShader(new LinearGradient(0, h * 0.42f, 0, h, 0x00000000, 0xF0000000, Shader.TileMode.CLAMP));
        vignette.setShader(new RadialGradient(w / 2f, h * 0.45f, Math.max(w, h) * 0.72f,
                new int[] {0x00000000, 0x00000000, 0xB0000000}, new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
    }

    /** bm scaled to cover the view, centred. */
    private void draw(Canvas c, Bitmap bm, int alpha) {
        float w = getWidth(), h = getHeight();
        float s = Math.max(w / bm.getWidth(), h / bm.getHeight());
        float iw = bm.getWidth() * s, ih = bm.getHeight() * s;
        rect.set((w - iw) / 2, (h - ih) / 2, (w + iw) / 2, (h + ih) / 2);
        image.setAlpha(alpha);
        c.drawBitmap(bm, null, rect, image);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(0xFF000000);
        if (under != null && mix < 1f) draw(c, under, 255);
        if (over != null) draw(c, over, (int) (255 * mix));
        if (dim > 0) c.drawColor((int) (dim * 255) << 24);
        c.drawRect(0, 0, getWidth(), getHeight(), vignette);
        if (shade) c.drawRect(0, 0, getWidth(), getHeight(), bottom);
    }
}
