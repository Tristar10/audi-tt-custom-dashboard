/*
 * ttvlive: the whole telemetry view drawn natively on the TT cockpit (option B, step 3, 2026-12-16).
 *
 * The jar (TeleNat, tele60) keeps deciding what the view shows and sends its finished slot list over
 * UDP on 127.0.0.1; ttvlive draws it with GLES2 on its own display-manager window (displayable 61).
 * The jar then draws nothing itself, so no frame waits for the HMI's queue, and its layer lists have
 * 61 in place of the stock map. Data and rules are ttview.c's (checked against 20 car frames):
 * the car's glyph sheets and widths (TTV1 pack), the jar's art files, its edge formula, the car's
 * double alpha for everything but texts.
 *
 *   ttvlive [-d ID] [-W W] [-H H] [-l LOG] [-p PACK] [-a ARTDIR] [-u PORT] [-F FILE] [-G FILE]
 *     -d  displayable id, default 61
 *     -W -H  window size, default 1440 x 542 (the HMI layer's size)
 *     -p  glyph and icon pack, default /mnt/app/root/tt/view/car.ttv
 *     -a  the jar's art folder, default /mnt/app/root/tt
 *     -u  UDP port, default 49172
 *     -G  the order, default /tmp/tt-view-go, written by ttview.sh: "SECONDS MODE ANYTHING". While it is
 *         there the view is on (SECONDS 0 = no limit; ttvlive removes it when they are over).
 *         MODE under: the HMI's layer stays on top, so its pop-ups show; over: 61 on top; hold: under,
 *         but the display manager is kept in our own list 905
 *     -F  switch file for the jar, default /tmp/tt-ovl-view: holds MODE while the view is on, touched
 *         every second; the jar takes the view back when it is gone or 4 s old
 *
 * It starts once and stays until the MMI restarts. Its window is never closed: up to tele61 it was,
 * 3 s after the stop, while the jar needs 3.3 to 4.4 s to take 61 out of the display manager's lists.
 * Closing (or killing) it in between left ttvlive hanging and took the whole MMI down (2026-12-16).
 * So never kill it either. Signals are blocked, so that Ctrl-C or a closed ssh window cannot cut into
 * a call of the graphics driver. While off it draws nothing.
 *
 * A frame is drawn only when its content is new.
 *
 * Feed: datagrams "TTF1", seq (u32), part (u8), parts (u8), length (u16), then that part of the
 * payload, big-endian. parts 0 = the view is off (blank). Payload: wall ms of the rpm's arrival (u32,
 * 0 none), view, theme (signed, -1 none), font percent, start animation (u8 each, ttvstart.h), slot count (u16), then each
 * visible slot: kind | bold << 3 | align << 4 | turned << 6 (u8), x y w h (s16), rgba (u32), size (u16),
 * turn in degrees (float, only when turned), TEXT: length (u8) and UTF-16 units, QUAD: 4 x (x, y) s16.
 *
 * PC check (Mesa, no window): gcc -DPCTEST ttvlive.c -o ttvlive-pc -lm -ldl; EGL_PLATFORM=surfaceless
 *   ttvlive-pc PACK ARTDIR PAYLOAD OUT.rgb      one payload file to a 1440 x 540 RGB picture
 *   ttvlive-pc PACK ARTDIR -u PORT N OUT.rgb    N new pictures from the socket, the last one to OUT
 */
#ifdef PCTEST
#define VIEWTEST
#undef PCTEST
#endif
#include "ttview.c"
#include <arpa/inet.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <sched.h>
#include <signal.h>
#include <stdarg.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>
#include <utime.h>

static FILE *logfp;

static void say(const char *fmt, ...) {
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

static long long mono_us(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000000LL + t.tv_nsec / 1000L;
}

static unsigned int wall_ms32(void) { /* System.currentTimeMillis, low 32 bits */
    struct timespec t;
    clock_gettime(CLOCK_REALTIME, &t);
    return (unsigned int) (t.tv_sec * 1000LL + t.tv_nsec / 1000000L);
}

/* ---------------------------------------------------------------- EGL and GLES2, looked up at run time */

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
typedef char GLchar;

#define EGL_ALPHA_SIZE 0x3021
#define EGL_BLUE_SIZE 0x3022
#define EGL_GREEN_SIZE 0x3023
#define EGL_RED_SIZE 0x3024
#define EGL_DEPTH_SIZE 0x3025
#define EGL_SAMPLES 0x3031
#define EGL_SAMPLE_BUFFERS 0x3032
#define EGL_SURFACE_TYPE 0x3033
#define EGL_PBUFFER_BIT 1
#define EGL_NONE 0x3038
#define EGL_RENDERABLE_TYPE 0x3040
#define EGL_OPENGL_ES2_BIT 4
#define EGL_HEIGHT 0x3056
#define EGL_WIDTH 0x3057
#define EGL_CONTEXT_CLIENT_VERSION 0x3098
#define GL_COLOR_BUFFER_BIT 0x4000
#define GL_TRIANGLES 4
#define GL_FLOAT 0x1406
#define GL_VERTEX_SHADER 0x8B31
#define GL_FRAGMENT_SHADER 0x8B30
#define GL_COMPILE_STATUS 0x8B81
#define GL_LINK_STATUS 0x8B82
#define GL_BLEND 0x0BE2
#define GL_ONE 1
#define GL_ONE_MINUS_SRC_ALPHA 0x0303
#define GL_TEXTURE_2D 0x0DE1
#define GL_TEXTURE0 0x84C0
#define GL_RGBA 0x1908
#define GL_UNSIGNED_BYTE 0x1401
#define GL_TEXTURE_MAG_FILTER 0x2800
#define GL_TEXTURE_MIN_FILTER 0x2801
#define GL_TEXTURE_WRAP_S 0x2802
#define GL_TEXTURE_WRAP_T 0x2803
#define GL_LINEAR 0x2601
#define GL_CLAMP_TO_EDGE 0x812F
#define GL_UNPACK_ALIGNMENT 0x0CF5
#define GL_DEPTH_TEST 0x0B71
#define GL_DITHER 0x0BD0

static EGLDisplay (*eglGetDisplay)(void *);
static EGLBoolean (*eglInitialize)(EGLDisplay, EGLint *, EGLint *);
static EGLBoolean (*eglChooseConfig)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *);
static EGLContext (*eglCreateContext)(EGLDisplay, EGLConfig, EGLContext, const EGLint *);
static EGLBoolean (*eglMakeCurrent)(EGLDisplay, EGLSurface, EGLSurface, EGLContext);
static EGLint (*eglGetError)(void);
static void (*glViewport)(GLint, GLint, GLsizei, GLsizei);
static void (*glClearColor)(GLfloat, GLfloat, GLfloat, GLfloat);
static void (*glClear)(GLenum);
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
static void (*glGenTextures)(GLsizei, GLuint *);
static void (*glDeleteTextures)(GLsizei, const GLuint *);
static void (*glBindTexture)(GLenum, GLuint);
static void (*glTexParameteri)(GLenum, GLenum, GLint);
static void (*glTexImage2D)(GLenum, GLint, GLint, GLsizei, GLsizei, GLint, GLenum, GLenum, const void *);
static void (*glTexSubImage2D)(GLenum, GLint, GLint, GLint, GLsizei, GLsizei, GLenum, GLenum, const void *);
static void (*glPixelStorei)(GLenum, GLint);
static void (*glActiveTexture)(GLenum);
static GLenum (*glGetError)(void);

