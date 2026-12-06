/* re3_hud.c - what the bottom-screen tracker shows, read straight from the game's
 * memory.
 *
 * The lifted game keeps the GOG exe's memory layout (guest VA + g_mem_base), so the
 * addresses the companion's re3hud.exe reads from the PC game (re3-thor-companion,
 * docs/addresses.md) are the same here. The Java side (com.re3thor.hud.NativeState)
 * asks for a snapshot about 15 times a second and gets the same JSON line re3hud
 * sent, so the companion's GameState parser and map view are used unchanged.
 */
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <jni.h>
#include "win32hle.h"
#include "recomp_types.h"

#define A_GAME_STATE  0xA5C880u
#define A_MODE        0xA5CBF8u
#define A_POS_X       0xA5CC28u
#define A_POS_Y       0xA5CC2Cu
#define A_POS_Z       0xA5CC30u
#define A_FACING      0xA5CC62u
#define A_HP          0xA5CCC0u
#define A_PFLAGS      0xA5CCC6u   /* u32 player flags: 0x200 poison */
#define A_STAGE       0xA61FA6u
#define A_ROOM        0xA61FA8u
#define A_CAMERA      0xA61FAAu
#define A_SLOTS       0xA62164u
#define A_EQUIP       0xA6228Cu   /* u8 equipped slot, u8 equipped item id */
#define A_SLOT_COUNT  0xA6228Eu
#define A_ITEM_FLG7   0xA62038u
#define A_ITEM_FLG8   0xA62058u
#define ITEM_FLG_LEN  36

/* Script flag groups the rooms test before placing an item (see re3hud.c), and the door locks. */
static const struct { int group; uint32_t addr; int len; } k_groups[] = {
    { 0, 0xA5C880u, 32 }, { 3, 0xA61FD0u, 32 }, { 4, 0xA61FF0u, 8 }, { 7, 0xA62038u, 32 }, { 48, 0xA625DCu, 32 },
    /* door locks: bit n set once lock n is open (door function 0x45B430; lock numbers 0-63) */
    { 9, 0xA620FCu, 8 },
};

volatile int g_re3_booted;   /* re3_main.c: set once the exe is mapped */

static void rd(uint32_t va, void *out, size_t n) {
    for (size_t i = 0; i < n; i++) ((uint8_t *)out)[i] = MEM8(va + (uint32_t)i);
}

