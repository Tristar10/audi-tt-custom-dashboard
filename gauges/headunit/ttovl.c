/*
 * ttovl: native overlay for the TT cockpit (QNX 6.5, MIB2 High, NVIDIA display manager).
 *
 * ovl2 (2026-12-06, user: "make that bar like our rev gauge bar and lay that on top"): draws the
 * telemetry view's lit rev strip on its own display-manager window (displayable 61, above the HMI's
 * 16), from ovl-strip.rgba made in the simulator with the jar's own layout code (SimOvl, format TTS4):
 *   - the lit picture (ice white warming to sakura pink) or, from the shift point, the all-red one,
 *     cut at the same x as the jar (TeleStrip.cutX), flashing with the jar's shift lights;
 *   - the white edge where the fill ends;
 *   - a sliver of the track beside a dark number that sticks out past the cut (the jar keeps its
 *     light numbers on, so its light one would show there);
 *   - the shift point's red cut where the lit picture covers the jar's;
 *   - the numbers: dark once the rpm is past k*1000; light only where the lit picture covers one.
 * The jar (tele57) leaves out its own lit strip, edge and dark numbers while /tmp/tt-ovl-strip exists
 * (ttovl.sh makes and removes it); its track, ticks, red zone and light numbers stay underneath.
 *
 * rpm (ovl3, with -u): live from the jar (TeleOvl, tele58) over UDP on 127.0.0.1 - each rpm the
 * board sends, passed on by the jar's receive thread as it arrives, plus the jar's heartbeat each
 * tick (view showing, link, demo sweep, shift point for the gear). Blank while the view is off, the
 * link is down or nothing came for 1.5 s. With the demo sweep (or without -u) ttovl runs the jar's
 * sweep itself (TeleLink.sweepRpm, 1st gear) on the same wall clock as the jar (CLOCK_REALTIME =
 * System.currentTimeMillis). The flash phase is the jar's ((ms / 100) % 2).
 *
 * Kept light on purpose (user: optimise, no unnecessary work): the textures are uploaded once; a
 * frame is only drawn and swapped when what it shows changes (cut, picture, edge, numbers); only the
 * strip's rectangle is cleared and drawn (scissor) after the first frames; nearest filtering; one
 * shader; no per-frame allocation or file access. -r draws every frame (for comparison).
 *
 *   ttovl [-d ID] [-W W] [-H H] [-a 0|1] [-t SEC] [-l LOG] [-f FILE] [-s SHIFT] [-L MS] [-r] [-u PORT] [-F FILE]
 *     -d  displayable id, default 61 (layer list: dmdt dc 905 61 16 19; dmdt sc 0 905)
 *     -W -H  window size, default 1440 x 542 (the HMI layer's size)
 *     -a  1 = 8-bit alpha channel (default), 0 = dmminimal's exact config (no alpha)
 *     -t  stop after SEC seconds, default 120, 0 = until Ctrl-C
 *     -u  live rpm from the jar on this UDP port (tele58: 49171)
 *     -F  switch file to keep fresh every second while drawing (the jar's /tmp/tt-ovl-strip), removed at the end
 *     -l  log file, default /tmp/ttovl.log ("-" for none)
 *     -f  strip file, default /tmp/ovl-strip.rgba
 *     -s  shift point, default 6000 (the sweep runs in 1st gear; ttovl.sh reads the jar's setting)
 *     -L  draw the sweep this many ms ahead (display lead), default 0
 *     -r  redraw every frame
 *
 * No link-time dependency on the NVIDIA libraries (dlopen), so it builds with the plain QNX 6.5
 * toolchain. Same LD_LIBRARY_PATH as dmminimal (ttovl.sh sets it).
 *
 * PC check: gcc -DPCTEST ttovl.c -o ttovl-pc; ttovl-pc FILE BASE.rgb RPM SHIFT MS OUT.rgb composites
 * one frame in software with the same look logic over a simulator frame (1440 x 540 RGB).
 */
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#ifndef PCTEST
#include <dlfcn.h>
#include <fcntl.h>
#include <utime.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <sys/time.h>
#endif

/* ---- strip file (TTS4) and the look logic, shared with the PC check ---- */

typedef struct {
    int k, x, y, w, h;
    unsigned char *dark, *light; /* premultiplied RGBA */
    unsigned int tdark, tlight;
} Num;

static int sx0, sy0, sw, sh;           /* strip pictures' box in window pixels */
static unsigned char *pic_lit, *pic_red, *pic_track;
static Num nums[16];
static int nnum;
static int tmax;
static short *tab;                     /* per rpm 0..tmax: cut, edge x, edge y, edge h (0 = none) */
static int bx0, by0, bx1, by1;         /* everything ttovl can draw: strip, sprites, edges */
typedef struct {
    int x, y, w, h;
    unsigned char rgba[4];             /* premultiplied */
    unsigned int tex;
} Mark;
static Mark marks[4];                  /* drawn by the jar over its lit strip: the shift point's red cut */
static int nmark;

typedef struct {
    int rpm, cut, pic, ex, ey, eh;     /* pic: 0 none, 1 lit, 2 red */
    unsigned int dark, light, mark;    /* bit i = nums[i] / marks[i] */
    unsigned int patch;                /* bit i: track over the jar's light number right of the cut */
} Look;

static FILE *logfp;

static void say(const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
    fflush(stdout);
    if (logfp) {
        va_start(ap, fmt);
        vfprintf(logfp, fmt, ap);
        va_end(ap);
        fflush(logfp);
    }
}

static unsigned char *fbuf;
static long flen, fpos;

static int rd32(void)
{
    if (fpos + 4 > flen) {
        say("ttovl: strip file too short\n");
        exit(2);
    }
    unsigned char *p = fbuf + fpos;
    fpos += 4;
    return (int) ((unsigned) p[0] << 24 | (unsigned) p[1] << 16 | (unsigned) p[2] << 8 | p[3]);
}

static short rd16(void)
{
    unsigned char *p = fbuf + fpos;
    fpos += 2;
    return (short) (p[0] << 8 | p[1]);
}