static void *(*getproc)(const char *); /* PC: Mesa hands out GL through eglGetProcAddress */

static void *sym(void *lib, const char *name) {
    void *p = lib ? dlsym(lib, name) : NULL;
    if (!p && getproc) {
        p = getproc(name);
    }
    if (!p) {
        say("ttvlive: no %s in the display libraries\n", name);
        exit(2);
    }
    return p;
}

#define SYM(lib, name) (*(void **) &(name) = sym(lib, #name))

static void *open_lib(const char *name) {
    void *h = dlopen(name, RTLD_NOW | RTLD_GLOBAL);
    if (!h) {
        say("ttvlive: dlopen %s failed: %s\n", name, dlerror());
        exit(2);
    }
    return h;
}

static void load_gl(void *legl, void *lgl) {
    SYM(legl, eglGetDisplay);
    SYM(legl, eglInitialize);
    SYM(legl, eglChooseConfig);
    SYM(legl, eglCreateContext);
    SYM(legl, eglMakeCurrent);
    SYM(legl, eglGetError);
    SYM(lgl, glViewport);
    SYM(lgl, glClearColor);
    SYM(lgl, glClear);
    SYM(lgl, glCreateShader);
    SYM(lgl, glShaderSource);
    SYM(lgl, glCompileShader);
    SYM(lgl, glGetShaderiv);
    SYM(lgl, glCreateProgram);
    SYM(lgl, glAttachShader);
    SYM(lgl, glBindAttribLocation);
    SYM(lgl, glLinkProgram);
    SYM(lgl, glGetProgramiv);
    SYM(lgl, glUseProgram);
    SYM(lgl, glGetUniformLocation);
    SYM(lgl, glUniform1i);
    SYM(lgl, glVertexAttribPointer);
    SYM(lgl, glEnableVertexAttribArray);
    SYM(lgl, glDrawArrays);
    SYM(lgl, glEnable);
    SYM(lgl, glDisable);
    SYM(lgl, glBlendFunc);
    SYM(lgl, glGenTextures);
    SYM(lgl, glDeleteTextures);
    SYM(lgl, glBindTexture);
    SYM(lgl, glTexParameteri);
    SYM(lgl, glTexImage2D);
    SYM(lgl, glTexSubImage2D);
    SYM(lgl, glPixelStorei);
    SYM(lgl, glActiveTexture);
    SYM(lgl, glGetError);
}

/* ---------------------------------------------------------------- textures */

#define ATLAS 1024

typedef struct {
    GLuint id;
    int w, h;
} Tex;

typedef struct { /* a texture filled in rows */
    Tex t;
    int x, y, rowh;
} Shelf;

static int win_w = 1440, win_h = 542;
static Shelf fixed, shapes; /* glyphs and icons, made once; shape masks, made as they come */
static Tex tart[sizeof ART / sizeof ART[0]], tstrip[3], ttheme[2];
static const char *artdir = "/mnt/app/root/tt";

static Tex texture(const unsigned char *rgba, int w, int h) {
    Tex t = {0, w, h};
    glGenTextures(1, &t.id);
    glBindTexture(GL_TEXTURE_2D, t.id);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
    return t;
}

/* Room for w x h plus a 1 px border; 0 when the texture is full. */
static int place(Shelf *s, int w, int h, int *tx, int *ty) {
    if (s->x + w + 2 > s->t.w) {
        s->x = 0;
        s->y += s->rowh;
        s->rowh = 0;
    }
    if (w + 2 > s->t.w || s->y + h + 2 > s->t.h) {
        return 0;
    }
    *tx = s->x + 1;
    *ty = s->y + 1;
    s->x += w + 2;
    if (h + 2 > s->rowh) {
        s->rowh = h + 2;
    }
    return 1;
}

/* Uploads a picture with its border: repeated edge pixels, or clear (glyphs: soft edges when turned). */
static void bordered(const Shelf *s, const unsigned char *px, int bpp, int w, int h, int tx, int ty, int clear) {
    unsigned char *b = calloc((size_t) (w + 2) * (h + 2), 4);
    int x, y, c;
    if (!b) {
        return;
    }
    for (y = -1; y <= h; y++) {
        for (x = -1; x <= w; x++) {
            int sx = x < 0 ? 0 : x >= w ? w - 1 : x, sy = y < 0 ? 0 : y >= h ? h - 1 : y;
            if (clear && (sx != x || sy != y)) {
                continue;
            }
            for (c = 0; c < 4; c++) {
                b[4 * ((y + 1) * (w + 2) + x + 1) + c] = px[bpp * (sy * w + sx) + (bpp == 4 ? c : 0)];
            }
        }
    }
    glBindTexture(GL_TEXTURE_2D, s->t.id);
    glTexSubImage2D(GL_TEXTURE_2D, 0, tx - 1, ty - 1, w + 2, h + 2, GL_RGBA, GL_UNSIGNED_BYTE, b);
    free(b);
}

static int whitex, whitey;

static void bg_load(void);
static void sketch_setup(void);
static int bg_ok;