/* One JSON object in re3hud's format, or {"game":false} before the exe is mapped. */
static int snapshot(char *out, int cap) {
    if (!g_re3_booted) return snprintf(out, cap, "{\"game\":false}");
    int16_t hp, stage, room, camera, facing;
    int32_t x, y, z;
    uint32_t pflags;
    uint8_t mode, equip[2], slot_count, slots[40], gs[4], flags[ITEM_FLG_LEN], grp[32];
    rd(A_HP, &hp, 2), rd(A_STAGE, &stage, 2), rd(A_ROOM, &room, 2), rd(A_CAMERA, &camera, 2);
    rd(A_FACING, &facing, 2), rd(A_POS_X, &x, 4), rd(A_POS_Y, &y, 4), rd(A_POS_Z, &z, 4);
    rd(A_MODE, &mode, 1), rd(A_SLOT_COUNT, &slot_count, 1), rd(A_EQUIP, equip, 2), rd(A_PFLAGS, &pflags, 4);
    rd(A_GAME_STATE, gs, 4);
    int n = slot_count >= 8 && slot_count <= 10 ? slot_count : 8;
    rd(A_SLOTS, slots, (size_t)n * 4);
    /* the same rule as the game's item_aot_set handler (0x46B7A0) */
    rd(stage >= 2 && !(gs[0] & 0x80) ? A_ITEM_FLG8 : A_ITEM_FLG7, flags, ITEM_FLG_LEN);

    int len = snprintf(out, cap,
        "{\"stage\":%d,\"room\":%d,\"camera\":%d,\"mode\":%u,\"hp\":%d,"
        "\"pos\":[%d,%d,%d],\"facing\":%d,\"game_state\":\"%02x%02x%02x%02x\",\"equip\":[%u,%u],\"pflags\":%u,\"slots\":[",
        stage, room & 0xFF, camera, mode, hp, x, y, z, facing & 0xFFF, gs[0], gs[1], gs[2], gs[3],
        equip[0], equip[1], pflags);
    for (int i = 0; i < n && len < cap - 32; i++)
        len += snprintf(out + len, cap - len, "%s[%u,%u]", i ? "," : "", slots[i * 4], slots[i * 4 + 1]);
    len += snprintf(out + len, cap - len, "],\"item_flags\":\"");
    for (int i = 0; i < ITEM_FLG_LEN && len < cap - 8; i++) len += snprintf(out + len, cap - len, "%02x", flags[i]);
    len += snprintf(out + len, cap - len, "\",\"flags\":{");
    for (size_t g = 0; g < sizeof k_groups / sizeof k_groups[0] && len < cap - 80; g++) {
        rd(k_groups[g].addr, grp, (size_t)k_groups[g].len);
        len += snprintf(out + len, cap - len, "%s\"%d\":\"", g ? "," : "", k_groups[g].group);
        for (int i = 0; i < k_groups[g].len; i++) len += snprintf(out + len, cap - len, "%02x", grp[i]);
        len += snprintf(out + len, cap - len, "\"");
    }
    len += snprintf(out + len, cap - len, "}");
    /* demo: the system flag the attract demo sets after loading Pdemo0x.dat (0x451887;
     * room loading tests it at 0x42B0EF to replay the demo's input). pickups: item flags
     * set in both pickup sets; 0 at the start of a new game. */
    uint32_t sys = (uint32_t)gs[0] | (uint32_t)gs[1] << 8 | (uint32_t)gs[2] << 16 | (uint32_t)gs[3] << 24;
    int pickups = 0;
    for (uint32_t a = A_ITEM_FLG7; a < A_ITEM_FLG8 + ITEM_FLG_LEN; a++) pickups += __builtin_popcount(MEM8(a));
    len += snprintf(out + len, cap - len, ",\"demo\":%s,\"pickups\":%d}", sys & 0x10000000u ? "true" : "false", pickups);
    return len;
}

JNIEXPORT jstring JNICALL Java_com_re3thor_hud_NativeState_snapshot(JNIEnv *env, jclass cls) {
    (void)cls;
    char line[2048];
    int n = snapshot(line, sizeof line);
    if (n <= 0 || n >= (int)sizeof line) snprintf(line, sizeof line, "{\"game\":false}");
    return (*env)->NewStringUTF(env, line);
}

/* The status screen's heartbeat, as the game draws it (0x4DE470): for each condition
 * (fine, caution, caution low, danger, poison, virus) a colour <r g b, fade r g b> at
 * 0x530D6C and a 74-column waveform <u8 y, u8 height> through pointers at 0x530D90.
 * Read from the running game, so the app carries none of the game's data:
 * 6 x 6 colour bytes, then 6 x 148 waveform bytes; null before boot. */
#define A_ECG_COLOURS 0x530D6Cu
#define A_ECG_WAVES   0x530D90u
#define ECG_COLUMNS   74
JNIEXPORT jbyteArray JNICALL Java_com_re3thor_hud_NativeState_heartbeat(JNIEnv *env, jclass cls) {
    (void)cls;
    if (!g_re3_booted) return NULL;
    jbyte b[6 * 6 + 6 * ECG_COLUMNS * 2];
    for (int i = 0; i < 36; i++) b[i] = (jbyte)MEM8(A_ECG_COLOURS + i);
    for (int s = 0; s < 6; s++) {
        uint32_t w = MEM32(A_ECG_WAVES + 4 * s);
        if (w < 0x400000u || w >= 0x667000u) return NULL;
        for (int i = 0; i < ECG_COLUMNS * 2; i++) b[36 + s * ECG_COLUMNS * 2 + i] = (jbyte)MEM8(w + i);
    }
    jbyteArray a = (*env)->NewByteArray(env, (jsize)sizeof b);
    if (a) (*env)->SetByteArrayRegion(env, a, 0, (jsize)sizeof b, b);
    return a;
}
