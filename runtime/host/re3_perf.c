/*
 * The frame counter behind OPTIONS > PERFORMANCE (PerfOverlay.java): new frames shown a second,
 * the average and longest time between them, and the time spent drawing a frame (the 3D
 * rasteriser's work, its texture caches included; the rest of a frame is the game's own logic
 * and waiting for the next one). Fed by pcrecomp's presenter (hle_screen_fresh_hook, patch
 * 0006) on the game's thread for each new frame shown; the overlay takes the totals twice a
 * second.
 */
#include <jni.h>
#include <pthread.h>
#include <time.h>
#include "win32hle.h"

extern double g_prof_tex_ms, g_prof_flush_ms;            /* d3d_raster.c: ms remaking textures, drawing */

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_frames;
static double g_interval, g_draw, g_worst, g_since = -1;

static double now_s(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec + ts.tv_nsec / 1e9;
}

static void on_fresh(int flip) {
    static double last = -1, drawn, flipped = -10;
    double t = now_s();
    /* A game that flips (RE2) also changes the front between flips: its frames are its flips.
     * One that only copies to the front (RE3) has a frame for each change. */
    if (flip) flipped = t;
    else if (t - flipped < 1.0) return;
    double d = g_prof_tex_ms + g_prof_flush_ms;
    double draw = d >= drawn ? d - drawn : d;            /* HLE_D3DFPS resets the totals every 5 s */
    drawn = d;
    double interval = last < 0 ? -1 : t - last;
    last = t;
    if (interval < 0 || interval > 1.0) return;          /* the first, or after a load or a pause */
    pthread_mutex_lock(&g_lock);
    g_frames++;
    g_interval += interval, g_draw += draw;
    if (interval > g_worst) g_worst = interval;
    pthread_mutex_unlock(&g_lock);
}

__attribute__((constructor)) static void perf_init(void) { hle_screen_fresh_hook = on_fresh; }

/* Since the last call: { frames a second, average frame ms, longest frame ms, drawing ms a frame }.
 * No frames (a load, a pause): all 0. The first call only starts the count. */
JNIEXPORT jfloatArray JNICALL Java_com_re3thor_game_PerfOverlay_nativeTake(JNIEnv *env, jclass cls) {
    (void)cls;
    float v[4] = { 0, 0, 0, 0 };
    double t = now_s();
    pthread_mutex_lock(&g_lock);
    if (g_since >= 0 && g_frames > 0 && g_interval > 0) {
        v[0] = (float)(g_frames / g_interval);           /* from the frames' own times: 7 or 8 in half a second is not 14 or 16 */
        v[1] = (float)(g_interval / g_frames * 1000);
        v[2] = (float)(g_worst * 1000);
        v[3] = (float)(g_draw / g_frames);
    }
    g_frames = 0, g_interval = g_draw = g_worst = 0, g_since = t;
    pthread_mutex_unlock(&g_lock);
    jfloatArray a = (*env)->NewFloatArray(env, 4);
    if (a) (*env)->SetFloatArrayRegion(env, a, 0, 4, v);
    return a;
}