static int make_textures(void) {
    static const unsigned char white[4] = {255, 255, 255, 255};
    static const char *const themes[2] = {"theme-classic", "theme-sport"};
    unsigned char *zero = calloc(ATLAS * ATLAS, 4);
    int i, j, n = 0;
    fixed.t = texture(zero, ATLAS, ATLAS);
    shapes.t = texture(zero, ATLAS, ATLAS);
    free(zero);
    if (!place(&fixed, 2, 2, &whitex, &whitey)) {
        return -1;
    }
    bordered(&fixed, white, 1, 2, 2, whitex, whitey, 0);
    for (i = 0; i < nstyles; i++) {
        for (j = 0; j < styles[i].n; j++) {
            Glyph *g = &styles[i].g[j];
            if (g->w > 0) {
                if (!place(&fixed, g->w, g->h, &g->tx, &g->ty)) {
                    return -1;
                }
                bordered(&fixed, g->a, 1, g->w, g->h, g->tx, g->ty, 1);
                n++;
            }
        }
    }
    for (i = 0; i < nicons; i++) {
        Icon *c = &icons[i];
        if (!place(&fixed, c->w, c->h, &c->tx, &c->ty)) {
            return -1;
        }
        bordered(&fixed, c->px, 4, c->w, c->h, c->tx, c->ty, 0);
    }
    say("ttvlive: %d glyphs, %d icons, their texture used to row %d of %d\n", n, nicons, fixed.y + fixed.rowh, ATLAS);
    n = loadart(artdir);
    for (i = 0; i < NART; i++) {
        if (art[i]) {
            tart[i] = texture(art[i], ART[i].w, ART[i].h);
            free(art[i]);
        } else {
            say("ttvlive: %s/%s.rgba missing or wrong size\n", artdir, ART[i].name);
        }
    }
    if (pic_lit) {
        tstrip[0] = texture(pic_track, sw, sh);
        tstrip[1] = texture(pic_lit, sw, sh);
        tstrip[2] = texture(pic_red, sw, sh);
        free(pic_track);
        free(pic_lit);
        free(pic_red);
    } else {
        say("ttvlive: no strip pictures in %s\n", artdir);
    }
    for (i = 0; i < 2; i++) {
        unsigned char *p = loadrgba(artdir, themes[i], SW, SH);
        if (p) {
            ttheme[i] = texture(p, SW, SH);
            free(p);
            n++;
        } else {
            say("ttvlive: %s/%s.rgba missing (black background)\n", artdir, themes[i]);
        }
    }
    say("ttvlive: %d art pictures, GL error 0x%x\n", n, glGetError());
    bg_load();
    if (bg_ok) {
        sketch_setup();
    }
    return 0;
}

/* ---------------------------------------------------------------- drawing: triangles, batched per texture */

#define MAXV 12000
#define VN 9 /* x y, u v, r g b a, e */
static GLfloat verts[MAXV * VN];
static int nverts, draws;
static GLuint cur_tex;
/* ttvstart.h: where the slot being drawn is on its way (shift, scale about a point, fade), animation time (-1 none) */
static float g_dx, g_dy, g_s = 1, g_a = 1, g_px, g_py, anim_t = -1;
static int anim_view, bg_on, bg_rpm;
static float still_a; /* ttvstart.h */
static void bg_draw(int view, float t);

static void flush(void) {
    if (nverts) {
        glBindTexture(GL_TEXTURE_2D, cur_tex);
        glDrawArrays(GL_TRIANGLES, 0, nverts);
        draws++;
    }
    nverts = 0;
}

typedef struct {
    float cs, sn, ox, oy; /* turned about (ox, oy) */
} Turn;

/*
 * The part (u0, v0)-(u1, v1) (texels) of t on (x0, y0)-(x1, y1) (window pixels), coloured by rgba.
 * e: 1 = the car's second alpha (pictures), 0 = texts. tn: turned, or NULL.
 */
static void rect(const Tex *t, float x0, float y0, float x1, float y1, float u0, float v0, float u1, float v1,
                 unsigned int rgba, float e, const Turn *tn) {
    float a = (rgba & 255) / 255.0f;
    float r = (rgba >> 24) / 255.0f * a, g = ((rgba >> 16) & 255) / 255.0f * a, b = ((rgba >> 8) & 255) / 255.0f * a;
    float xs[4] = {x0, x1, x0, x1}, ys[4] = {y0, y0, y1, y1}, us[4] = {u0, u1, u0, u1}, vs[4] = {v0, v0, v1, v1};
    static const int order[6] = {0, 1, 2, 2, 1, 3};
    int k;
    r *= g_a;
    g *= g_a;
    b *= g_a;
    a *= g_a;
    if (!t->id) {
        return;
    }
    if (t->id != cur_tex || nverts + 6 > MAXV) {
        flush();
        cur_tex = t->id;
    }
    for (k = 0; k < 6; k++) {
        int i = order[k];
        GLfloat *q = verts + VN * nverts++;
        float x = xs[i], y = ys[i];
        if (tn) {
            float dx = x - tn->ox, dy = y - tn->oy;
            x = tn->ox + dx * tn->cs - dy * tn->sn;
            y = tn->oy + dx * tn->sn + dy * tn->cs;
        }
        x = g_px + (x - g_px) * g_s + g_dx;
        y = g_py + (y - g_py) * g_s + g_dy;
        q[0] = 2.0f * x / win_w - 1.0f;
        q[1] = 1.0f - 2.0f * y / win_h;
        q[2] = us[i] / t->w;
        q[3] = vs[i] / t->h;
        q[4] = r;
        q[5] = g;
        q[6] = b;
        q[7] = a;
        q[8] = e;
    }
}

static const Turn *turned(const Slot *s, Turn *t) {
    double rad = s->rot * M_PI / 180;
    if (s->rot == 0) {
        return NULL;
    }
    t->cs = (float) cos(rad);
    t->sn = (float) sin(rad);
    t->ox = (float) s->x;
    t->oy = (float) s->y;
    return t;
}

/* Shape masks, found by the corners' places in their box: white at the jar's edge coverage. */
#define NSHAPE 2048 /* power of two */
typedef struct {
    short k[10];
    short tw, th, tx, ty, used;
} Shape;
static Shape shape[NSHAPE];
static int nshape, resets;

static void coverage(unsigned char *m, const short *key, int sc, int tw, int th) {
    double nx[4], ny[4], nc[4], xs[4], ys[4], area = 0, sgn;
    int k, j, ne = 0, x, y;
    for (k = 0; k < 4; k++) {
        xs[k] = (double) key[2 * k] / sc;
        ys[k] = (double) key[2 * k + 1] / sc;
    }
    for (k = 0, j = 3; k < 4; j = k++) {
        area += xs[j] * ys[k] - xs[k] * ys[j];
    }
    sgn = area >= 0 ? 1 : -1;
    for (k = 0; k < 4; k++) {
        double ex, ey, len;
        j = (k + 1) & 3;
        ex = xs[j] - xs[k];
        ey = ys[j] - ys[k];
        len = sqrt(ex * ex + ey * ey);
        if (len < 0.01) {
            continue;
        }
        nx[ne] = -ey / len * sgn;
        ny[ne] = ex / len * sgn;
        nc[ne] = -(nx[ne] * xs[k] + ny[ne] * ys[k]);
        ne++;
    }
    for (y = 0; y < th; y++) {
        for (x = 0; x < tw; x++) {
            double d = 1e9;
            for (k = 0; k < ne; k++) {
                double dk = nx[k] * (x + 0.5) + ny[k] * (y + 0.5) + nc[k];
                if (dk < d) {
                    d = dk;
                }
            }
            d += 0.5;
            m[y * tw + x] = (unsigned char) (d <= 0 ? 0 : d >= 1 ? 255 : (int) (d * 255));
        }
    }
}

