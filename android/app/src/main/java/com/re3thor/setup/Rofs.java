package com.re3thor.setup;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reader for RE3 PC Rofs*.dat archives (format per reevengi-tools rofs.c); a port of the
 * companion's tools/rofs.py. Pure Java, so it also runs on the PC for checking.
 */
public final class Rofs {
    private static final int[] BASE = {
        0x00e6, 0x01a4, 0x00e6, 0x01c5, 0x0130, 0x00e8, 0x03db, 0x008b,
        0x0141, 0x018e, 0x03ae, 0x0139, 0x00f0, 0x027a, 0x02c9, 0x01b0,
        0x01f7, 0x0081, 0x0138, 0x0285, 0x025a, 0x015b, 0x030f, 0x0335,
        0x02e4, 0x01f6, 0x0143, 0x00d1, 0x0337, 0x0385, 0x007b, 0x00c6,
        0x0335, 0x0141, 0x0186, 0x02a1, 0x024d, 0x0342, 0x01fb, 0x03e5,
        0x01b0, 0x006d, 0x0140, 0x00c0, 0x0386, 0x016b, 0x020b, 0x009a,
        0x0241, 0x00de, 0x015e, 0x035a, 0x025b, 0x0154, 0x0068, 0x02e8,
        0x0321, 0x0071, 0x01b0, 0x0232, 0x02d9, 0x0263, 0x0164, 0x0290,
    };

    /** A file in the archive: its name and where it starts. */
    public static final class Entry {
        public final String name; public final int offset, length;
        Entry(String name, int offset, int length) { this.name = name; this.offset = offset; this.length = length; }
    }

    private Rofs() {}

    public static List<Entry> directory(byte[] d) {
        int pos = indexOf0(d, 0x15) + 1;                 // past the level-1 dir name
        int dirOff = Le.s32(d, pos);
        pos = dirOff * 8;
        int n = Le.s32(d, pos);
        pos += 4;
        List<Entry> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int off = Le.s32(d, pos), length = Le.s32(d, pos + 4);
            pos += 8;
            int end = indexOf0(d, pos);
            out.add(new Entry(new String(d, pos, end - pos, StandardCharsets.US_ASCII), off * 8, length));
            pos = end + 1;
        }
        return out;
    }

    /** The named file's contents (names compared ignoring case), or null. */
    public static byte[] read(byte[] d, String name) {
        for (Entry e : directory(d))
            if (e.name.equalsIgnoreCase(name)) return readFile(d, e.offset);
        return null;
    }

    public static byte[] readFile(byte[] d, int off) {
        int hdrLen = Le.u16(d, off), nkeys = Le.u16(d, off + 2), total = Le.s32(d, off + 4);
        byte[] ident = new byte[8];
        int k = d[off + 15] & 0xFF;
        for (int i = 0; i < 8; i++) ident[i] = (byte) ((d[off + 8 + i] & 0xFF) ^ k);
        boolean compressed = new String(ident, 0, 7, StandardCharsets.ISO_8859_1).equals("Hi_Comp");
        int pos = off + hdrLen;
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(total, 0));
        for (int i = 0; i < nkeys; i++) {
            int key = Le.s32(d, off + 16 + 4 * i), len = Le.s32(d, off + 16 + 4 * nkeys + 4 * i);
            byte[] blk = new byte[len];
            System.arraycopy(d, pos, blk, 0, len);
            pos += len;
            decrypt(blk, key);
            byte[] b = compressed ? depack(blk, 32768) : blk;
            out.write(b, 0, b.length);
        }
        byte[] all = out.toByteArray();
        if (all.length <= total) return all;
        byte[] cut = new byte[total];
        System.arraycopy(all, 0, cut, 0, total);
        return cut;
    }

    private static int key;

    private static int next() {
        key = key * 0x5d588b65 + 0x8000000b;
        return key >>> 24;
    }

    private static synchronized void decrypt(byte[] buf, int k) {
        key = k;
        int xor = next();
        int idx = next() % 0x3f;
        int run = 0;
        for (int i = 0; i < buf.length; i++) {
            if (run > BASE[idx]) {
                idx = next() % 0x3f;
                xor = next();
                run = 0;
            }
            buf[i] ^= (byte) xor;
            run++;
        }
    }

    private static byte[] depack(byte[] s, int limit) {
        byte[] tmp = new byte[4096 + 256];
        for (int i = 0; i < 256; i++) for (int j = 0; j < 16; j++) tmp[i * 16 + j] = (byte) i;
        byte[] out = new byte[limit];
        int len = 0, bit = 0, si = 0, ti = 0, n = s.length;
        while (si < n && len < limit) {
            bit++;
            int v = (s[si] & 0xFF) << bit;
            si++;
            if (si < n) v |= (s[si] & 0xFF) >> (8 - bit);
            if (bit == 8) { si++; bit = 0; }
            if ((v & 0x100) == 0) {
                byte b = (byte) v;
                out[len++] = b;
                tmp[ti++] = b;
            } else {
                if (si >= n) break;
                int v2 = ((s[si] & 0xFF) << bit) & 0xFF;
                si++;
                if (si < n) v2 |= (s[si] & 0xFF) >> (8 - bit);
                int ln = Math.min((v2 & 0x0F) + 2, limit - len);
                int start = ((v2 >> 4) & 0xFFF) | ((v & 0xFF) << 4);
                byte[] chunk = new byte[ln];
                System.arraycopy(tmp, start, chunk, 0, ln);
                System.arraycopy(chunk, 0, out, len, ln);
                len += ln;
                System.arraycopy(chunk, 0, tmp, ti, ln);
                ti += ln;
            }
            if (ti >= 4096) ti = 0;
        }
        byte[] r = new byte[len];
        System.arraycopy(out, 0, r, 0, len);
        return r;
    }

    private static int indexOf0(byte[] d, int from) {
        for (int i = from; i < d.length; i++) if (d[i] == 0) return i;
        return -1;
    }
}