static unsigned char *take(long n)
{
    if (fpos + n > flen) {
        say("ttovl: strip file too short\n");
        exit(2);
    }
    unsigned char *p = fbuf + fpos;
    fpos += n;
    return p;
}

static void grow(int x0, int y0, int x1, int y1)
{
    if (x0 < bx0) bx0 = x0;
    if (y0 < by0) by0 = y0;
    if (x1 > bx1) bx1 = x1;
    if (y1 > by1) by1 = y1;
}

static void load(const char *name)
{
    FILE *f = fopen(name, "rb");
    if (!f) {
        say("ttovl: cannot open %s\n", name);
        exit(2);
    }
    fseek(f, 0, SEEK_END);
    flen = ftell(f);
    fseek(f, 0, SEEK_SET);
    fbuf = malloc(flen);
    if (!fbuf || fread(fbuf, 1, flen, f) != (size_t) flen) {
        say("ttovl: cannot read %s\n", name);
        exit(2);
    }
    fclose(f);
    if (flen < 4 || memcmp(fbuf, "TTS4", 4)) {
        say("ttovl: %s is not a TTS4 strip file\n", name);
        exit(2);
    }
    fpos = 4;
    sx0 = rd32();
    sy0 = rd32();
    sw = rd32();
    sh = rd32();
    pic_lit = take((long) sw * sh * 4);
    pic_red = take((long) sw * sh * 4);
    pic_track = take((long) sw * sh * 4);
    bx0 = sx0; by0 = sy0; bx1 = sx0 + sw; by1 = sy0 + sh;
    nnum = rd32();
    if (nnum < 0 || nnum > 16) {
        say("ttovl: bad number count %d\n", nnum);
        exit(2);
    }
    for (int i = 0; i < nnum; i++) {
        Num *n = &nums[i];
        n->k = rd32();
        n->x = rd32();
        n->y = rd32();
        n->w = rd32();
        n->h = rd32();
        n->dark = take((long) n->w * n->h * 4);
        n->light = take((long) n->w * n->h * 4);
        grow(n->x, n->y, n->x + n->w, n->y + n->h);
    }
    tmax = rd32();
    if (tmax < 1000 || tmax > 20000) {
        say("ttovl: bad table size %d\n", tmax);
        exit(2);
    }
    tab = malloc((tmax + 1) * 4 * sizeof(short));
    if (!tab || fpos + (long) (tmax + 1) * 8 > flen) {
        say("ttovl: strip file too short\n");
        exit(2);
    }
    for (int r = 0; r <= tmax; r++) {
        for (int j = 0; j < 4; j++) {
            tab[4 * r + j] = rd16();
        }
        if (tab[4 * r + 3] > 0) {
            grow(tab[4 * r + 1], tab[4 * r + 2], tab[4 * r + 1] + 3, tab[4 * r + 2] + tab[4 * r + 3]);
        }
    }
    nmark = rd32();
    if (nmark < 0 || nmark > 4) {
        say("ttovl: bad mark count %d\n", nmark);
        exit(2);
    }
    for (int i = 0; i < nmark; i++) {
        Mark *m = &marks[i];
        m->x = rd32();
        m->y = rd32();
        m->w = rd32();
        m->h = rd32();
        unsigned int c = (unsigned int) rd32();
        unsigned int a = c & 0xFF;
        m->rgba[0] = (unsigned char) ((c >> 24) * a / 255);
        m->rgba[1] = (unsigned char) (((c >> 16) & 0xFF) * a / 255);
        m->rgba[2] = (unsigned char) (((c >> 8) & 0xFF) * a / 255);
        m->rgba[3] = (unsigned char) a;
        grow(m->x, m->y, m->x + m->w, m->y + m->h);
    }
    say("ttovl: strip %d,%d %dx%d, %d numbers, table 0..%d rpm, %d marks, drawn box %d,%d-%d,%d\n",
        sx0, sy0, sw, sh, nnum, tmax, nmark, bx0, by0, bx1, by1);
}

/*
 * The part of a box (x, y, w, h) under ttovl's white edge and right of the picture's cut (the part
 * left of the cut is under the picture). r = {x0, y0, x1, y1}; returns 0 when there is none.
 */
static int edge_part(const Look *L, int x, int y, int w, int h, int *r)
{
    if (!L->eh) return 0;
    int x0 = L->ex > L->cut ? L->ex : L->cut;
    if (L->pic == 0) x0 = L->ex;
    if (x0 < x) x0 = x;
    int x1 = L->ex + 3 < x + w ? L->ex + 3 : x + w;
    int y0 = L->ey > y ? L->ey : y;
    int y1 = L->ey + L->eh < y + h ? L->ey + L->eh : y + h;
    if (x1 <= x0 || y1 <= y0) return 0;
    if (r) { r[0] = x0; r[1] = y0; r[2] = x1; r[3] = y1; }
    return 1;
}

