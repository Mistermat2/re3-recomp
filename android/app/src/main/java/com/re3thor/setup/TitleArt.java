package com.re3thor.setup;

import android.graphics.Bitmap;

import java.io.File;
import java.io.IOException;

/**
 * The game's own screens for the app's start and setup screens, read from the user's game files
 * on the device (nothing of the game ships in the app): the title screens of Resident Evil 3 and
 * The Mercenaries (TITLEU.DAT, its first two pictures) and the dark backdrop of the game's menus
 * (SELE_BGU.TIM), all in Rofs4.dat as PlayStation TIM pictures, 320x240 at 16 bits, without
 * the black bands at the top and bottom.
 */
final class TitleArt {
    /** Resident Evil 3's title, The Mercenaries' title, the menu backdrop; any may be null. */
    final Bitmap re3, merce, backdrop;

    private TitleArt(Bitmap re3, Bitmap merce, Bitmap backdrop) {
        this.re3 = re3; this.merce = merce; this.backdrop = backdrop;
    }

    /** Reads them from gameDir's Rofs4.dat; null when it isn't there or can't be read. */
    static TitleArt load(File gameDir) {
        File f = new File(gameDir, "Rofs4.dat");
        if (!f.isFile()) return null;
        try {
            byte[] arc = MapExport.readFile(f);
            byte[] title = Rofs.read(arc, "TITLEU.DAT"), sele = Rofs.read(arc, "SELE_BGU.TIM");
            int second = title == null ? -1 : next(title, 0);
            return new TitleArt(tim(title, 0), tim(title, second), tim(sele, 0));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Where the TIM after the one at pos starts, or -1. */
    private static int next(byte[] d, int pos) {
        if (pos < 0 || pos + 8 > d.length || Le.s32(d, pos) != 0x10) return -1;
        int flags = Le.s32(d, pos + 4), p = pos + 8;
        if ((flags & 8) != 0) p += Le.s32(d, p);           // a colour table first
        return p + Le.s32(d, p);
    }

    /** The 16-bit TIM at pos as a bitmap, or null if it isn't one. */
    private static Bitmap tim(byte[] d, int pos) {
        if (d == null || pos < 0 || pos + 20 > d.length || Le.s32(d, pos) != 0x10) return null;
        if ((Le.s32(d, pos + 4) & 0xF) != 2) return null;  // 16 bits a pixel, no colour table
        int p = pos + 8, w = Le.u16(d, p + 8), h = Le.u16(d, p + 10);
        if (w <= 0 || h <= 0 || p + 12 + w * h * 2 > d.length) return null;
        int[] px = new int[w * h];
        for (int i = 0, q = p + 12; i < px.length; i++, q += 2) {
            int v = Le.u16(d, q);
            int r = (v & 31) * 255 / 31, g = (v >> 5 & 31) * 255 / 31, b = (v >> 10 & 31) * 255 / 31;
            px[i] = 0xFF000000 | r << 16 | g << 8 | b;
        }
        // The title screens are letterboxed in their frame: leave out the black bands (what is
        // left is about 16:9, the shape of the screen).
        int top = 0, end = h;
        while (top < h - 1 && blackRow(px, w, top)) top++;
        while (end > top + 1 && blackRow(px, w, end - 1)) end--;
        return Bitmap.createBitmap(px, top * w, w, w, end - top, Bitmap.Config.ARGB_8888);
    }

    private static boolean blackRow(int[] px, int w, int y) {
        for (int x = 0; x < w; x++) {
            int c = px[y * w + x];
            if ((c >> 16 & 0xFF) > 24 || (c >> 8 & 0xFF) > 24 || (c & 0xFF) > 24) return false;
        }
        return true;
    }
}