static const Shape *mask(const Slot *s) {
    int k, j, sc = s->w * s->h > 40000 ? 2 : 1, tw = (s->w + sc - 1) / sc, th = (s->h + sc - 1) / sc, tx, ty;
    short key[10];
    unsigned int h = 2166136261u;
    unsigned char *m;
    Shape *q;
    if (tw <= 0 || th <= 0) {
        return NULL;
    }
    for (k = 0; k < 4; k++) {
        key[2 * k] = (short) (s->qx[k] - s->x);
        key[2 * k + 1] = (short) (s->qy[k] - s->y);
    }
    key[8] = (short) s->w;
    key[9] = (short) s->h;
    for (k = 0; k < 10; k++) {
        h = (h ^ (unsigned short) key[k]) * 16777619u;
    }
    h ^= h >> 15;
    for (j = 0;; j++) {
        q = &shape[(h + j) & (NSHAPE - 1)];
        if (!q->used) {
            break;
        }
        if (!memcmp(q->k, key, sizeof key)) {
            return q;
        }
    }
    m = malloc((size_t) tw * th);
    if (!m) {
        return NULL;
    }
    if (nshape > NSHAPE * 3 / 4 || !place(&shapes, tw, th, &tx, &ty)) {
        /* full: start over; what this frame still needs is made again */
        flush();
        memset(shape, 0, sizeof shape);
        nshape = 0;
        shapes.x = shapes.y = shapes.rowh = 0;
        resets++;
        if (!place(&shapes, tw, th, &tx, &ty)) {
            free(m);
            return NULL;
        }
        q = &shape[h & (NSHAPE - 1)];
    }
    memcpy(q->k, key, sizeof key);
    q->tw = (short) tw;
    q->th = (short) th;
    q->tx = (short) tx;
    q->ty = (short) ty;
    q->used = 1;
    nshape++;
    coverage(m, key, sc, tw, th);
    bordered(&shapes, m, 1, tw, th, tx, ty, 0);
    free(m);
    return q;
}

/* Things the pack does not have: said once each. */
static void lacks(const char *what, int a, int b, int c) {
    static int seen[64][4];
    static int n;
    int i;
    missing++;
    for (i = 0; i < n; i++) {
        if (seen[i][0] == what[0] && seen[i][1] == a && seen[i][2] == b && seen[i][3] == c) {
            return;
        }
    }
    if (n < 64) {
        seen[n][0] = what[0];
        seen[n][1] = a;
        seen[n][2] = b;
        seen[n++][3] = c;
        say("ttvlive: not in the pack: %s %d %d %d\n", what, a, b, c);
    }
}

/* The closest style in size (same weight first) that has character c. */
static Style *nearest(int bold, int size, int c) {
    Style *best = NULL;
    int i, bd = 1 << 30;
    for (i = 0; i < nstyles; i++) {
        int d = abs(styles[i].size - size) + (styles[i].bold != bold ? 1000 : 0);
        if (d < bd && glyph(&styles[i], c)) {
            bd = d;
            best = &styles[i];
        }
    }
    return best;
}

static void live_text(const Slot *s) {
    Turn tb;
    const Turn *tn = turned(s, &tb);
    Style *st = style(s->bold, s->size);
    const Glyph *g[64];
    float k[64], at[64], x0, w = 0;
    int i, n = s->n, exact = st != NULL;
    if (!n) {
        return;
    }
    for (i = 0; i < n; i++) {
        k[i] = 1;
        g[i] = st ? glyph(st, s->t[i]) : NULL;
        if (!g[i]) {
            Style *o = nearest(s->bold, s->size, s->t[i]);
            exact = 0;
            lacks("character, size, bold:", s->t[i], s->size, s->bold);
            if (o) {
                g[i] = glyph(o, s->t[i]);
                k[i] = (float) s->size / o->size;
            }
        }
    }
    if (exact) {
        int pen[64], tw = textw(st, s->t, n);
        pens(st, s->t, n, tw, pen);
        for (i = 0; i < n; i++) {
            at[i] = (float) pen[i];
        }
        w = (float) tw;
    } else {
        for (i = 0; i < n; i++) {
            at[i] = w;
            w += (int) ((g[i] && g[i]->adv >= 0 ? g[i]->adv * k[i] : s->size / 2.0f) + 0.5f);
        }
    }
    x0 = s->x - (s->align == 1 ? w / 2 : s->align == 2 ? w : 0);
    for (i = 0; i < n; i++) {
        const Glyph *q = g[i];
        float gx, gy;
        if (!q || q->w <= 0) {
            continue;
        }
        gx = x0 + at[i] + q->ox * k[i];
        gy = s->y + q->oy * k[i];
        rect(&fixed.t, gx - k[i], gy - k[i], gx + (q->w + 1) * k[i], gy + (q->h + 1) * k[i], q->tx - 1.0f, q->ty - 1.0f,
             q->tx + q->w + 1.0f, q->ty + q->h + 1.0f, s->rgba, 0, tn);
    }
}

static void live_icon(const Slot *s) {
    Turn tb;
    const Icon *best = NULL;
    int i, bd = 1 << 30;
    for (i = 0; i < nicons; i++) {
        int d = abs(icons[i].h - s->h) + abs(icons[i].w - s->w);
        if (icons[i].id == s->size && d < bd) {
            bd = d;
            best = &icons[i];
        }
    }
    if (!best || bd) {
        lacks("icon, w, h:", s->size, s->w, s->h);
        if (!best) {
            return;
        }
    }
    rect(&fixed.t, s->x, s->y, s->x + s->w, s->y + s->h, best->tx, best->ty, best->tx + best->w, best->ty + best->h,
         s->rgba, 1, turned(s, &tb));
}

static void live_slot(const Slot *s, int first_, int theme) {
    Turn tb;
    switch (s->kind) {
    case BOX:
        if (first_ && theme >= 0 && theme < 2 && ttheme[theme].id) {
            if (bg_on) {
                bg_draw(anim_view, anim_t);
                if (still_a > 0) { /* the still picture comes back over it */
                    rect(&ttheme[theme], 0, 0, SW, SH, 0, 0, SW, SH, 0xffffff00u | (unsigned int) (still_a * 255), 1, NULL);
                }
            } else {
                rect(&ttheme[theme], 0, 0, SW, SH, 0, 0, SW, SH, 0xffffffffu, 1, NULL);
            }
        } else {
            const Turn *tn = turned(s, &tb);
            float y = s->y - (tn ? s->h / 2.0f : 0); /* a turned box hangs on the middle of its start edge */
            rect(&fixed.t, s->x, y, s->x + s->w, y + s->h, whitex + 0.5f, whitey + 0.5f, whitex + 1.5f, whitey + 1.5f,
                 s->rgba, 1, tn);
        }
        break;
    case QUAD: {
        const Shape *q = mask(s);
        if (q) {
            rect(&shapes.t, s->x, s->y, s->x + s->w, s->y + s->h, q->tx, q->ty, q->tx + q->tw, q->ty + q->th, s->rgba, 1,
                 NULL);
        }
        break;
    }
    case TEXT:
        live_text(s);
        break;
    case ICON:
        live_icon(s);
        break;
    case STRIP: {
        int k = s->size < 0 || s->size > 2 ? 2 : s->size, w = k && s->w < sw ? s->w : sw, h = k && s->h < sh ? s->h : sh;
        rect(&tstrip[k], s->x, s->y, s->x + w, s->y + h, 0, 0, w, h, 0xffffffffu, 1, NULL);
        break;
    }
    case IMAGE:
        if (s->size >= 0 && s->size < NART) {
            const Tex *t = &tart[s->size];
            rect(t, s->x, s->y, s->x + s->w, s->y + s->h, 0, 0, t->w, t->h, 0xffffffffu, 1, NULL);
        }
        break;
    default:
        break;
    }
}

