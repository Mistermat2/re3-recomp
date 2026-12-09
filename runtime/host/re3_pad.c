/* re3_pad.c - the Thor's built-in controller (any SDL game controller) as the
 * keyboard the game reads.
 *
 * win32hle's DirectInput has a keyboard and mouse but no joystick, so the pad is
 * turned into key presses: each button stands for one of bio3.ini's [Keyboard]
 * bindings. Which button is which binding follows bio3.ini's own [Gamepad]
 * section (DIJOYSTATE button numbers, read as an XInput-style pad: 0 A, 1 B, 2 X,
 * 3 Y, 4 LB, 5 RB, 6 Back, 7 Start):
 *
 *   d-pad / left stick  Key1-4  arrows       move
 *   A                   KeyD    Space        action / confirm
 *   B                   KeyC    Z            cancel / run
 *   X                   Key6    V
 *   Y                   KeyC    Z            (unbound in bio3.ini: a second cancel)
 *   LB, L2              Key8    B
 *   RB, R2              Key9    S
 *   Back (Select)       Key7    M
 *   Start               KeyA    X
 *   right stick click   KeyB    Q
 *
 * RE3_PADMAP in re3.env overrides it: a comma list of up to 16 virtual-key codes
 * (hex, 0 for none) for A B X Y LB RB Back Start LS RS L2 R2 Up Down Left Right.
 * Buttons that press the same key are OR-ed together.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <SDL2/SDL.h>
#include "win32hle.h"

enum { B_A, B_B, B_X, B_Y, B_LB, B_RB, B_BACK, B_START, B_LS, B_RS, B_L2, B_R2, B_UP, B_DOWN, B_LEFT, B_RIGHT, B_N };

/* virtual key and set-1 scan code of each binding */
static const struct { uint8_t vk, scan; } k_keys[] = {
    { 0x26, 0x48 }, { 0x28, 0x50 }, { 0x25, 0x4B }, { 0x27, 0x4D },   /* arrows */
    { 0x20, 0x39 }, { 0x5A, 0x2C }, { 0x56, 0x2F }, { 0x42, 0x30 },   /* Space Z V B */
    { 0x53, 0x1F }, { 0x4D, 0x32 }, { 0x58, 0x2D }, { 0x51, 0x10 },   /* S M X Q */
    { 0x0D, 0x1C }, { 0x1B, 0x01 },                                   /* Enter Esc */
};
static uint8_t g_map[B_N] = {
    [B_A] = 0x20, [B_B] = 0x5A, [B_X] = 0x56, [B_Y] = 0x5A, [B_LB] = 0x42, [B_RB] = 0x53,
    [B_BACK] = 0x4D, [B_START] = 0x58, [B_LS] = 0, [B_RS] = 0x51, [B_L2] = 0x42, [B_R2] = 0x53,
    [B_UP] = 0x26, [B_DOWN] = 0x28, [B_LEFT] = 0x25, [B_RIGHT] = 0x27,
};

static uint8_t scan_of_vk(uint8_t vk) {
    for (size_t i = 0; i < sizeof k_keys / sizeof k_keys[0]; i++)
        if (k_keys[i].vk == vk) return k_keys[i].scan;
    return 0;
}

#define MAX_PADS 4
static SDL_GameController *g_pads[MAX_PADS];
static uint8_t g_down[256];                 /* the keys the pad holds now */
static unsigned g_polls;
static int g_trace;

static void open_pads(void) {
    for (int i = 0; i < SDL_NumJoysticks(); i++) {
        if (!SDL_IsGameController(i)) continue;
        SDL_JoystickID id = SDL_JoystickGetDeviceInstanceID(i);
        int have = 0, slot = -1;
        for (int j = 0; j < MAX_PADS; j++) {
            if (g_pads[j] && SDL_JoystickInstanceID(SDL_GameControllerGetJoystick(g_pads[j])) == id) have = 1;
            if (g_pads[j] && !SDL_GameControllerGetAttached(g_pads[j])) { SDL_GameControllerClose(g_pads[j]); g_pads[j] = NULL; }
            if (!g_pads[j] && slot < 0) slot = j;
        }
        if (have || slot < 0) continue;
        g_pads[slot] = SDL_GameControllerOpen(i);
        if (g_pads[slot]) fprintf(stderr, "[pad] opened %s\n", SDL_GameControllerName(g_pads[slot]));
    }
}

void re3_actions_poll(void);                           /* re3_hud.c */

