/*
 * ttovl: native overlay test for the TT cockpit (QNX 6.5, MIB2 High, NVIDIA display manager).
 *
 * Opens its own display-manager window (displayable id 61 by default) the way the stock test
 * client /eso/bin/apps/dmminimal does, and draws one horizontal bar driven by the same demo sweep
 * as the jar's `tele demo sweep` (5 s cycle: idle, 5000 rpm/s ramp, limiter, drop). It measures how
 * smoothly a native program can draw next to the Java HMI: frame interval and swap time, printed
 * every 2 s and written to a log. Nothing is fed from the jar yet.
 *
 *   ttovl [-d ID] [-W W] [-H H] [-a 0|1] [-t SEC] [-l LOG] [-y Y]
 *     -d  displayable id, default 61 (put it in a layer list: dmdt dc 905 61 16 19; dmdt sc 0 905)
 *     -W -H  window size, default 1440 x 542 (the HMI layer's size)
 *     -a  1 = ask for an 8-bit alpha channel (default), 0 = dmminimal's exact config (no alpha)
 *     -t  stop after SEC seconds, default 120 (Ctrl-C stops earlier)
 *     -l  log file, default /tmp/ttovl.log ("-" for none)
 *     -y  bar top in window pixels, default 432 (the gap under the temperature row)
 *
 * No link-time dependency on the NVIDIA libraries: libdisplayinit.so, libEGL.so and libGLESv2.so
 * are opened with dlopen, so this builds with the plain QNX 6.5 toolchain. Run it with the same
 * LD_LIBRARY_PATH as dmminimal:
 *   /eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
 *
 * Calls as found in the firmware (dmminimal, libdisplayinit.so):
 *   int display_init(int *w, int *h)                       1 = ok, fills the display size
 *   int display_create_window(EGLDisplay, EGLConfig, int w, int h, int id,
 *                             NativeWindowType *native, void **kdWindow)   1 = ok
 *       (caption property 0x45 = "%d" id, size 0x42 = {w, h}, then kdRealizeWindow)
 *   int display_destroy_window(void *kdWindow)
 *   int display_deinit(void)
 */
#include <dlfcn.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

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
#define GL_SRC_ALPHA 0x0302
#define GL_ONE_MINUS_SRC_ALPHA 0x0303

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
static void (*glUniform4f)(GLint, GLfloat, GLfloat, GLfloat, GLfloat);
static void (*glVertexAttribPointer)(GLuint, GLint, GLenum, unsigned char, GLsizei, const void *);
static void (*glEnableVertexAttribArray)(GLuint);
static void (*glDrawArrays)(GLenum, GLint, GLsizei);
static void (*glEnable)(GLenum);
static void (*glBlendFunc)(GLenum, GLenum);

static FILE *logfp;
static volatile sig_atomic_t stop;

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

static long now_ms(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000L + t.tv_nsec / 1000000L;
}

static long now_us(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000000L + t.tv_nsec / 1000L;
}

/* Same as TeleLink.sweepRpm (tele54): 5 s cycle. */
static int sweep_rpm(long now)
{
    long c = now % 5000L;
    if (c < 1200) {
        return 1500;
    }
    c -= 1200;
    if (c < 1080) {
        return (int) (1500 + 5 * c);
    }
    c -= 1080;
    if (c < 1000) {
        return (int) (6800 + (c % 100) * 3 / 2);
    }
    c -= 1000;
    if (c < 600) {
        long r = 6950 - 9 * c;
        return r < 1500 ? 1500 : (int) r;
    }
    return 1500;
}