/* ---------------------------------------------------------------- the feed */

#define MAXP (64 * 1024)

typedef struct {
    int n;
    unsigned char b[MAXP];
} Buf;

static Buf shown, coming; /* the frame on screen; the one being put together */
static int feed_fd = -1, hidden = 1;
static unsigned int part_seq;
static int part_n, part_got = -1;
static long long feed_at; /* mono_us of the last good datagram; 0 = none yet */
static int feed_n, feed_bad, feed_lost;

static int u16(const unsigned char *p) { return p[0] << 8 | p[1]; }
static int s16(const unsigned char *p) { return (short) u16(p); }
static unsigned int u32(const unsigned char *p) { return (unsigned) u16(p) << 16 | (unsigned) u16(p + 2); }

static int feed_open(int port) {
    struct sockaddr_in a;
    int fd = socket(AF_INET, SOCK_DGRAM, 0), size = 200 * 1024;
    if (fd < 0) {
        return -1;
    }
    memset(&a, 0, sizeof a);
    a.sin_family = AF_INET;
    a.sin_port = htons((unsigned short) port);
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(fd, (struct sockaddr *) &a, sizeof a) < 0) {
        close(fd);
        return -1;
    }
    while (size >= 32 * 1024 && setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &size, sizeof size) < 0) {
        size /= 2;
    }
    fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) | O_NONBLOCK);
    return fd;
}

/* Takes every waiting datagram; 1 when the newest complete frame (or "off") differs from the shown one. */
static int feed_poll(void) {
    static unsigned char d[2048];
    int news = 0;
    for (;;) {
        int n = (int) recv(feed_fd, d, sizeof d, 0), parts, part, len;
        unsigned int seq;
        if (n < 0) {
            break;
        }
        if (n < 12 || memcmp(d, "TTF1", 4)) {
            feed_bad++;
            continue;
        }
        seq = u32(d + 4);
        part = d[8];
        parts = d[9];
        len = u16(d + 10);
        if (len != n - 12 || (parts && part >= parts)) {
            feed_bad++;
            continue;
        }
        feed_at = mono_us();
        if (parts == 0) {
            part_got = -1;
            if (!hidden) {
                hidden = 1;
                news = 1;
            }
            continue;
        }
        if (part == 0) {
            part_seq = seq;
            part_got = 0;
            part_n = parts;
            coming.n = 0;
        } else if (part_got < 0) {
            continue; /* the rest of a broken frame */
        } else if (seq != part_seq || part != part_got) {
            feed_lost++; /* a part is missing: wait for the next frame */
            part_got = -1;
            continue;
        }
        if (coming.n + len > MAXP) {
            feed_bad++;
            part_got = -1;
            continue;
        }
        memcpy(coming.b + coming.n, d + 12, len);
        coming.n += len;
        if (++part_got == part_n) {
            part_got = -1;
            feed_n++;
            /* the first 4 bytes are the rpm's arrival time, not content */
            if (coming.n > 4 && (hidden || coming.n != shown.n || memcmp(coming.b + 4, shown.b + 4, coming.n - 4))) {
                memcpy(shown.b, coming.b, coming.n);
                shown.n = coming.n;
                hidden = 0;
                news = 1;
            }
        }
    }
    return news;
}

static void feed_wait(int ms) {
    fd_set s;
    struct timeval tv;
    FD_ZERO(&s);
    FD_SET(feed_fd, &s);
    tv.tv_sec = 0;
    tv.tv_usec = ms * 1000;
    select(feed_fd + 1, &s, NULL, NULL, &tv);
}

#include "ttvstart.h"

/* Draws a payload; number of slots, or -1 when it is cut short. */
static int draw_frame(const Buf *f) {
    const unsigned char *p = f->b, *end = f->b + f->n;
    int i, n, theme;
    draws = 0;
    if (f->n < 10) {
        return -1;
    }
    theme = (signed char) p[5];
    n = u16(p + 8);
    if (p[7]) {
        bg_rpm = end[-1] * 100;
    }
    i = start_order(p[7], p[4] & 1, theme < 0);
    p += 10;
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    if (i) {
        if (st_state == ST_WAIT) {
            warm(anim_view);
        }
        return n; /* black until the animation starts */
    }
    for (i = 0; i < n; i++) {
        Slot s;
        int k, rot;
        if (end - p < 15) {
            n = -1;
            break;
        }
        s.kind = p[0] & 7;
        s.bold = p[0] >> 3 & 1;
        s.align = p[0] >> 4 & 3;
        rot = p[0] & 64;
        s.x = s16(p + 1);
        s.y = s16(p + 3);
        s.w = s16(p + 5);
        s.h = s16(p + 7);
        s.rgba = u32(p + 9);
        s.size = u16(p + 13);
        s.rot = 0;
        s.n = 0;
        p += 15;
        if (rot) {
            union {
                unsigned int u;
                float f;
            } v;
            if (end - p < 4) {
                n = -1;
                break;
            }
            v.u = u32(p);
            s.rot = v.f;
            p += 4;
        }
        if (s.kind == TEXT) {
            int len = end - p < 1 ? 0 : p[0];
            if (end - p < 1 + 2 * len) {
                n = -1;
                break;
            }
            for (k = 0; k < len && k < 64; k++) {
                s.t[k] = (unsigned short) u16(p + 1 + 2 * k);
            }
            s.n = k;
            p += 1 + 2 * len;
        } else if (s.kind == QUAD) {
            if (end - p < 16) {
                n = -1;
                break;
            }
            for (k = 0; k < 4; k++) {
                s.qx[k] = s16(p + 4 * k);
                s.qy[k] = s16(p + 4 * k + 2);
            }
            p += 16;
        }
        if (anim_t >= 0 && anim_t < T_HIT) {
            continue; /* all of it is behind the start animation still */
        }
        slot_way(&s, i == 0, anim_view, anim_t);
        live_slot(&s, i == 0, theme);
    }
    g_dx = g_dy = 0;
    g_s = g_a = 1;
    if (anim_t >= 0) {
        anim_over(anim_view, anim_t);
    }
    if (shade > 0) {
        black(shade);
    }
#ifdef VIEWTEST
    if (dials && anim_view) {
        dial(720, 309, 262);
    } else if (dials) {
        dial(231, 389, 134);
        dial(1209, 389, 134);
    }
#endif
    flush();
    return n;
}