/* The on-screen touch controls (TouchPad.java): the pad buttons they hold, 1 << B_*. They
 * press the same keys as the real pad, through the same map. */
static volatile int g_touch;

__attribute__((visibility("default")))
void Java_com_re3thor_game_TouchPad_nativeHold(void *env, void *cls, int bits) {
    (void)env, (void)cls;
    __atomic_store_n(&g_touch, bits, __ATOMIC_RELAXED);
}

static void pad_poll(void) {
    if ((g_polls++ % 60) == 0) open_pads();
    static const SDL_GameControllerButton k_btn[B_N] = {
        SDL_CONTROLLER_BUTTON_A, SDL_CONTROLLER_BUTTON_B, SDL_CONTROLLER_BUTTON_X, SDL_CONTROLLER_BUTTON_Y,
        SDL_CONTROLLER_BUTTON_LEFTSHOULDER, SDL_CONTROLLER_BUTTON_RIGHTSHOULDER, SDL_CONTROLLER_BUTTON_BACK,
        SDL_CONTROLLER_BUTTON_START, SDL_CONTROLLER_BUTTON_LEFTSTICK, SDL_CONTROLLER_BUTTON_RIGHTSTICK,
        SDL_CONTROLLER_BUTTON_INVALID, SDL_CONTROLLER_BUTTON_INVALID,
        SDL_CONTROLLER_BUTTON_DPAD_UP, SDL_CONTROLLER_BUTTON_DPAD_DOWN, SDL_CONTROLLER_BUTTON_DPAD_LEFT,
        SDL_CONTROLLER_BUTTON_DPAD_RIGHT,
    };
    uint8_t want[256] = { 0 };
    for (int j = 0; j < MAX_PADS; j++) {
        SDL_GameController *c = g_pads[j];
        if (!c) continue;
        int held[B_N] = { 0 };
        for (int b = 0; b < B_N; b++)
            if (k_btn[b] != SDL_CONTROLLER_BUTTON_INVALID) held[b] = SDL_GameControllerGetButton(c, k_btn[b]);
        held[B_L2] = SDL_GameControllerGetAxis(c, SDL_CONTROLLER_AXIS_TRIGGERLEFT) > 12000;
        held[B_R2] = SDL_GameControllerGetAxis(c, SDL_CONTROLLER_AXIS_TRIGGERRIGHT) > 12000;
        int x = SDL_GameControllerGetAxis(c, SDL_CONTROLLER_AXIS_LEFTX);
        int y = SDL_GameControllerGetAxis(c, SDL_CONTROLLER_AXIS_LEFTY);
        held[B_LEFT] |= x < -16000, held[B_RIGHT] |= x > 16000;
        held[B_UP] |= y < -16000, held[B_DOWN] |= y > 16000;
        for (int b = 0; b < B_N; b++)
            if (held[b] && g_map[b]) want[g_map[b]] = 1;
    }
    int touch = __atomic_load_n(&g_touch, __ATOMIC_RELAXED);
    for (int b = 0; b < B_N; b++)
        if ((touch >> b & 1) && g_map[b]) want[g_map[b]] = 1;
    for (int vk = 1; vk < 256; vk++) {
        if (want[vk] == g_down[vk]) continue;
        g_down[vk] = want[vk];
        hle_input_key(want[vk], (uint32_t)vk, scan_of_vk((uint8_t)vk));
        if (g_trace) fprintf(stderr, "[pad] vk %02X %s\n", vk, want[vk] ? "down" : "up");
    }
    re3_actions_poll();                                /* the tracker's tap-to-equip, between frames */
}

void re3_pad_init(void) {
    const char *m = getenv("RE3_PADMAP");
    if (m && *m) {
        char buf[256];
        snprintf(buf, sizeof buf, "%s", m);
        int b = 0;
        for (char *t = strtok(buf, ","); t && b < B_N; t = strtok(NULL, ","), b++) g_map[b] = (uint8_t)strtoul(t, NULL, 16);
    }
    g_trace = getenv("RE3_PADTRACE") != NULL;
    if (SDL_InitSubSystem(SDL_INIT_GAMECONTROLLER) != 0) { fprintf(stderr, "[pad] SDL: %s\n", SDL_GetError()); return; }
    open_pads();
    hle_screen_poll_hook = pad_poll;
    fprintf(stderr, "[pad] %d joystick(s)\n", SDL_NumJoysticks());
}