/* What the jar's TeleLayout shows for this rpm (painted strip), as ttovl draws it. */
static void look_at(int rpm, int shift, long long ms, Look *L)
{
    if (rpm < 0) rpm = 0;
    if (rpm > tmax) rpm = tmax;
    int over = rpm >= shift;
    int on = !(over && (ms / 100) % 2 != 0);   /* blink = (now / 100) % 2 == 0 */
    const short *t = tab + 4 * rpm;
    L->rpm = rpm;
    L->cut = t[0];
    L->pic = on && t[0] > sx0 ? (over ? 2 : 1) : 0;
    L->eh = on && t[3] > 0 ? t[3] : 0;
    L->ex = L->eh ? t[1] : 0;
    L->ey = L->eh ? t[2] : 0;
    L->dark = 0;
    L->light = 0;
    L->mark = 0;
    L->patch = 0;
    /* the jar draws its red cut and light numbers over its lit strip and edge: where ttovl's
       picture or edge covers one, ttovl draws it again on top, in the jar's order */
    for (int i = 0; i < nnum; i++) {
        const Num *n = &nums[i];
        if (L->pic && rpm > n->k * 1000) {
            L->dark |= 1u << i;
            if (n->x + n->w > L->cut) {
                /* the jar keeps its light numbers on (tele57): right of the cut, its light one would
                   show beside the dark one; a sliver of the track covers it first */
                L->patch |= 1u << i;
            }
        } else if (L->pic && (n->x < L->cut || edge_part(L, n->x, n->y, n->w, n->h, NULL))) {
            L->light |= 1u << i;
        }
    }
    for (int i = 0; i < nmark; i++) {
        const Mark *m = &marks[i];
        int hit = (L->pic && L->cut > m->x) || edge_part(L, m->x, m->y, m->w, m->h, NULL);
        for (int j = 0; j < nnum && !hit; j++) {
            const Num *n = &nums[j];
            hit = (L->patch & (1u << j)) && m->x < n->x + n->w && m->x + m->w > L->cut && m->y < n->y + n->h && m->y + m->h > n->y;
        }
        if (hit) {
            L->mark |= 1u << i;
        }
    }
}

#ifndef PCTEST /* the frame loop's helpers (the PC check draws one look) */
static int same(const Look *a, const Look *b)
{
    return a->cut == b->cut && a->pic == b->pic && a->ex == b->ex && a->ey == b->ey && a->eh == b->eh
        && a->dark == b->dark && a->light == b->light && a->mark == b->mark && a->patch == b->patch;
}

/* Same as TeleLink.sweepRpm (tele54): 5 s cycle, on the wall clock. */
static int sweep_rpm(long long now)
{
    long c = (long) (now % 5000LL);
    if (c < 1200) return 1500;
    c -= 1200;
    if (c < 1080) return (int) (1500 + c * 5);
    c -= 1080;
    if (c < 1000) return 6800 + (int) (c % 100) * 3 / 2;
    c -= 1000;
    if (c < 600) return (int) (6900 - c * 9);
    return 1500;
}

static long long wall_ms(void)
{
    struct timespec t;
    clock_gettime(CLOCK_REALTIME, &t);
    return t.tv_sec * 1000LL + t.tv_nsec / 1000000L;
}

static long long mono_us(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000000LL + t.tv_nsec / 1000L;
}

#endif

#ifdef PCTEST
/* ---- PC check: the same look, composited in software over a simulator frame ---- */

static void over_px(unsigned char *d, const unsigned char *s)
{
    int a = s[3];
    for (int c = 0; c < 3; c++) {
        int v = s[c] + d[c] * (255 - a) / 255;
        d[c] = v > 255 ? 255 : v;
    }
}

static void blit_in(unsigned char *rgb, int W, int H, const unsigned char *src, int sx, int sy, int w, int h,
                    int x0, int y0, int x1, int y1)
{
    for (int y = y0 - sy; y < y1 - sy && y < h; y++) {
        for (int x = x0 - sx; x < x1 - sx && x < w; x++) {
            int X = sx + x, Y = sy + y;
            if (x >= 0 && y >= 0 && X >= 0 && X < W && Y >= 0 && Y < H) {
                over_px(rgb + 3 * (Y * W + X), src + 4 * (y * w + x));
            }
        }
    }
}

static void blit(unsigned char *rgb, int W, int H, const unsigned char *src, int sx, int sy, int w, int h, int cw)
{
    for (int y = 0; y < h; y++) {
        for (int x = 0; x < cw && x < w; x++) {
            int X = sx + x, Y = sy + y;
            if (X >= 0 && X < W && Y >= 0 && Y < H) {
                over_px(rgb + 3 * (Y * W + X), src + 4 * (y * w + x));
            }
        }
    }
}

int main(int argc, char **argv)
{
    if (argc < 7) {
        fprintf(stderr, "usage: ttovl-pc FILE BASE.rgb RPM SHIFT MS OUT.rgb\n");
        return 2;
    }
    load(argv[1]);
    const int W = 1440, H = 540;
    unsigned char *rgb = malloc(W * H * 3);
    FILE *f = fopen(argv[2], "rb");
    if (!f || fread(rgb, 1, W * H * 3, f) != (size_t) (W * H * 3)) {
        fprintf(stderr, "bad base\n");
        return 1;
    }
    fclose(f);
    Look L;
    look_at(atoi(argv[3]), atoi(argv[4]), atoll(argv[5]), &L);
    if (L.pic) {
        blit(rgb, W, H, L.pic == 2 ? pic_red : pic_lit, sx0, sy0, sw, sh, L.cut - sx0);
    }
    for (int i = 0; i < nnum; i++) {
        if (L.patch & (1u << i)) {
            const Num *n = &nums[i];
            blit_in(rgb, W, H, pic_track, sx0, sy0, sw, sh, L.cut > n->x ? L.cut : n->x, n->y, n->x + n->w, n->y + n->h);
        }
    }
    for (int y = 0; y < L.eh; y++) {
        for (int x = 0; x < 3; x++) {
            unsigned char *d = rgb + 3 * ((L.ey + y) * W + L.ex + x);
            d[0] = d[1] = d[2] = 255;
        }
    }
    for (int i = 0; i < nmark; i++) {
        for (int y = 0; L.mark & (1u << i) && y < marks[i].h; y++) {
            for (int x = 0; x < marks[i].w; x++) {
                over_px(rgb + 3 * ((marks[i].y + y) * W + marks[i].x + x), marks[i].rgba);
            }
        }
    }
    for (int i = 0; i < nnum; i++) {
        if (L.dark & (1u << i)) blit(rgb, W, H, nums[i].dark, nums[i].x, nums[i].y, nums[i].w, nums[i].h, nums[i].w);
        if (L.light & (1u << i)) {
            const Num *n = &nums[i];
            int r[4];
            if (L.pic) blit_in(rgb, W, H, n->light, n->x, n->y, n->w, n->h, n->x, n->y, L.cut, n->y + n->h);
            if (edge_part(&L, n->x, n->y, n->w, n->h, r)) blit_in(rgb, W, H, n->light, n->x, n->y, n->w, n->h, r[0], r[1], r[2], r[3]);
        }
    }
    f = fopen(argv[6], "wb");
    fwrite(rgb, 1, W * H * 3, f);
    fclose(f);
    printf("rpm %d: cut %d pic %d edge %d,%d h %d dark %x light %x\n", L.rpm, L.cut, L.pic, L.ex, L.ey, L.eh, L.dark, L.light);
    return 0;
}