static void draw_blank(void) {
    glClearColor(0, 0, 0, 0);
    glClear(GL_COLOR_BUFFER_BIT);
}

static GLuint shader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    GLint ok = 0;
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        say("ttvlive: shader compile failed\n");
        exit(3);
    }
    return s;
}

static void gl_setup(void) {
    GLuint prog = glCreateProgram();
    GLint ok = 0;
    int i;
    glAttachShader(prog, shader(GL_VERTEX_SHADER,
        "attribute vec2 p;\nattribute vec2 t;\nattribute vec4 c;\nattribute float e;\n"
        "varying vec2 v;\nvarying vec4 k;\nvarying float f;\n"
        "void main(){ v = t; k = c; f = e; gl_Position = vec4(p, 0.0, 1.0); }\n"));
    /* f 1: the car multiplies a picture's (premultiplied) colour by its alpha once more */
    glAttachShader(prog, shader(GL_FRAGMENT_SHADER,
        "precision mediump float;\nuniform sampler2D s;\nvarying vec2 v;\nvarying vec4 k;\nvarying float f;\n"
        "void main(){ vec4 q = texture2D(s, v) * k; gl_FragColor = vec4(q.rgb * mix(1.0, q.a, f), q.a); }\n"));
    glBindAttribLocation(prog, 0, "p");
    glBindAttribLocation(prog, 1, "t");
    glBindAttribLocation(prog, 2, "c");
    glBindAttribLocation(prog, 3, "e");
    glLinkProgram(prog);
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        say("ttvlive: program link failed\n");
        exit(3);
    }
    glUseProgram(prog);
    main_prog = prog;
    glUniform1i(glGetUniformLocation(prog, "s"), 0);
    glActiveTexture(GL_TEXTURE0);
    glVertexAttribPointer(0, 2, GL_FLOAT, 0, VN * 4, verts);
    glVertexAttribPointer(1, 2, GL_FLOAT, 0, VN * 4, verts + 2);
    glVertexAttribPointer(2, 4, GL_FLOAT, 0, VN * 4, verts + 4);
    glVertexAttribPointer(3, 1, GL_FLOAT, 0, VN * 4, verts + 8);
    for (i = 0; i < 4; i++) {
        glEnableVertexAttribArray(i);
    }
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_DITHER);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glViewport(0, 0, win_w, win_h);
}

#ifdef VIEWTEST
static EGLSurface (*eglCreatePbufferSurface)(EGLDisplay, EGLConfig, const EGLint *);
static void (*glReadPixels)(GLint, GLint, GLsizei, GLsizei, GLenum, GLenum, void *);

