package com.re3thor.setup;

/** Little-endian reads from a byte array. */
final class Le {
    private Le() {}

    static int u8(byte[] d, int p) { return d[p] & 0xFF; }
    static int s16(byte[] d, int p) { return (short) ((d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8); }
    static int u16(byte[] d, int p) { return (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8; }
    static int s32(byte[] d, int p) {
        return (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8 | (d[p + 2] & 0xFF) << 16 | (d[p + 3] & 0xFF) << 24;
    }
    static long u32(byte[] d, int p) { return s32(d, p) & 0xFFFFFFFFL; }
}