static void on_signal(int s)
{
    (void) s;
    stop = 1;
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
static GLint u_color;

/* Rectangle in window pixels (top-left origin), colour 0-255. */
static void rect(int x, int y, int w, int h, int r, int g, int b, int a)
{
    GLfloat x0 = 2.0f * x / win_w - 1.0f;
    GLfloat x1 = 2.0f * (x + w) / win_w - 1.0f;
    GLfloat y0 = 1.0f - 2.0f * y / win_h;
    GLfloat y1 = 1.0f - 2.0f * (y + h) / win_h;
    GLfloat v[8];
    v[0] = x0; v[1] = y0; v[2] = x1; v[3] = y0; v[4] = x0; v[5] = y1; v[6] = x1; v[7] = y1;
    glUniform4f(u_color, r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f);
    glVertexAttribPointer(0, 2, GL_FLOAT, 0, 0, v);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

static int cmp_long(const void *a, const void *b)
{
    long x = *(const long *) a, y = *(const long *) b;
    return x < y ? -1 : x > y;
}

#define STATS 512

int main(int argc, char **argv)
{
    int did = 61, alpha = 1, secs = 120, bar_y = 432, i;
    const char *logname = "/tmp/ttovl.log";
    for (i = 1; i + 1 < argc; i += 2) {
        if (!strcmp(argv[i], "-d")) did = atoi(argv[i + 1]);
        else if (!strcmp(argv[i], "-W")) win_w = atoi(argv[i + 1]);
        else if (!strcmp(argv[i], "-H")) win_h = atoi(argv[i + 1]);
        else if (!strcmp(argv[i], "-a")) alpha = atoi(argv[i + 1]);
        else if (!strcmp(argv[i], "-t")) secs = atoi(argv[i + 1]);
        else if (!strcmp(argv[i], "-l")) logname = argv[i + 1];
        else if (!strcmp(argv[i], "-y")) bar_y = atoi(argv[i + 1]);
        else {
            fprintf(stderr, "usage: ttovl [-d ID] [-W W] [-H H] [-a 0|1] [-t SEC] [-l LOG] [-y Y]\n");
            return 2;
        }
    }
    if (strcmp(logname, "-")) {
        logfp = fopen(logname, "a");
    }
    signal(SIGINT, on_signal);
    signal(SIGTERM, on_signal);
    signal(SIGHUP, on_signal);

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
    SYM(lgl, "glUniform4f", glUniform4f, 1);
    SYM(lgl, "glVertexAttribPointer", glVertexAttribPointer, 1);
    SYM(lgl, "glEnableVertexAttribArray", glEnableVertexAttribArray, 1);
    SYM(lgl, "glDrawArrays", glDrawArrays, 1);
    SYM(lgl, "glEnable", glEnable, 1);
    SYM(lgl, "glBlendFunc", glBlendFunc, 1);

    int dw = 0, dh = 0;
    if (!display_init(&dw, &dh)) {
        say("ttovl: display_init failed\n");
        return 1;
    }
    say("ttovl: display %d x %d, window id %d, %d x %d, alpha %s\n", dw, dh, did, win_w, win_h, alpha ? "asked" : "none");

    EGLDisplay dpy = eglGetDisplay(NULL);
    if (!dpy || !eglInitialize(dpy, NULL, NULL)) {
        say("ttovl: EGL init failed\n");
        display_deinit();
        return 1;
    }
    /* dmminimal's config (RGB 8, depth 16, no multisampling, ES2), plus alpha 8 when -a 1 */
    EGLint cfg_a[] = {EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 16,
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
        "attribute vec2 p;\nvoid main(){ gl_Position = vec4(p, 0.0, 1.0); }\n"));
    glAttachShader(prog, shader(GL_FRAGMENT_SHADER,
        "precision mediump float;\nuniform vec4 c;\nvoid main(){ gl_FragColor = c; }\n"));
    glBindAttribLocation(prog, 0, "p");
    glLinkProgram(prog);
    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        say("ttovl: program link failed\n");
        stop = 1;
    }
    glUseProgram(prog);
    u_color = glGetUniformLocation(prog, "c");
    glEnableVertexAttribArray(0);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glViewport(0, 0, win_w, win_h);
    say("ttovl: drawing; stops after %d s or Ctrl-C\n", secs);

    /* bar geometry (render approved 2026-12-05: gap under the temperature row) */
    const int x0 = 390, x1 = 1050, bh = 14, red = 6200, full = 7000;
    const int xr = x0 + (x1 - x0) * red / full;
    long start = now_ms(), last = now_us(), report = start + 2000;
    long iv[STATS], sw[STATS];
    int ni = 0, frames = 0, total = 0;
    long maxiv = 0, maxsw = 0;
    while (!stop && now_ms() - start < secs * 1000L) {
        long t = now_ms();
        int rpm = sweep_rpm(t);
        int f = x0 + (x1 - x0) * (rpm > full ? full : rpm) / full;
        glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        glClear(GL_COLOR_BUFFER_BIT);
        rect(x0, bar_y, x1 - x0, bh, 40, 48, 60, 128);                       /* track, half transparent */
        rect(x0, bar_y, (f < xr ? f : xr) - x0, bh, 230, 243, 255, 255);     /* fill */
        if (f > xr) {
            rect(xr, bar_y, f - xr, bh, 232, 48, 58, 255);                    /* past the shift point */
        }
        rect(xr, bar_y - 4, 2, bh + 8, 232, 48, 58, 255);                    /* shift mark */
        long s0 = now_us();
        eglSwapBuffers(dpy, surf);
        long s1 = now_us();
        long d = s1 - last;
        last = s1;
        if (ni < STATS) {
            iv[ni] = d;
            sw[ni] = s1 - s0;
            ni++;
        }
        if (d > maxiv) maxiv = d;
        if (s1 - s0 > maxsw) maxsw = s1 - s0;
        frames++;
        total++;
        if (t >= report) {
            long a[STATS], b[STATS];
            memcpy(a, iv, ni * sizeof(long));
            memcpy(b, sw, ni * sizeof(long));
            qsort(a, ni, sizeof(long), cmp_long);
            qsort(b, ni, sizeof(long), cmp_long);
            char line[200];
            snprintf(line, sizeof line,
                     "ttovl %ld s: %d frames/2s (%.1f fps), interval p50 %.1f p95 %.1f max %.1f ms, swap p50 %.1f max %.1f ms, rpm %d",
                     (t - start) / 1000, frames, frames / 2.0, a[ni / 2] / 1000.0, a[ni * 95 / 100] / 1000.0,
                     maxiv / 1000.0, b[ni / 2] / 1000.0, maxsw / 1000.0, rpm);
            say("%s\n", line);
            frames = 0;
            ni = 0;
            maxiv = 0;
            maxsw = 0;
            report += 2000;
        }
    }
    say("ttovl: stopping after %d frames\n", total);
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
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
}
