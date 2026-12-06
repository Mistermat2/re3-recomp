/* A stand-in for SDL2_ttf: RE3 draws no GDI text, so win32hle's font code only
 * needs these to compile. Opening a font fails, so callers fall back. */
#ifndef RE3_SDL_TTF_STUB_H
#define RE3_SDL_TTF_STUB_H
#include <SDL2/SDL.h>
typedef struct TTF_Font TTF_Font;
#define TTF_STYLE_NORMAL    0
#define TTF_STYLE_BOLD      1
#define TTF_STYLE_ITALIC    2
#define TTF_STYLE_UNDERLINE 4
#define TTF_HINTING_NORMAL  0
#define TTF_HINTING_MONO    2
static inline int TTF_Init(void) { return 0; }
static inline int TTF_WasInit(void) { return 1; }
static inline const char *TTF_GetError(void) { return "no SDL_ttf in this build"; }
static inline TTF_Font *TTF_OpenFont(const char *f, int s) { (void)f; (void)s; return NULL; }
static inline TTF_Font *TTF_OpenFontRW(SDL_RWops *r, int c, int s) { if (c && r) SDL_RWclose(r); (void)s; return NULL; }
static inline void TTF_CloseFont(TTF_Font *f) { (void)f; }
static inline int TTF_FontAscent(const TTF_Font *f) { (void)f; return 0; }
static inline int TTF_FontDescent(const TTF_Font *f) { (void)f; return 0; }
static inline int TTF_FontHeight(const TTF_Font *f) { (void)f; return 0; }
static inline const char *TTF_FontFaceFamilyName(const TTF_Font *f) { (void)f; return ""; }
static inline int TTF_GlyphMetrics(TTF_Font *f, Uint16 c, int *a, int *b, int *d, int *e, int *g) {
    (void)f; (void)c; if (a) *a = 0; if (b) *b = 0; if (d) *d = 0; if (e) *e = 0; if (g) *g = 0; return -1; }
static inline void TTF_SetFontHinting(TTF_Font *f, int h) { (void)f; (void)h; }
static inline void TTF_SetFontKerning(TTF_Font *f, int k) { (void)f; (void)k; }
static inline void TTF_SetFontStyle(TTF_Font *f, int s) { (void)f; (void)s; }
static inline int TTF_SizeText(TTF_Font *f, const char *t, int *w, int *h) { (void)f; (void)t; if (w) *w = 0; if (h) *h = 0; return -1; }
static inline int TTF_SizeUTF8(TTF_Font *f, const char *t, int *w, int *h) { return TTF_SizeText(f, t, w, h); }
static inline SDL_Surface *TTF_RenderText_Blended(TTF_Font *f, const char *t, SDL_Color c) { (void)f; (void)t; (void)c; return NULL; }
static inline SDL_Surface *TTF_RenderText_Solid(TTF_Font *f, const char *t, SDL_Color c) { (void)f; (void)t; (void)c; return NULL; }
static inline SDL_Surface *TTF_RenderUTF8_Blended(TTF_Font *f, const char *t, SDL_Color c) { (void)f; (void)t; (void)c; return NULL; }
static inline SDL_Surface *TTF_RenderUTF8_Solid(TTF_Font *f, const char *t, SDL_Color c) { (void)f; (void)t; (void)c; return NULL; }
#endif