int main(int argc, char **argv) {
    EGLint cfg_a[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
                      EGL_ALPHA_SIZE, 8, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_NONE};
    EGLint pb[] = {EGL_WIDTH, 1440, EGL_HEIGHT, 542, EGL_NONE}, ctx_attr[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLConfig cfg = NULL;
    EGLint n = 0;
    EGLSurface surf;
    EGLDisplay dpy;
    void *legl;
    unsigned char *px = malloc(SW * 542 * 4);
    const char *out;
    FILE *o;
    int y, x, r = 0;
    if (argc < 5) {
        return 2;
    }
    legl = open_lib("libEGL.so.1");
    *(void **) &getproc = dlsym(legl, "eglGetProcAddress");
    load_gl(legl, NULL);
    SYM(legl, eglCreatePbufferSurface);
    SYM(legl, glReadPixels);
    dpy = eglGetDisplay(NULL);
    if (!eglInitialize(dpy, NULL, NULL) || !eglChooseConfig(dpy, cfg_a, &cfg, 1, &n) || n < 1) {
        say("no EGL here\n");
        return 1;
    }
    surf = eglCreatePbufferSurface(dpy, cfg, pb);
    if (!eglMakeCurrent(dpy, surf, surf, eglCreateContext(dpy, cfg, NULL, ctx_attr))) {
        say("no context 0x%x\n", eglGetError());
        return 1;
    }
    artdir = argv[2];
    if (loadpack(argv[1]) != 0) {
        say("bad pack\n");
        return 1;
    }
    gl_setup();
    if (make_textures() != 0) {
        say("glyph texture full\n");
        return 1;
    }
    if (!strcmp(argv[3], "-anim")) { /* -anim PREFIX FPS N OUT.raw [d]: payloads PREFIX-000.ttf ..., one per frame; d: the stock dials */
        int k, nf = atoi(argv[6]);
        float fps = (float) atof(argv[5]);
        dials = argc > 8;
        o = fopen(argv[7], "wb");
        hidden = 0;
        for (k = 0; k < nf; k++) {
            char name[512];
            FILE *f;
            long long t0;
            snprintf(name, sizeof name, "%s-%03d.ttf", argv[4], k);
            f = fopen(name, "rb");
            shown.n = f ? (int) fread(shown.b, 1, MAXP, f) : 0;
            if (f) {
                fclose(f);
            }
            test_us = 1000000 + (long long) (k * 1e6 / fps);
            t0 = mono_us();
            r = draw_frame(&shown);
            glReadPixels(0, 0, 1440, 542, GL_RGBA, GL_UNSIGNED_BYTE, px);
            if (k % 40 == 0) {
                say("%d: %d slots %d calls %lld us, err 0x%x\n", k, r, draws, mono_us() - t0, glGetError());
            }
            for (y = 0; y < SH; y++) {
                for (x = 0; x < SW; x++) {
                    fwrite(px + 4 * ((541 - y) * SW + x), 1, 3, o);
                }
            }
        }
        fclose(o);
        return 0;
    }
    if (!strcmp(argv[3], "-u") && argc > 6) {
        int want = atoi(argv[5]), got = 0;
        long long t0 = mono_us();
        feed_fd = feed_open(atoi(argv[4]));
        say("listening\n");
        while (got < want && mono_us() - t0 < 60000000LL && (!feed_at || mono_us() - feed_at < 2000000LL)) {
            feed_wait(100);
            if (feed_poll()) {
                got++;
                if (!hidden) {
                    r = draw_frame(&shown);
                }
            }
        }
        say("%d new pictures, %d frames, %d bad, %d with lost parts, %d shape resets, %s at the end\n", got, feed_n, feed_bad,
            feed_lost, resets, hidden ? "off" : "showing");
        out = argv[6];
    } else {
        FILE *f = fopen(argv[3], "rb");
        shown.n = f ? (int) fread(shown.b, 1, MAXP, f) : 0;
        out = argv[4];
        hidden = 0;
        draw_frame(&shown); /* once to fill the mask cache */
    }
    if (hidden) {
        draw_blank();
    } else {
        r = draw_frame(&shown);
    }
    say("%d slots, %d bytes, %d draw calls, %d masks, %d not in the pack, GL error 0x%x\n", r, shown.n, draws, nshape, missing,
        glGetError());
    glReadPixels(0, 0, 1440, 542, GL_RGBA, GL_UNSIGNED_BYTE, px);
    o = fopen(out, "wb");
    for (y = 0; y < SH; y++) {
        for (x = 0; x < SW; x++) {
            fwrite(px + 4 * ((541 - y) * SW + x), 1, 3, o);
        }
    }
    fclose(o);
    return r < 0;
}

#else
/* ---------------------------------------------------------------- the car */

static int (*display_init)(int *, int *);
static int (*display_create_window)(EGLDisplay, EGLConfig, int, int, int, NativeWindowType *, void **);
static int (*display_deinit)(void);
static EGLSurface (*eglCreateWindowSurface)(EGLDisplay, EGLConfig, NativeWindowType, const EGLint *);
static EGLBoolean (*eglSwapBuffers)(EGLDisplay, EGLSurface);
static EGLBoolean (*eglSwapInterval)(EGLDisplay, EGLint);
static EGLBoolean (*eglTerminate)(EGLDisplay);

static int cmp_i(const void *a, const void *b) {
    return *(const int *) a - *(const int *) b;
}

#define STATS 512
static int iv[STATS], swp[STATS], drw[STATS], age[STATS];

/* Sorts a; the middle value. */
static int p50(int *a, int n) {
    if (!n) {
        return 0;
    }
    qsort(a, n, sizeof(int), cmp_i);
    return a[n / 2];
}

static void put_flag(const char *flag, const char *mode) {
    FILE *f = fopen(flag, "w");
    if (f) {
        fprintf(f, "%s\n", mode);
        fclose(f);
    } else {
        say("ttvlive: cannot write %s\n", flag);
    }
}

/* The order file: 1 = there and whole (line, its seconds and mode), 0 = gone, -1 = half written, look again. */
static int read_order(const char *name, char *line, int size, int *secs, char *mode) {
    FILE *f = fopen(name, "r");
    int ok;
    if (!f) {
        return 0;
    }
    ok = fgets(line, size, f) != NULL && strchr(line, '\n') && sscanf(line, "%d %7s", secs, mode) == 2
        && (!strcmp(mode, "under") || !strcmp(mode, "over") || !strcmp(mode, "hold"));
    fclose(f);
    return ok ? 1 : -1;
}

static int was_prio;

/* Keeps ssh's Ctrl-C and hang-ups away from us, and from the threads the display libraries start. */
static void detach(void) {
    sigset_t s;
    int fd;
    /* the jar may be our parent: keep none of its sockets, its ports must be free when the HMI restarts */
    for (fd = 3; fd < 1024; fd++) {
        close(fd);
    }
#ifdef __QNX__
    was_prio = getprio(0);
    setprio(0, 10); /* what an ssh shell has, whoever starts us */
#endif
    sigemptyset(&s);
    sigaddset(&s, SIGINT);
    sigaddset(&s, SIGTERM);
    sigaddset(&s, SIGHUP);
    sigaddset(&s, SIGQUIT);
    sigaddset(&s, SIGTSTP);
    sigaddset(&s, SIGTTOU);
    sigprocmask(SIG_BLOCK, &s, NULL);
    signal(SIGPIPE, SIG_IGN);
    setsid();
}

#define LOGMAX 1000000L

int main(int argc, char **argv) {
    int did = 61, secs = 0, port = 49172, i, dw = 0, dh = 0, active = 0, fresh;
    const char *logname = "/tmp/ttvlive.log", *pack = "/mnt/app/root/tt/view/car.ttv";
    const char *flag = "/tmp/tt-ovl-view", *go = "/tmp/tt-view-go";
    char order[64] = "", line[64], mode[8] = "under", want[8];
    EGLint cfg_a[] = {EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 0,
                      EGL_SAMPLE_BUFFERS, 0, EGL_SAMPLES, 0, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_NONE};
    EGLint ctx_attr[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLConfig cfg = NULL;
    EGLint n = 0;
    EGLDisplay dpy;
    EGLSurface surf;
    EGLContext ctx;
    NativeWindowType native = NULL;
    void *kdwin = NULL;
    long long start, last = 0, report = 0, flag_at = 0, look = 0, leave = 0, bad_at = 0;
    int fed, slows = 0, ni = 0, nd = 0, na = 0, drawn = 0, total = 0, prev = 0, blank = 1, count = 0, seen = 0, paused = 0;
    for (i = 1; i + 1 < argc; i += 2) {
        const char *o = argv[i], *v = argv[i + 1];
        if (!strcmp(o, "-d")) did = atoi(v);
        else if (!strcmp(o, "-W")) win_w = atoi(v);
        else if (!strcmp(o, "-H")) win_h = atoi(v);
        else if (!strcmp(o, "-l")) logname = v;
        else if (!strcmp(o, "-p")) pack = v;
        else if (!strcmp(o, "-a")) artdir = v;
        else if (!strcmp(o, "-u")) port = atoi(v);
        else if (!strcmp(o, "-F")) flag = v;
        else if (!strcmp(o, "-G")) go = v;
        else break;
    }
    if (i < argc) {
        fprintf(stderr, "usage: ttvlive [-d ID] [-W W] [-H H] [-l LOG] [-p PACK] [-a ARTDIR] [-u PORT] [-F FILE] [-G FILE]\n");
        return 2;
    }
    detach();
    if (strcmp(logname, "-")) {
        logfp = fopen(logname, "a");
    }
    if (loadpack(pack) != 0) {
        say("ttvlive: %s missing or not a TTV1 pack\n", pack);
        return 1;
    }
    feed_fd = feed_open(port);
    if (feed_fd < 0) {
        say("ttvlive: cannot listen on 127.0.0.1:%d (is another ttvlive running?)\n", port);
        return 1;
    }
    {
        void *ldi = open_lib("libdisplayinit.so"), *legl = open_lib("libEGL.so"), *lgl = open_lib("libGLESv2.so");
        SYM(ldi, display_init);
        SYM(ldi, display_create_window);
        SYM(ldi, display_deinit);
        load_gl(legl, lgl);
        SYM(legl, eglCreateWindowSurface);
        SYM(legl, eglSwapBuffers);
        SYM(legl, eglTerminate);
        *(void **) &eglSwapInterval = dlsym(legl, "eglSwapInterval");
    }
    if (!display_init(&dw, &dh)) {
        say("ttvlive: display_init failed\n");
        return 1;
    }
    say("ttvlive: display %d x %d, window id %d, %d x %d\n", dw, dh, did, win_w, win_h);
    dpy = eglGetDisplay(NULL);
    if (!dpy || !eglInitialize(dpy, NULL, NULL)) {
        say("ttvlive: EGL init failed\n");
        display_deinit();
        return 1;
    }
    if (!eglChooseConfig(dpy, cfg_a, &cfg, 1, &n) || n < 1) {
        say("ttvlive: no EGL config (error 0x%x)\n", eglGetError());
        eglTerminate(dpy);
        display_deinit();
        return 1;
    }
    if (!display_create_window(dpy, cfg, win_w, win_h, did, &native, &kdwin)) {
        say("ttvlive: display_create_window failed\n");
        eglTerminate(dpy);
        display_deinit();
        return 1;
    }
    surf = eglCreateWindowSurface(dpy, cfg, native, NULL);
    ctx = surf ? eglCreateContext(dpy, cfg, NULL, ctx_attr) : NULL;
    if (!surf || !ctx || !eglMakeCurrent(dpy, surf, surf, ctx)) {
        say("ttvlive: surface/context failed (error 0x%x)\n", eglGetError());
        return 1; /* in no layer list yet */
    }
    if (eglSwapInterval) {
        eglSwapInterval(dpy, 1);
    }
    say("ttvlive: user %d, priority %d\n", (int) getuid(), was_prio);
    start = mono_us();
    gl_setup();
    if (make_textures() != 0) {
        say("ttvlive: the glyph texture is full, some signs will be missing\n");
    }
    draw_blank();
    eglSwapBuffers(dpy, surf);
    say("ttvlive: ready in %.0f ms, listening on 127.0.0.1:%d, stays until the MMI restarts\n",
        (mono_us() - start) / 1000.0, port);
    for (;;) {
        long long now = mono_us();
        int news;
        if (now >= look) {
            int got = read_order(go, line, sizeof line, &i, want);
            look = now + 200000LL;
            if (got > 0 && strcmp(line, order)) {
                strcpy(order, line);
                secs = i;
                fresh = !active || strcmp(mode, want);
                strcpy(mode, want);
                if (!active) {
                    hidden = 1; /* so the first frame is drawn even if it equals the last one shown */
                    blank = 0;
                }
                active = 1;
                leave = 0;
                start = now;
                report = now + 5000000LL;
                ni = nd = na = drawn = 0;
                seen = feed_n;
                paused = 0;
                if (fresh) {
                    put_flag(flag, mode);
                    flag_at = now + 1000000LL;
                }
                say("ttvlive: view on, %d s, %s\n", secs, mode);
            } else if (active && (got == 0 || (secs > 0 && now - start >= secs * 1000000LL))) {
                say("ttvlive: stopping, the jar takes the view back\n");
                if (got) {
                    unlink(go);
                }
                unlink(flag);
                paused = 0;
                order[0] = 0;
                active = 0;
                leave = now + 3000000LL;
            }
        }
        if (leave && now >= leave) {
            leave = 0;
            say("ttvlive: off after %d drawn frames, its window stays\n", total);
            total = 0;
        }
        if (!active && !leave) {
            feed_poll(); /* nothing is drawn, the last picture stays in the window */
            usleep(200000);
            continue;
        }
        if (active && !paused && now >= flag_at) {
            utime(flag, NULL);
            flag_at = now + 1000000LL;
        }
        news = feed_poll();
        if (!hidden && !leave && mono_us() - feed_at > 2500000LL) {
            hidden = 1;
            news = 1;
            say("ttvlive: no feed for 2.5 s, blank\n");
        }
        fed = news;
        /* the animation runs at the display's pace; the background on its own only while no rpm comes */
        if (!news && !hidden && !leave && !paused && (start_busy() || (bg_live() && mono_us() - last >= 30000LL))) {
            news = 1;
        }
        if (leave && hidden) {
            news = 0; /* the last picture stays until the jar's own view is up */
        }
        if (paused) {
            usleep(500000); /* one try every half second */
        }
        if (!paused && (!news || (hidden && blank))) {
            prev = 0;
            feed_wait(!hidden && !leave && bg_live() ? 10 : 50);
        } else {
            long long t0 = mono_us(), t1, t2;
            if (hidden) {
                start_reset();
                moving = slow = slows = 0;
                mv = 0;
                draw_blank();
                blank = 1;
            } else {
                count = draw_frame(&shown);
                blank = 0;
            }
            t1 = mono_us();
            if (eglSwapBuffers(dpy, surf)) {
                if (paused) {
                    say("ttvlive: swaps work again\n");
                    put_flag(flag, mode);
                }
                bad_at = 0;
                paused = 0;
            } else if (!bad_at) {
                bad_at = mono_us();
                say("ttvlive: swap failed (error 0x%x)\n", eglGetError());
            } else if (active && !paused && mono_us() - bad_at > 5000000LL) {
                /* the display took our picture away: the jar draws until a swap works again */
                say("ttvlive: no swap for 5 s, the jar takes the view back\n");
                unlink(flag);
                paused = 1;
            }
            t2 = mono_us();
            if (nd < STATS) {
                drw[nd] = (int) (t1 - t0);
                swp[nd++] = (int) (t2 - t1);
            }
            if (prev && ni < STATS) {
                iv[ni++] = (int) (t2 - last);
            }
            if (fed && !hidden && u32(shown.b) && na < STATS) {
                int a = (int) (wall_ms32() - u32(shown.b));
                if (a >= 0 && a < 1000) {
                    age[na++] = a;
                }
            }
            last = t2;
            prev = 1;
            drawn++;
            total++;
        }
        now = mono_us();
        if (now >= report && logfp && ftell(logfp) > LOGMAX) { /* /tmp is memory */
            ni = nd = na = drawn = 0;
            report = now + 5000000LL;
        }
        if (now >= report) {
            int d5 = p50(drw, nd), s5 = p50(swp, nd), i5 = p50(iv, ni), a5 = p50(age, na);
            say("ttvlive %lld s: %s, %d frames in, %d drawn in 5 s, draw p50 %.1f max %.1f ms, swap p50 %.1f max %.1f ms, "
                "back to back %.1f ms, rpm arrival to shown p50 %d max %d ms, %d slots, %d calls, %d masks, %d resets, "
                "%d lost, %d bad, %d not in the pack, background %s\n",
                (now - start) / 1000000LL, hidden ? "view off" : "showing", feed_n - seen, drawn, d5 / 1000.0,
                nd ? drw[nd - 1] / 1000.0 : 0.0, s5 / 1000.0, nd ? swp[nd - 1] / 1000.0 : 0.0, i5 / 1000.0, a5,
                na ? age[na - 1] : 0, count, draws, nshape, resets, feed_lost, feed_bad, missing, slow ? "still, too slow" : mv > 0 ? "moves" : "still");
            if (moving && !slow && !hidden && !start_busy()) { /* a frame over 25 ms twice in a row: the rpm matters more */
                slows = nd > 20 && d5 + s5 > 25000 ? slows + 1 : 0;
                if (slows == 2) {
                    slow = 1;
                    say("ttvlive: too slow with the moving background, it stands still until the view is switched on again\n");
                }
            }
            ni = nd = na = drawn = 0;
            missing = 0;
            seen = feed_n;
            report = now + 5000000LL;
        }
    }
}
#endif