#else
/* ---- the car: EGL + GLES2 through the stock display libraries ---- */

typedef void *EGLDisplay;
typedef void *EGLConfig;
typedef void *EGLSurface;
typedef void *EGLContext;
typedef void *NativeWindowType;
typedef int EGLint;
typedef unsigned int EGLBoolean;
typedef unsigned int GLenum;
typedef unsigned int GLuint;
typedef int GLint;
typedef int GLsizei;
typedef float GLfloat;
typedef unsigned int GLbitfield;
typedef char GLchar;

#define EGL_ALPHA_SIZE 0x3021
#define EGL_BLUE_SIZE 0x3022
#define EGL_GREEN_SIZE 0x3023
#define EGL_RED_SIZE 0x3024
#define EGL_DEPTH_SIZE 0x3025
#define EGL_SAMPLES 0x3031
#define EGL_SAMPLE_BUFFERS 0x3032
#define EGL_NONE 0x3038
#define EGL_RENDERABLE_TYPE 0x3040
#define EGL_OPENGL_ES2_BIT 4
#define EGL_CONTEXT_CLIENT_VERSION 0x3098
#define GL_COLOR_BUFFER_BIT 0x4000
#define GL_TRIANGLE_STRIP 5
#define GL_FLOAT 0x1406
#define GL_VERTEX_SHADER 0x8B31
#define GL_FRAGMENT_SHADER 0x8B30
#define GL_COMPILE_STATUS 0x8B81
#define GL_LINK_STATUS 0x8B82
#define GL_BLEND 0x0BE2
#define GL_ONE 1
#define GL_ONE_MINUS_SRC_ALPHA 0x0303
#define GL_SCISSOR_TEST 0x0C11
#define GL_TEXTURE_2D 0x0DE1
#define GL_TEXTURE0 0x84C0
#define GL_RGBA 0x1908
#define GL_UNSIGNED_BYTE 0x1401
#define GL_TEXTURE_MAG_FILTER 0x2800
#define GL_TEXTURE_MIN_FILTER 0x2801
#define GL_TEXTURE_WRAP_S 0x2802
#define GL_TEXTURE_WRAP_T 0x2803
#define GL_NEAREST 0x2600
#define GL_CLAMP_TO_EDGE 0x812F
#define GL_UNPACK_ALIGNMENT 0x0CF5
#define GL_DEPTH_TEST 0x0B71
#define GL_DITHER 0x0BD0

static int (*display_init)(int *, int *);
static int (*display_create_window)(EGLDisplay, EGLConfig, int, int, int, NativeWindowType *, void **);
static int (*display_destroy_window)(void *);
static int (*display_deinit)(void);
static EGLDisplay (*eglGetDisplay)(void *);
static EGLBoolean (*eglInitialize)(EGLDisplay, EGLint *, EGLint *);
static EGLBoolean (*eglChooseConfig)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *);
static EGLSurface (*eglCreateWindowSurface)(EGLDisplay, EGLConfig, NativeWindowType, const EGLint *);
static EGLContext (*eglCreateContext)(EGLDisplay, EGLConfig, EGLContext, const EGLint *);
static EGLBoolean (*eglMakeCurrent)(EGLDisplay, EGLSurface, EGLSurface, EGLContext);
static EGLBoolean (*eglSwapBuffers)(EGLDisplay, EGLSurface);
static EGLBoolean (*eglSwapInterval)(EGLDisplay, EGLint);
static EGLBoolean (*eglDestroySurface)(EGLDisplay, EGLSurface);
static EGLBoolean (*eglDestroyContext)(EGLDisplay, EGLContext);
static EGLBoolean (*eglTerminate)(EGLDisplay);
static EGLint (*eglGetError)(void);
static void (*glViewport)(GLint, GLint, GLsizei, GLsizei);
static void (*glClearColor)(GLfloat, GLfloat, GLfloat, GLfloat);
static void (*glClear)(GLbitfield);
static GLuint (*glCreateShader)(GLenum);
static void (*glShaderSource)(GLuint, GLsizei, const GLchar **, const GLint *);
static void (*glCompileShader)(GLuint);
static void (*glGetShaderiv)(GLuint, GLenum, GLint *);
static GLuint (*glCreateProgram)(void);
static void (*glAttachShader)(GLuint, GLuint);
static void (*glBindAttribLocation)(GLuint, GLuint, const GLchar *);
static void (*glLinkProgram)(GLuint);
static void (*glGetProgramiv)(GLuint, GLenum, GLint *);
static void (*glUseProgram)(GLuint);
static GLint (*glGetUniformLocation)(GLuint, const GLchar *);
static void (*glUniform1i)(GLint, GLint);
static void (*glVertexAttribPointer)(GLuint, GLint, GLenum, unsigned char, GLsizei, const void *);
static void (*glEnableVertexAttribArray)(GLuint);
static void (*glDrawArrays)(GLenum, GLint, GLsizei);
static void (*glEnable)(GLenum);
static void (*glDisable)(GLenum);
static void (*glBlendFunc)(GLenum, GLenum);
static void (*glScissor)(GLint, GLint, GLsizei, GLsizei);
static void (*glGenTextures)(GLsizei, GLuint *);
static void (*glBindTexture)(GLenum, GLuint);
static void (*glTexParameteri)(GLenum, GLenum, GLint);
static void (*glTexImage2D)(GLenum, GLint, GLint, GLsizei, GLsizei, GLint, GLenum, GLenum, const void *);
static void (*glPixelStorei)(GLenum, GLint);
static void (*glActiveTexture)(GLenum);

static volatile sig_atomic_t stop;

static void *sym(void *lib, const char *libname, const char *name, int required)
{
    void *p = lib ? dlsym(lib, name) : NULL;
    if (!p && required) {
        say("ttovl: %s has no %s\n", libname, name);
        exit(2);
    }
    return p;
}

#define SYM(lib, name, var, req) (*(void **) &(var) = sym(lib, #lib, name, req))

static void *open_lib(const char *name)
{
    void *h = dlopen(name, RTLD_NOW | RTLD_GLOBAL);
    if (!h) {
        say("ttovl: dlopen %s failed: %s\n", name, dlerror());
        exit(2);
    }
    return h;
}

static void on_signal(int s)
{
    (void) s;
    stop = 1;
}

/*
 * ovl3: the jar's live feed (TeleOvl, tele58), UDP on 127.0.0.1. Packet "TOV1", rpm (-1 = state
 * only), shift point, flags (1 link, 2 view showing, 4 demo sweep), 16 bytes big-endian.
 */
#define FEED_LINK 1
#define FEED_SHOW 2
#define FEED_DEMO 4
static int feed_fd = -1;
static int feed_rpm, feed_shift = 6000, feed_flags, feed_n;
static long long feed_at;       /* mono_us of the last packet; 0 = none yet */
static long long feed_rpm_at;   /* mono_us of the last packet that carried an rpm */

static int feed_open(int port)
{
    struct sockaddr_in a;
    int fd = socket(AF_INET, SOCK_DGRAM, 0);
    if (fd < 0) return -1;
    memset(&a, 0, sizeof a);
    a.sin_family = AF_INET;
    a.sin_port = htons((unsigned short) port);
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(fd, (struct sockaddr *) &a, sizeof a) < 0) {
        close(fd);
        return -1;
    }
    fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) | O_NONBLOCK);
    return fd;
}

static int be32(const unsigned char *b)
{
    return (int) ((unsigned) b[0] << 24 | (unsigned) b[1] << 16 | (unsigned) b[2] << 8 | b[3]);
}

/* Takes every waiting packet (the newest wins); 1 when a new rpm came. */
static int feed_poll(void)
{
    unsigned char b[64];
    int got = 0;
    for (;;) {
        ssize_t n = recv(feed_fd, b, sizeof b, 0);
        if (n < 0) break;
        if (n < 16 || memcmp(b, "TOV1", 4)) continue;
        long long now = mono_us();
        int r = be32(b + 4);
        feed_shift = be32(b + 8);
        feed_flags = be32(b + 12);
        feed_at = now;
        feed_n++;
        if (r >= 0) {
            feed_rpm = r;
            feed_rpm_at = now;
            got = 1;
        }
    }
    return got;
}

/* Waits up to ms for a packet (idle loop), instead of a plain sleep: a new rpm is drawn at once. */
static void feed_wait(int ms)
{
    fd_set s;
    struct timeval tv;
    FD_ZERO(&s);
    FD_SET(feed_fd, &s);
    tv.tv_sec = 0;
    tv.tv_usec = ms * 1000;
    select(feed_fd + 1, &s, NULL, NULL, &tv);
}

static GLuint shader(GLenum type, const char *src)
{
    GLuint s = glCreateShader(type);
    GLint ok = 0;
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        say("ttovl: shader compile failed\n");
        exit(3);
    }
    return s;
}

static int win_w = 1440, win_h = 542;
static GLuint tex_white;

static GLuint texture(const unsigned char *rgba, int w, int h)
{
    GLuint t = 0;
    glGenTextures(1, &t);
    glBindTexture(GL_TEXTURE_2D, t);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
    return t;
}

/* Textured rectangle in window pixels (top-left origin); u0..u1, v0..v1 = the part of the texture used. */
static void quad_uv(GLuint tex, int x, int y, int w, int h, GLfloat u0, GLfloat v0, GLfloat u1, GLfloat v1)
{
    GLfloat x0 = 2.0f * x / win_w - 1.0f;
    GLfloat x1 = 2.0f * (x + w) / win_w - 1.0f;
    GLfloat y0 = 1.0f - 2.0f * y / win_h;
    GLfloat y1 = 1.0f - 2.0f * (y + h) / win_h;
    GLfloat v[16] = {x0, y0, u0, v0, x1, y0, u1, v0, x0, y1, u0, v1, x1, y1, u1, v1};
    glBindTexture(GL_TEXTURE_2D, tex);
    glVertexAttribPointer(0, 2, GL_FLOAT, 0, 16, v);
    glVertexAttribPointer(1, 2, GL_FLOAT, 0, 16, v + 2);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

static void quad(GLuint tex, int x, int y, int w, int h, GLfloat u1, GLfloat v1)
{
    quad_uv(tex, x, y, w, h, 0.0f, 0.0f, u1, v1);
}

/* The part x0..x1, y0..y1 (window pixels) of a sprite whose box is n. */
static void sprite_part(GLuint tex, const Num *n, int x0, int y0, int x1, int y1)
{
    if (x0 < n->x) x0 = n->x;
    if (y0 < n->y) y0 = n->y;
    if (x1 > n->x + n->w) x1 = n->x + n->w;
    if (y1 > n->y + n->h) y1 = n->y + n->h;
    if (x1 <= x0 || y1 <= y0) return;
    quad_uv(tex, x0, y0, x1 - x0, y1 - y0, (GLfloat) (x0 - n->x) / n->w, (GLfloat) (y0 - n->y) / n->h,
            (GLfloat) (x1 - n->x) / n->w, (GLfloat) (y1 - n->y) / n->h);
}

static GLuint tex_lit, tex_red, tex_track;

static void draw(const Look *L, int full)
{
    if (full) {
        glDisable(GL_SCISSOR_TEST);
    } else {
        glEnable(GL_SCISSOR_TEST);
        glScissor(bx0, win_h - by1, bx1 - bx0, by1 - by0); /* GL: bottom-left origin */
    }
    glClear(GL_COLOR_BUFFER_BIT);
    if (L->pic) {
        int cw = L->cut - sx0;
        if (cw > sw) cw = sw;
        quad(L->pic == 2 ? tex_red : tex_lit, sx0, sy0, cw, sh, (GLfloat) cw / sw, 1.0f);
    }
    for (int i = 0; i < nnum; i++) {
        if (L->patch & (1u << i)) {
            int x0 = L->cut > nums[i].x ? L->cut : nums[i].x, x1 = nums[i].x + nums[i].w;
            int y0 = nums[i].y, y1 = nums[i].y + nums[i].h;
            quad_uv(tex_track, x0, y0, x1 - x0, y1 - y0, (GLfloat) (x0 - sx0) / sw, (GLfloat) (y0 - sy0) / sh,
                    (GLfloat) (x1 - sx0) / sw, (GLfloat) (y1 - sy0) / sh);
        }
    }
    if (L->eh > 0) {
        quad(tex_white, L->ex, L->ey, 3, L->eh, 1.0f, 1.0f);
    }
    for (int i = 0; i < nmark; i++) {
        if (L->mark & (1u << i)) quad(marks[i].tex, marks[i].x, marks[i].y, marks[i].w, marks[i].h, 1.0f, 1.0f);
    }
    for (int i = 0; i < nnum; i++) {
        if (L->dark & (1u << i)) {
            quad(nums[i].tdark, nums[i].x, nums[i].y, nums[i].w, nums[i].h, 1.0f, 1.0f);
        } else if (L->light & (1u << i)) {
            /* only where ttovl's picture or edge covers it: the jar's own light number shows elsewhere */
            int r[4];
            if (L->pic) sprite_part(nums[i].tlight, &nums[i], nums[i].x, nums[i].y, L->cut, nums[i].y + nums[i].h);
            if (edge_part(L, nums[i].x, nums[i].y, nums[i].w, nums[i].h, r)) sprite_part(nums[i].tlight, &nums[i], r[0], r[1], r[2], r[3]);
        }
    }
}

static int cmp_ll(const void *a, const void *b)
{
    long long x = *(const long long *) a, y = *(const long long *) b;
    return x < y ? -1 : x > y;
}

#define STATS 512
#define FULL_FRAMES 4 /* clear the whole window in every buffer first, then only the strip */

int main(int argc, char **argv)
{
    int did = 61, alpha = 1, secs = 120, shift = 6000, lead = 0, every = 0, port = 0, i;
    const char *logname = "/tmp/ttovl.log";
    const char *file = "/tmp/ovl-strip.rgba";
    const char *flag = NULL;
    for (i = 1; i < argc; i++) {
        const char *o = argv[i];
        const char *v = i + 1 < argc ? argv[i + 1] : NULL;
        if (!strcmp(o, "-r")) { every = 1; continue; }
        if (!v) goto usage;
        if (!strcmp(o, "-d")) did = atoi(v);
        else if (!strcmp(o, "-W")) win_w = atoi(v);
        else if (!strcmp(o, "-H")) win_h = atoi(v);
        else if (!strcmp(o, "-a")) alpha = atoi(v);
        else if (!strcmp(o, "-t")) secs = atoi(v);
        else if (!strcmp(o, "-l")) logname = v;
        else if (!strcmp(o, "-f")) file = v;
        else if (!strcmp(o, "-s")) shift = atoi(v);
        else if (!strcmp(o, "-L")) lead = atoi(v);
        else if (!strcmp(o, "-u")) port = atoi(v);
        else if (!strcmp(o, "-F")) flag = v;
        else goto usage;
        i++;
    }
    if (strcmp(logname, "-")) {
        logfp = fopen(logname, "a");
    }
    signal(SIGINT, on_signal);
    signal(SIGTERM, on_signal);
    signal(SIGHUP, on_signal);
    load(file);

    void *ldi = open_lib("libdisplayinit.so");
    void *legl = open_lib("libEGL.so");
    void *lgl = open_lib("libGLESv2.so");
    SYM(ldi, "display_init", display_init, 1);
    SYM(ldi, "display_create_window", display_create_window, 1);
    SYM(ldi, "display_destroy_window", display_destroy_window, 1);
    SYM(ldi, "display_deinit", display_deinit, 1);
    SYM(legl, "eglGetDisplay", eglGetDisplay, 1);
    SYM(legl, "eglInitialize", eglInitialize, 1);
    SYM(legl, "eglChooseConfig", eglChooseConfig, 1);
    SYM(legl, "eglCreateWindowSurface", eglCreateWindowSurface, 1);
    SYM(legl, "eglCreateContext", eglCreateContext, 1);
    SYM(legl, "eglMakeCurrent", eglMakeCurrent, 1);
    SYM(legl, "eglSwapBuffers", eglSwapBuffers, 1);
    SYM(legl, "eglSwapInterval", eglSwapInterval, 0);
    SYM(legl, "eglDestroySurface", eglDestroySurface, 1);
    SYM(legl, "eglDestroyContext", eglDestroyContext, 1);
    SYM(legl, "eglTerminate", eglTerminate, 1);
    SYM(legl, "eglGetError", eglGetError, 1);
    SYM(lgl, "glViewport", glViewport, 1);
    SYM(lgl, "glClearColor", glClearColor, 1);
    SYM(lgl, "glClear", glClear, 1);
    SYM(lgl, "glCreateShader", glCreateShader, 1);
    SYM(lgl, "glShaderSource", glShaderSource, 1);
    SYM(lgl, "glCompileShader", glCompileShader, 1);
    SYM(lgl, "glGetShaderiv", glGetShaderiv, 1);
    SYM(lgl, "glCreateProgram", glCreateProgram, 1);
    SYM(lgl, "glAttachShader", glAttachShader, 1);
    SYM(lgl, "glBindAttribLocation", glBindAttribLocation, 1);
    SYM(lgl, "glLinkProgram", glLinkProgram, 1);
    SYM(lgl, "glGetProgramiv", glGetProgramiv, 1);
    SYM(lgl, "glUseProgram", glUseProgram, 1);
    SYM(lgl, "glGetUniformLocation", glGetUniformLocation, 1);
    SYM(lgl, "glUniform1i", glUniform1i, 1);
    SYM(lgl, "glVertexAttribPointer", glVertexAttribPointer, 1);
    SYM(lgl, "glEnableVertexAttribArray", glEnableVertexAttribArray, 1);
    SYM(lgl, "glDrawArrays", glDrawArrays, 1);
    SYM(lgl, "glEnable", glEnable, 1);
    SYM(lgl, "glDisable", glDisable, 1);
    SYM(lgl, "glBlendFunc", glBlendFunc, 1);
    SYM(lgl, "glScissor", glScissor, 1);
    SYM(lgl, "glGenTextures", glGenTextures, 1);
    SYM(lgl, "glBindTexture", glBindTexture, 1);
    SYM(lgl, "glTexParameteri", glTexParameteri, 1);
    SYM(lgl, "glTexImage2D", glTexImage2D, 1);
    SYM(lgl, "glPixelStorei", glPixelStorei, 1);
    SYM(lgl, "glActiveTexture", glActiveTexture, 1);

    int dw = 0, dh = 0;
    if (!display_init(&dw, &dh)) {
        say("ttovl: display_init failed\n");
        return 1;
    }
    say("ttovl ovl2: display %d x %d, window id %d, %d x %d, alpha %s, shift %d, lead %d ms, %s\n", dw, dh, did,
        win_w, win_h, alpha ? "asked" : "none", shift, lead, every ? "every frame" : "only on change");

    EGLDisplay dpy = eglGetDisplay(NULL);
    if (!dpy || !eglInitialize(dpy, NULL, NULL)) {
        say("ttovl: EGL init failed\n");
        display_deinit();
        return 1;
    }
    /* dmminimal's config (RGB 8, no multisampling, ES2) plus alpha 8; no depth buffer (not used) */
    EGLint cfg_a[] = {EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 0,
                      EGL_SAMPLE_BUFFERS, 0, EGL_SAMPLES, 0, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_NONE};
    EGLint cfg_n[] = {EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_DEPTH_SIZE, 16,
                      EGL_SAMPLE_BUFFERS, 0, EGL_SAMPLES, 0, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_NONE};
    EGLint ctx_attr[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLConfig cfg = NULL;
    EGLint n = 0;
    if (!alpha || !eglChooseConfig(dpy, cfg_a, &cfg, 1, &n) || n < 1) {
        if (alpha) {
            say("ttovl: no config with alpha, using dmminimal's\n");
        }
        n = 0;
        if (!eglChooseConfig(dpy, cfg_n, &cfg, 1, &n) || n < 1) {
            say("ttovl: no EGL config (error 0x%x)\n", eglGetError());
            eglTerminate(dpy);
            display_deinit();
            return 1;
        }
    }
    NativeWindowType native = NULL;
    void *kdwin = NULL;
    if (!display_create_window(dpy, cfg, win_w, win_h, did, &native, &kdwin)) {
        say("ttovl: display_create_window failed\n");
        eglTerminate(dpy);
        display_deinit();
        return 1;
    }
    EGLSurface surf = eglCreateWindowSurface(dpy, cfg, native, NULL);
    EGLContext ctx = surf ? eglCreateContext(dpy, cfg, NULL, ctx_attr) : NULL;
    if (!surf || !ctx || !eglMakeCurrent(dpy, surf, surf, ctx)) {
        say("ttovl: surface/context failed (error 0x%x)\n", eglGetError());
        if (surf) eglDestroySurface(dpy, surf);
        display_destroy_window(kdwin);
        eglTerminate(dpy);
        display_deinit();
        return 1;
    }
    if (eglSwapInterval) {
        eglSwapInterval(dpy, 1);
    }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, shader(GL_VERTEX_SHADER,
        "attribute vec2 p;\nattribute vec2 t;\nvarying vec2 v;\n"
        "void main(){ v = t; gl_Position = vec4(p, 0.0, 1.0); }\n"));
    glAttachShader(prog, shader(GL_FRAGMENT_SHADER,
        "precision mediump float;\nuniform sampler2D s;\nvarying vec2 v;\n"
        "void main(){ gl_FragColor = texture2D(s, v); }\n"));
    glBindAttribLocation(prog, 0, "p");
    glBindAttribLocation(prog, 1, "t");
    glLinkProgram(prog);
    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        say("ttovl: program link failed\n");
        stop = 1;
    }
    glUseProgram(prog);
    glUniform1i(glGetUniformLocation(prog, "s"), 0);
    glActiveTexture(GL_TEXTURE0);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_DITHER);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA); /* the pictures are premultiplied */
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glViewport(0, 0, win_w, win_h);
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);

    /* textures once; the file's pixels are no longer needed afterwards */
    long long u0 = mono_us();
    static const unsigned char white[4] = {255, 255, 255, 255};
    tex_white = texture(white, 1, 1);
    tex_lit = texture(pic_lit, sw, sh);
    tex_red = texture(pic_red, sw, sh);
    tex_track = texture(pic_track, sw, sh);
    for (i = 0; i < nnum; i++) {
        nums[i].tdark = texture(nums[i].dark, nums[i].w, nums[i].h);
        nums[i].tlight = texture(nums[i].light, nums[i].w, nums[i].h);
    }
    for (i = 0; i < nmark; i++) {
        marks[i].tex = texture(marks[i].rgba, 1, 1);
    }
    free(fbuf);
    fbuf = NULL;
    if (secs > 0) {
        say("ttovl: textures up in %.1f ms; drawing, stops after %d s or Ctrl-C\n", (mono_us() - u0) / 1000.0, secs);
    } else {
        say("ttovl: textures up in %.1f ms; drawing until Ctrl-C\n", (mono_us() - u0) / 1000.0);
    }
    if (port > 0) {
        feed_fd = feed_open(port);
        if (feed_fd < 0) {
            say("ttovl: cannot listen on 127.0.0.1:%d, stopping\n", port);
            stop = 1;
        } else {
            say("ttovl: live rpm from the jar on 127.0.0.1:%d (blank until the jar's heartbeat says the view shows)\n", port);
        }
    }

    long long start = mono_us(), lastSwap = 0, report = start + 2000000LL, flagAt = start;
    long long iv[STATS], sw_us[STATS], a[STATS], b[STATS], lat[STATS];
    int ni = 0, nl = 0, drawn = 0, loops = 0, total = 0, full = FULL_FRAMES, prevDrawn = 0, feedSeen = 0;
    long long maxiv = 0, maxsw = 0, maxlat = 0;
    const char *src = "sweep";
    Look cur, last;
    memset(&last, 0, sizeof last);
    last.cut = -1;
    while (!stop && (secs <= 0 || mono_us() - start < secs * 1000000LL)) {
        long long ms = wall_ms() + lead;
        int rpm, sh = shift, fresh = 0;
        if (feed_fd >= 0) {
            fresh = feed_poll();
            long long age = feed_at ? mono_us() - feed_at : 1LL << 40;
            if (age > 1500000LL || !(feed_flags & FEED_SHOW) || !(feed_flags & FEED_LINK)) {
                rpm = 0; /* blank: the view is off, no link, or the jar went quiet */
                src = age > 1500000LL ? "no feed" : !(feed_flags & FEED_SHOW) ? "view off" : "no link";
            } else if (feed_flags & FEED_DEMO) {
                rpm = sweep_rpm(ms);
                src = "demo sweep";
            } else {
                rpm = feed_rpm;
                src = "live";
            }
            sh = feed_shift;
        } else {
            rpm = sweep_rpm(ms);
        }
        look_at(rpm, sh, ms, &cur);
        loops++;
        if (flag && mono_us() >= flagAt) {
            /* tells the jar ttovl still draws (it gives the strip back when this stops for 4 s);
               only refreshes the file ttovl.sh made, never makes it */
            utime(flag, NULL);
            flagAt += 1000000LL;
        }
        if (!every && !full && same(&cur, &last)) {
            /* nothing new to show: no draw, no swap, nothing for the display manager to compose */
            prevDrawn = 0;
            if (feed_fd >= 0) {
                feed_wait(4);
            } else {
                usleep(4000);
            }
        } else {
            draw(&cur, full > 0);
            if (full > 0) full--;
            last = cur;
            long long s0 = mono_us();
            eglSwapBuffers(dpy, surf);
            long long s1 = mono_us();
            if (prevDrawn && ni < STATS) {
                long long d = s1 - lastSwap;
                iv[ni] = d;
                sw_us[ni] = s1 - s0;
                ni++;
                if (d > maxiv) maxiv = d;
            }
            if (s1 - s0 > maxsw) maxsw = s1 - s0;
            if (fresh && nl < STATS) {
                /* live rpm: from its arrival here to the swap that shows it */
                long long l = s1 - feed_rpm_at;
                lat[nl++] = l;
                if (l > maxlat) maxlat = l;
            }
            lastSwap = s1;
            prevDrawn = 1;
            drawn++;
            total++;
        }
        long long now = mono_us();
        if (now >= report) {
            char fs[96] = "";
            if (feed_fd >= 0) {
                if (nl > 0) {
                    memcpy(a, lat, nl * sizeof(long long));
                    qsort(a, nl, sizeof(long long), cmp_ll);
                    snprintf(fs, sizeof fs, ", %s, %d packets/2s, arrival to shown p50 %.1f max %.1f ms",
                             src, feed_n - feedSeen, a[nl / 2] / 1000.0, maxlat / 1000.0);
                } else {
                    snprintf(fs, sizeof fs, ", %s, %d packets/2s", src, feed_n - feedSeen);
                }
                feedSeen = feed_n;
            }
            if (ni > 0) {
                memcpy(a, iv, ni * sizeof(long long));
                memcpy(b, sw_us, ni * sizeof(long long));
                qsort(a, ni, sizeof(long long), cmp_ll);
                qsort(b, ni, sizeof(long long), cmp_ll);
                say("ttovl %lld s: %d drawn/2s, back-to-back interval p50 %.1f p95 %.1f max %.1f ms, "
                    "swap p50 %.1f max %.1f ms, %d checks, rpm %d%s\n",
                    (now - start) / 1000000LL, drawn, a[ni / 2] / 1000.0, a[ni * 95 / 100] / 1000.0,
                    maxiv / 1000.0, b[ni / 2] / 1000.0, maxsw / 1000.0, loops, cur.rpm, fs);
            } else {
                say("ttovl %lld s: %d drawn/2s, %d checks, rpm %d%s\n", (now - start) / 1000000LL, drawn, loops, cur.rpm, fs);
            }
            drawn = 0;
            loops = 0;
            ni = 0;
            nl = 0;
            maxiv = 0;
            maxsw = 0;
            maxlat = 0;
            report += 2000000LL;
        }
    }
    say("ttovl: stopping after %d drawn frames\n", total);
    if (flag) unlink(flag); /* the jar draws the whole strip again within 1 s */
    if (feed_fd >= 0) close(feed_fd);
    glDisable(GL_SCISSOR_TEST);
    glClear(GL_COLOR_BUFFER_BIT);
    eglSwapBuffers(dpy, surf);
    eglMakeCurrent(dpy, NULL, NULL, NULL);
    eglDestroyContext(dpy, ctx);
    eglDestroySurface(dpy, surf);
    display_destroy_window(kdwin);
    eglTerminate(dpy);
    display_deinit();
    if (logfp) fclose(logfp);
    return 0;

usage:
    fprintf(stderr, "usage: ttovl [-d ID] [-W W] [-H H] [-a 0|1] [-t SEC] [-l LOG] [-f FILE] [-s SHIFT] [-L MS] [-r] [-u PORT] [-F FILE]\n");
    return 2;
}
#endif
