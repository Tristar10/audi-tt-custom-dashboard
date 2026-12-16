/*
 * ttview: the telemetry view drawn natively (option B, step 1, 2026-12-09), PC check first.
 *
 * The jar keeps deciding what the view shows (TeleLayout: boxes, slanted bars, texts, icons, the
 * rev strip); ttview draws it. Everything that never changes on a page comes from one picture (the
 * page's reference frame "static PAGE"); the rest is drawn here, slot by slot, in the jar's order:
 *   BOX    filled rectangle (rotated about its left middle when rot != 0)
 *   QUAD   filled four-corner polygon, 8 x 8 samples per pixel
 *   TEXT   glyphs from the car's own glyph sheets (TTV1 pack, ViewPack), placed with the car's own
 *          widths (metrics.txt: EALManager.getTextWidth per character, number pairs, whole strings):
 *          the light and the dark numbers come from the same sheets, so they match in size
 *   ICON   the jar's own icon pictures (TeleIcons, in the pack, white), tinted
 *   STRIP  the rev strip pictures (TTS4, as ttovl), the lit or the all-red one cut at w, or the track
 * Rotated texts and icons are drawn upright and turned (bilinear), about the slot's (x, y), as the jar.
 *
 * PC check (no display):
 *   gcc -O2 -DPCTEST ttview.c -o ttview-pc -lm
 *   ttview-pc VIEW.ttv STRIP.rgba STATIC.rgb STATIC.txt FRAME.txt OUT.rgb [CLIP.a8]
 *     STATIC.rgb   the page's static reference frame, 1440 x 540 RGB
 *     STATIC.txt   its slot list (which slots change: column dyn)
 *     FRAME.txt    the slot list of the frame to draw (same slots, values, column vis)
 *     CLIP.a8      the simulator's visible area (PC only: the car's stock parts do this there)
 * then compare OUT.rgb with the frame's own shot (ViewPack diff).
 */
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SW 1440
#define SH 540
#define MAXS 600

enum { BOX = 0, TEXT = 1, QUAD = 2, ICON = 3, STRIP = 4, IMAGE = 5 };

/* ---------------------------------------------------------------- pack (TTV1) */

typedef struct {
    int code, adv, ox, oy, w, h;
    unsigned char *a;
    int tx, ty; /* ttvlive: place in its texture */
} Glyph;

typedef struct {
    int k, bold, size, fs, n;
    Glyph *g;
} Style;

typedef struct { int style, a, b, d; } Kern;
typedef struct { int style, width, len; unsigned short *c; } Str;
typedef struct { int id, w, h; unsigned char *px; int tx, ty; } Icon;

static Style *styles;
static int nstyles;
static Kern *kerns;
static int nkerns;
static Str *strs;
static int nstrs;
static Icon *icons;
static int nicons;

static unsigned char *pk;
static long pkn, pkp;

static int rd32(void) {
    unsigned char *p = pk + pkp;
    pkp += 4;
    return (int) ((unsigned) p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3]);
}

static unsigned char *loadfile(const char *f, long *n) {
    FILE *fp = fopen(f, "rb");
    unsigned char *b;
    if (!fp) {
        return 0;
    }
    fseek(fp, 0, SEEK_END);
    *n = ftell(fp);
    fseek(fp, 0, SEEK_SET);
    b = malloc(*n + 1);
    if (fread(b, 1, *n, fp) != (size_t) *n) {
        fclose(fp);
        free(b);
        return 0;
    }
    fclose(fp);
    return b;
}

static int loadpack(const char *f) {
    int i, j;
    pk = loadfile(f, &pkn);
    if (!pk || pkn < 8 || memcmp(pk, "TTV1", 4)) {
        return -1;
    }
    pkp = 4;
    nstyles = rd32();
    styles = calloc(nstyles, sizeof(Style));
    for (i = 0; i < nstyles; i++) {
        Style *s = &styles[i];
        s->k = rd32();
        s->bold = rd32();
        s->size = rd32();
        s->fs = rd32();
        s->n = rd32();
        s->g = calloc(s->n, sizeof(Glyph));
        for (j = 0; j < s->n; j++) {
            Glyph *g = &s->g[j];
            g->code = rd32();
            g->adv = rd32();
            g->ox = rd32();
            g->oy = rd32();
            g->w = rd32();
            g->h = rd32();
            g->a = pk + pkp;
            pkp += (long) g->w * g->h;
        }
    }
    nkerns = rd32();
    kerns = calloc(nkerns + 1, sizeof(Kern));
    for (i = 0; i < nkerns; i++) {
        kerns[i].style = rd32();
        kerns[i].a = rd32();
        kerns[i].b = rd32();
        kerns[i].d = rd32();
    }
    nstrs = rd32();
    strs = calloc(nstrs + 1, sizeof(Str));
    for (i = 0; i < nstrs; i++) {
        strs[i].style = rd32();
        strs[i].width = rd32();
        strs[i].len = rd32();
        strs[i].c = malloc(2 * strs[i].len + 2);
        for (j = 0; j < strs[i].len; j++) {
            strs[i].c[j] = (unsigned short) (pk[pkp] << 8 | pk[pkp + 1]);
            pkp += 2;
        }
    }
    nicons = rd32();
    icons = calloc(nicons + 1, sizeof(Icon));
    for (i = 0; i < nicons; i++) {
        icons[i].id = rd32();
        icons[i].w = rd32();
        icons[i].h = rd32();
        icons[i].px = pk + pkp;
        pkp += 4L * icons[i].w * icons[i].h;
    }
    return pkp == pkn ? 0 : -2;
}

/* ---------------------------------------------------------------- strip pictures (TTS4) */

static int sx0, sy0, sw, sh;
static unsigned char *pic_lit, *pic_red, *pic_track;

static int loadstrip(const char *f) {
    long n;
    unsigned char *b = loadfile(f, &n);
    if (!b || memcmp(b, "TTS4", 4)) {
        return -1;
    }
    pk = b;
    pkp = 4;
    sx0 = rd32();
    sy0 = rd32();
    sw = rd32();
    sh = rd32();
    pic_lit = b + pkp;
    pic_red = pic_lit + 4L * sw * sh;
    pic_track = pic_red + 4L * sw * sh;
    return 0;
}

/*
 * The jar's own art files (TeleView.CAR_FILES), read from its folder: car pictures, notch glow,
 * Sport bloom, emblem. IMAGE slots name them by number (size). Straight RGBA, premultiplied here
 * with the jar's whole-number division.
 */
static const struct {
    const char *name;
    int w, h;
} ART[] = {{"hx-car-up", 128, 264}, {"hx-car-side", 384, 186}, {"notch-glow", 248, 124}, {"sp-chibi-white", 69, 96},
           {"sp-chibi-doll", 73, 86}, {"sp-bloom", 256, 256}, {"sp-emblem", 340, 340}, {"sp-bloom-hot", 256, 256}};
#define NART ((int) (sizeof ART / sizeof ART[0]))
static unsigned char *art[sizeof ART / sizeof ART[0]];

static unsigned char *loadrgba(const char *dir, const char *name, int w, int h) {
    char f[512];
    long n = 0, j;
    unsigned char *p;
    snprintf(f, sizeof f, "%s/%s.rgba", dir, name);
    p = loadfile(f, &n);
    if (!p || n != 4L * w * h) {
        free(p);
        return NULL;
    }
    for (j = 0; j < n; j += 4) {
        int a = p[j + 3];
        p[j] = (unsigned char) (p[j] * a / 255);
        p[j + 1] = (unsigned char) (p[j + 1] * a / 255);
        p[j + 2] = (unsigned char) (p[j + 2] * a / 255);
    }
    return p;
}

/* The art, and the jar's strip pictures in place of the TTS4 ones. Returns how many were read. */
static int loadart(const char *dir) {
    unsigned char *lit, *red, *track;
    int i, got = 0;
    if (!sw) { /* no TTS4 file: TeleStrip's box */
        sx0 = 12;
        sy0 = 116;
        sw = 1416;
        sh = 176;
    }
    for (i = 0; i < NART; i++) {
        art[i] = loadrgba(dir, ART[i].name, ART[i].w, ART[i].h);
        got += art[i] != NULL;
    }
    lit = loadrgba(dir, "strip-lit", sw, sh);
    red = loadrgba(dir, "strip-red", sw, sh);
    track = loadrgba(dir, "strip-track", sw, sh);
    if (lit && red && track) {
        pic_lit = lit;
        pic_red = red;
        pic_track = track;
        got += 3;
    }
    return got;
}

/* ---------------------------------------------------------------- the frame */

static float *fb;           /* RGB, 0..255 */
static unsigned char *clip; /* optional coverage of the visible area */
/*
 * Draw order: the static picture already holds every fixed slot, also those that lie on top of a
 * changing one (a shadow, a dark card, a highlight). first[] = the first changing slot on each
 * pixel (PASS_MARK). Fixed slots above it are first taken off the picture again, last one first
 * (PASS_OFF: dst = (dst - src) / (1 - a)), then everything is drawn in the jar's order (PASS_DRAW),
 * a fixed slot only where a changing one lies below it. fb is float so this does not add up errors.
 */
enum { PASS_MARK, PASS_OFF, PASS_DRAW };
static short *first;
static int pass, cur, curdyn;
/*
 * The car's look (2026-12-16, measured on its own frames): the jar multiplies a picture's colour by
 * its alpha (TeleView.put) and the HMI's blending multiplies by alpha again, so half-transparent
 * boxes, quads, icons and soft edges come out darker than the layout says: dst = c a a + dst (1 - a).
 * Texts blend normally. 0 = the simulator's look (plain alpha).
 */
static int carlook = 1;
static int istext;
static double turn_dx, turn_dy; /* turned texts: shift in the text's own directions, pixels */

/* premultiplied source (0..1 each) over the frame pixel */
static void put(int x, int y, float r, float g, float b, float a) {
    float *p;
    float c;
    int i;
    if (x < 0 || y < 0 || x >= SW || y >= SH || a <= 0) {
        return;
    }
    i = y * SW + x;
    if (pass == PASS_MARK) {
        if (!first[i]) {
            first[i] = (short) cur;
        }
        return;
    }
    if (!curdyn && (!first[i] || first[i] > cur)) {
        return;
    }
    if (carlook && !istext) {
        r *= a;
        g *= a;
        b *= a;
    }
    if (clip) {
        c = clip[y * SW + x] / 255.0f;
        if (c <= 0) {
            return;
        }
        r *= c;
        g *= c;
        b *= c;
        a *= c;
    }
    p = fb + 3 * i;
    if (pass == PASS_OFF) {
        if (a < 0.98f) { /* under an opaque one nothing shows */
            p[0] = (p[0] - r * 255) / (1 - a);
            p[1] = (p[1] - g * 255) / (1 - a);
            p[2] = (p[2] - b * 255) / (1 - a);
        }
        return;
    }
    p[0] = r * 255 + p[0] * (1 - a);
    p[1] = g * 255 + p[1] * (1 - a);
    p[2] = b * 255 + p[2] * (1 - a);
}

/* colour (rgba) at coverage cov 0..1 */
static void putc_(int x, int y, unsigned int rgba, float cov) {
    float a = (rgba & 255) / 255.0f * cov;
    put(x, y, (rgba >> 24) / 255.0f * a, ((rgba >> 16) & 255) / 255.0f * a, ((rgba >> 8) & 255) / 255.0f * a, a);
}

/*
 * A premultiplied RGBA picture (w x h, bytes) whose upright top-left is at (px, py), turned by deg
 * about (cx, cy), tinted by rgba (multiplied; white pictures take the slot's colour). Upright: copied.
 */
static void picture(const unsigned char *src, int w, int h, double px, double py, double deg, double cx, double cy,
                    unsigned int rgba) {
    float tr = (rgba >> 24) / 255.0f, tg = ((rgba >> 16) & 255) / 255.0f, tb = ((rgba >> 8) & 255) / 255.0f;
    float ta = (rgba & 255) / 255.0f;
    int x, y;
    if (deg == 0 && px == floor(px)) {
        for (y = 0; y < h; y++) {
            for (x = 0; x < w; x++) {
                const unsigned char *s = src + 4 * (y * w + x);
                if (s[3]) {
                    put((int) px + x, (int) py + y, s[0] / 255.0f * tr * ta, s[1] / 255.0f * tg * ta, s[2] / 255.0f * tb * ta,
                        s[3] / 255.0f * ta);
                }
            }
        }
        return;
    }
    {
        double rad = deg * M_PI / 180, cs = cos(rad), sn = sin(rad);
        double xs[4], ys[4], minx = 1e9, miny = 1e9, maxx = -1e9, maxy = -1e9;
        int i;
        double cx4[4] = {px, px + w, px + w, px}, cy4[4] = {py, py, py + h, py + h};
        for (i = 0; i < 4; i++) {
            double dx = cx4[i] - cx, dy = cy4[i] - cy;
            xs[i] = cx + dx * cs - dy * sn;
            ys[i] = cy + dx * sn + dy * cs;
            if (xs[i] < minx) minx = xs[i];
            if (xs[i] > maxx) maxx = xs[i];
            if (ys[i] < miny) miny = ys[i];
            if (ys[i] > maxy) maxy = ys[i];
        }
        for (y = (int) floor(miny) - 1; y <= (int) ceil(maxy) + 1; y++) {
            for (x = (int) floor(minx) - 1; x <= (int) ceil(maxx) + 1; x++) {
                /* pixel centre back into the upright picture */
                double dx = x + 0.5 - cx, dy = y + 0.5 - cy;
                double ux = cx + dx * cs + dy * sn - px - 0.5, uy = cy - dx * sn + dy * cs - py - 0.5;
                int x0 = (int) floor(ux), y0 = (int) floor(uy), k;
                double fx = ux - x0, fy = uy - y0;
                float acc[4] = {0, 0, 0, 0};
                for (k = 0; k < 4; k++) {
                    int sx = x0 + (k & 1), sy = y0 + (k >> 1), c;
                    double wgt = ((k & 1) ? fx : 1 - fx) * ((k >> 1) ? fy : 1 - fy);
                    if (sx < 0 || sy < 0 || sx >= w || sy >= h) {
                        continue;
                    }
                    for (c = 0; c < 4; c++) {
                        acc[c] += (float) (wgt * src[4 * (sy * w + sx) + c] / 255.0);
                    }
                }
                if (acc[3] > 0.002f) {
                    put(x, y, acc[0] * tr * ta, acc[1] * tg * ta, acc[2] * tb * ta, acc[3] * ta);
                }
            }
        }
    }
}

/* A premultiplied picture stretched to w x h (bilinear, edge pixels held), as the jar's setScale. */
static void stretched(const unsigned char *src, int tw, int th, int px, int py, int w, int h) {
    int x, y, k, c;
    for (y = 0; y < h; y++) {
        double v = (y + 0.5) * th / h - 0.5;
        int y0 = (int) floor(v);
        for (x = 0; x < w; x++) {
            double u = (x + 0.5) * tw / w - 0.5;
            int x0 = (int) floor(u);
            float acc[4] = {0, 0, 0, 0};
            for (k = 0; k < 4; k++) {
                int sx = x0 + (k & 1), sy = y0 + (k >> 1);
                double wgt = ((k & 1) ? u - x0 : 1 - u + x0) * ((k >> 1) ? v - y0 : 1 - v + y0);
                sx = sx < 0 ? 0 : sx >= tw ? tw - 1 : sx;
                sy = sy < 0 ? 0 : sy >= th ? th - 1 : sy;
                for (c = 0; c < 4; c++) {
                    acc[c] += (float) (wgt * src[4 * (sy * tw + sx) + c] / 255.0);
                }
            }
            put(px + x, py + y, acc[0], acc[1], acc[2], acc[3]);
        }
    }
}

/* ---------------------------------------------------------------- shapes */

static int inside(const double *xs, const double *ys, int n, double x, double y) {
    int i, j, c = 0;
    for (i = 0, j = n - 1; i < n; j = i++) {
        if ((ys[i] > y) != (ys[j] > y) && x < (xs[j] - xs[i]) * (y - ys[i]) / (ys[j] - ys[i]) + xs[i]) {
            c = !c;
        }
    }
    return c;
}

/*
 * The jar's own soft edges (TeleView.coverage): distance of the pixel's centre to the nearest edge.
 * Shapes over 40000 pixels (the launch banner's glow) are drawn at half size and stretched.
 */
static void quad(const double *xs, const double *ys, int x0, int y0, int w, int h, unsigned int rgba) {
    double nx[4], ny[4], nc[4], area = 0, sgn;
    int k, j, ne = 0, x, y, sc = w * h > 40000 ? 2 : 1, tw = (w + sc - 1) / sc, th = (h + sc - 1) / sc;
    int a = rgba & 255;
    unsigned char *px;
    for (k = 0, j = 3; k < 4; j = k++) {
        area += xs[j] * ys[k] - xs[k] * ys[j];
    }
    sgn = area >= 0 ? 1 : -1;
    for (k = 0; k < 4; k++) {
        double ex, ey, len;
        j = (k + 1) & 3;
        ex = (xs[j] - xs[k]) / sc;
        ey = (ys[j] - ys[k]) / sc;
        len = sqrt(ex * ex + ey * ey);
        if (len < 0.01) {
            continue;
        }
        nx[ne] = -ey / len * sgn;
        ny[ne] = ex / len * sgn;
        nc[ne] = -(nx[ne] * (xs[k] - x0) / sc + ny[ne] * (ys[k] - y0) / sc);
        ne++;
    }
    px = calloc((size_t) tw * th, 4);
    if (!px) {
        return;
    }
    for (y = 0; y < th; y++) {
        for (x = 0; x < tw; x++) {
            double d = 1e9;
            int c;
            for (k = 0; k < ne; k++) {
                double dk = nx[k] * (x + 0.5) + ny[k] * (y + 0.5) + nc[k];
                if (dk < d) {
                    d = dk;
                }
            }
            d += 0.5;
            c = a * (d <= 0 ? 0 : d >= 1 ? 255 : (int) (d * 255)) / 255;
            px[4 * (y * tw + x)] = (unsigned char) ((rgba >> 24) * c / 255);
            px[4 * (y * tw + x) + 1] = (unsigned char) ((rgba >> 16 & 255) * c / 255);
            px[4 * (y * tw + x) + 2] = (unsigned char) ((rgba >> 8 & 255) * c / 255);
            px[4 * (y * tw + x) + 3] = (unsigned char) c;
        }
    }
    if (sc == 1) {
        picture(px, tw, th, x0, y0, 0, 0, 0, 0xffffffffu);
    } else {
        stretched(px, tw, th, x0, y0, w, h);
    }
    free(px);
}

static void polygon(const double *xs, const double *ys, int n, unsigned int rgba) {
    double minx = 1e9, miny = 1e9, maxx = -1e9, maxy = -1e9;
    int i, x, y, sx, sy;
    for (i = 0; i < n; i++) {
        if (xs[i] < minx) minx = xs[i];
        if (xs[i] > maxx) maxx = xs[i];
        if (ys[i] < miny) miny = ys[i];
        if (ys[i] > maxy) maxy = ys[i];
    }
    for (y = (int) floor(miny); y < (int) ceil(maxy); y++) {
        for (x = (int) floor(minx); x < (int) ceil(maxx); x++) {
            int hits = 0;
            if (carlook) { /* a turned box is a plain picture there: hard edges */
                if (inside(xs, ys, n, x + 0.5, y + 0.5)) {
                    putc_(x, y, rgba, 1);
                }
                continue;
            }
            for (sy = 0; sy < 8; sy++) {
                for (sx = 0; sx < 8; sx++) {
                    hits += inside(xs, ys, n, x + (sx + 0.5) / 8, y + (sy + 0.5) / 8);
                }
            }
            if (hits) {
                putc_(x, y, rgba, hits / 64.0f);
            }
        }
    }
}

static void box(int x, int y, int w, int h, double deg, unsigned int rgba) {
    int i, j;
    if (deg == 0) {
        for (j = y; j < y + h; j++) {
            for (i = x; i < x + w; i++) {
                putc_(i, j, rgba, 1);
            }
        }
        return;
    }
    {
        double rad = deg * M_PI / 180, cs = cos(rad), sn = sin(rad);
        double ux[4] = {0, w, w, 0}, uy[4] = {-h / 2, -h / 2, h - h / 2, h - h / 2}, xs[4], ys[4];
        for (i = 0; i < 4; i++) {
            xs[i] = x + ux[i] * cs - uy[i] * sn;
            ys[i] = y + ux[i] * sn + uy[i] * cs;
        }
        polygon(xs, ys, 4, rgba);
    }
}

/* ---------------------------------------------------------------- text */

static Style *style(int bold, int size) {
    int i;
    for (i = 0; i < nstyles; i++) {
        if (styles[i].bold == bold && styles[i].size == size) {
            return &styles[i];
        }
    }
    return 0;
}

static Glyph *glyph(Style *s, int c) {
    int i;
    for (i = 0; i < s->n; i++) {
        if (s->g[i].code == c) {
            return &s->g[i];
        }
    }
    return 0;
}

static int kern(Style *s, int a, int b) {
    int i;
    for (i = 0; i < nkerns; i++) {
        if (kerns[i].style == s->k && kerns[i].a == a && kerns[i].b == b) {
            return kerns[i].d;
        }
    }
    return 0;
}

static int textw(Style *s, const unsigned short *t, int n) {
    int i, w = 0;
    for (i = 0; i < nstrs; i++) {
        if (strs[i].style == s->k && strs[i].len == n && !memcmp(strs[i].c, t, 2 * n)) {
            return strs[i].width;
        }
    }
    for (i = 0; i < n; i++) {
        Glyph *g = glyph(s, t[i]);
        w += g && g->adv >= 0 ? g->adv : s->size / 2;
        if (i + 1 < n) {
            w += kern(s, t[i], t[i + 1]);
        }
    }
    return w;
}

static int missing;

/*
 * Each glyph's place from the text's start. Letter pairs the car sets closer were not measured one
 * by one, but a whole string's width was: what it is short of its letters goes to the usual pairs.
 */
static void pens(Style *s, const unsigned short *t, int n, int tw, int *pen) {
    static const char pairs[][3] = {"RO", "RQ", "TA", "AT", "Y ", "DY", "T "};
    int i, k, sum = 0, d;
    int adv[64];
    for (i = 0; i < n; i++) {
        Glyph *g = glyph(s, t[i]);
        adv[i] = (g && g->adv >= 0 ? g->adv : s->size / 2) + (i + 1 < n ? kern(s, t[i], t[i + 1]) : 0);
        sum += adv[i];
    }
    d = tw - sum;
    for (k = 0; k < (int) (sizeof pairs / sizeof pairs[0]) && d < 0; k++) {
        for (i = 0; i + 1 < n && d < 0; i++) {
            if (t[i] == pairs[k][0] && t[i + 1] == pairs[k][1]) {
                adv[i]--;
                d++;
            }
        }
    }
    for (i = 0, sum = 0; i < n; i++) {
        pen[i] = sum;
        sum += adv[i];
    }
}

static void text(int x, int y, int size, int bold, int align, double deg, unsigned int rgba, const unsigned short *t,
                 int n) {
    Style *s = style(bold, size);
    int cx = x, tw, pen, i, minx = 1 << 30, miny = 1 << 30, maxx = -(1 << 30), maxy = -(1 << 30);
    unsigned char *buf;
    int bw, bh, at[64];
    double sx, sy;
    if (!s) {
        fprintf(stderr, "ttview: no style bold %d size %d\n", bold, size);
        missing++;
        return;
    }
    tw = textw(s, t, n);
    pen = x - (align == 1 ? tw / 2 : align == 2 ? tw : 0);
    pens(s, t, n, tw, at);
    /* the glyphs' box, then draw them into an upright white picture and put that */
    for (i = 0; i < n; i++) {
        Glyph *g = glyph(s, t[i]);
        x = pen + at[i];
        if (!g) {
            fprintf(stderr, "ttview: style %d has no '%c' (%d)\n", s->k, t[i] < 128 ? t[i] : '?', t[i]);
            missing++;
        } else if (g->w > 0) {
            if (x + g->ox < minx) minx = x + g->ox;
            if (y + g->oy < miny) miny = y + g->oy;
            if (x + g->ox + g->w > maxx) maxx = x + g->ox + g->w;
            if (y + g->oy + g->h > maxy) maxy = y + g->oy + g->h;
        }
    }
    if (maxx <= minx) {
        return;
    }
    bw = maxx - minx;
    bh = maxy - miny;
    buf = calloc((size_t) bw * bh * 4, 1);
    for (i = 0; i < n; i++) {
        Glyph *g = glyph(s, t[i]);
        x = pen + at[i];
        if (g && g->w > 0) {
            int gx, gy;
            for (gy = 0; gy < g->h; gy++) {
                for (gx = 0; gx < g->w; gx++) {
                    unsigned char v = g->a[gy * g->w + gx];
                    unsigned char *d = buf + 4 * ((y + g->oy + gy - miny) * bw + x + g->ox + gx - minx);
                    if (v > d[3]) {
                        d[0] = d[1] = d[2] = d[3] = v;
                    }
                }
            }
        }
    }
    /* the jar centres with width / 2f: an odd width lands between two pixels (and gets soft) */
    sx = carlook && align == 1 && (tw & 1) ? -0.5 : 0;
    sy = 0;
    if (deg != 0) {
        sx += turn_dx;
        sy += turn_dy;
    }
    istext = 1;
    picture(buf, bw, bh, minx + sx, miny + sy, deg, cx, y, rgba); /* turned about the slot's (x, y) */
    istext = 0;
    free(buf);
}

/* ---------------------------------------------------------------- slot lists */

typedef struct {
    int i, kind, dyn, vis, x, y, w, h, size, bold, align, n;
    unsigned int rgba;
    double rot;
    unsigned short t[64];
    double qx[4], qy[4];
} Slot;

static Slot *slots;
static int nslots;

static int parse(const char *line, Slot *s) {
    const char *p;
    int used = 0;
    memset(s, 0, sizeof *s);
    if (line[0] == '#' || sscanf(line, "%d %d %d %d %d %d %d %d %x %d %d %d %lf %n", &s->i, &s->kind, &s->dyn, &s->vis,
                                  &s->x, &s->y, &s->w, &s->h, &s->rgba, &s->size, &s->bold, &s->align, &s->rot,
                                  &used) < 13) {
        return 0;
    }
    p = line + used;
    if (*p == '"') {
        for (p++; *p && *p != '"' && s->n < 63; p++) {
            if (p[0] == '\\' && p[1] == 'u') {
                unsigned int c;
                sscanf(p + 2, "%4x", &c);
                s->t[s->n++] = (unsigned short) c;
                p += 5;
            } else {
                s->t[s->n++] = (unsigned char) *p;
            }
        }
    }
    p = strchr(p, '|');
    if (p) {
        int k;
        for (k = 0; k < 4; k++) {
            int a, b, m = 0;
            if (sscanf(p + 1, " %d,%d%n", &a, &b, &m) < 2) {
                break;
            }
            s->qx[k] = a;
            s->qy[k] = b;
            p += m;
        }
    }
    return 1;
}

static int loadslots(const char *statf, const char *framef) {
    char line[1024];
    FILE *a = fopen(statf, "r"), *b = fopen(framef, "r");
    Slot sa, sb;
    if (!a || !b) {
        return -1;
    }
    slots = calloc(MAXS, sizeof(Slot));
    for (;;) {
        int ga = 0, gb = 0;
        while (!ga && fgets(line, sizeof line, a)) {
            ga = parse(line, &sa);
        }
        while (!gb && fgets(line, sizeof line, b)) {
            gb = parse(line, &sb);
        }
        if (!gb) {
            break;
        }
        if (!ga) { /* slots past the static list (the launch banner): all changing, on top */
            sa = sb;
            sa.dyn = 1;
        }
        if (sa.i != sb.i || sa.kind != sb.kind) {
            fprintf(stderr, "ttview: slot lists differ at %d\n", sa.i);
            return -2;
        }
        sb.dyn = sa.dyn;
        if (nslots < MAXS) {
            slots[nslots++] = sb;
        }
    }
    fclose(a);
    fclose(b);
    return 0;
}

static void draw(Slot *s) {
    switch (s->kind) {
    case BOX:
        box(s->x, s->y, s->w, s->h, s->rot, s->rgba);
        break;
    case QUAD:
        if (carlook) {
            quad(s->qx, s->qy, s->x, s->y, s->w, s->h, s->rgba);
        } else {
            polygon(s->qx, s->qy, 4, s->rgba);
        }
        break;
    case TEXT:
        text(s->x, s->y, s->size, s->bold, s->align, s->rot, s->rgba, s->t, s->n);
        break;
    case ICON: {
        int k;
        for (k = 0; k < nicons; k++) {
            if (icons[k].id == s->size && icons[k].w == s->w && icons[k].h == s->h) {
                picture(icons[k].px, s->w, s->h, s->x, s->y, s->rot, s->x, s->y, s->rgba);
                return;
            }
        }
        fprintf(stderr, "ttview: no icon %d %dx%d\n", s->size, s->w, s->h);
        missing++;
        break;
    }
    case STRIP:
        if (!pic_lit) {
            break;
        }
        if (s->size == 0) {
            picture(pic_track, sw, sh, s->x, s->y, 0, 0, 0, 0xffffffffu);
        } else {
            /* the lit (1) or the all-red (2) picture, up to the cut */
            const unsigned char *pic = s->size == 2 ? pic_red : pic_lit;
            int x, y;
            for (y = 0; y < sh && y < s->h; y++) {
                for (x = 0; x < sw && x < s->w; x++) {
                    const unsigned char *q = pic + 4 * (y * sw + x);
                    if (q[3]) {
                        put(s->x + x, s->y + y, q[0] / 255.0f, q[1] / 255.0f, q[2] / 255.0f, q[3] / 255.0f);
                    }
                }
            }
        }
        break;
    case IMAGE:
        if (s->size < 0 || s->size >= NART || !art[s->size]) {
            missing++;
            break;
        }
        stretched(art[s->size], ART[s->size].w, ART[s->size].h, s->x, s->y, s->w, s->h);
        break;
    default:
        fprintf(stderr, "ttview: slot %d kind %d not drawn\n", s->i, s->kind);
        missing++;
    }
}

#ifdef PCTEST
int main(int argc, char **argv) {
    long n;
    unsigned char *raw;
    int i, drawn = 0, again = 0, skipped = 0, k[6] = {0, 0, 0, 0, 0, 0};
    FILE *o;
    if (argc < 7) {
        fprintf(stderr, "ttview-pc VIEW.ttv STRIP.rgba STATIC.rgb STATIC.txt FRAME.txt OUT.rgb [CLIP.a8]\n");
        return 2;
    }
    if ((i = loadpack(argv[1])) != 0) {
        fprintf(stderr, "ttview: pack %s: %d\n", argv[1], i);
        return 1;
    }
    if (loadstrip(argv[2]) != 0) {
        fprintf(stderr, "ttview: no strip pictures (%s)\n", argv[2]);
    }
    raw = loadfile(argv[3], &n);
    if (!raw || n != 3L * SW * SH) {
        fprintf(stderr, "ttview: %s is not %dx%d RGB\n", argv[3], SW, SH);
        return 1;
    }
    fb = malloc(3L * SW * SH * sizeof(float));
    for (i = 0; i < 3 * SW * SH; i++) {
        fb[i] = raw[i];
    }
    if (loadslots(argv[4], argv[5]) != 0) {
        return 1;
    }
    if (argc > 7) {
        clip = loadfile(argv[7], &n);
    }
    first = calloc(SW * SH, sizeof(short));
    if (getenv("TTV_ART")) {
        loadart(getenv("TTV_ART"));
    }
    carlook = !getenv("TTV_SIM"); /* compare with a simulator frame */
    turn_dx = getenv("TTV_DX") ? atof(getenv("TTV_DX")) : turn_dx;
    turn_dy = getenv("TTV_DY") ? atof(getenv("TTV_DY")) : turn_dy;
    for (pass = PASS_MARK; pass <= PASS_DRAW; pass++) {
        int j;
        for (j = 1; j < nslots; j++) {
            Slot *q = &slots[pass == PASS_OFF ? nslots - j : j];
            cur = (int) (q - slots);
            curdyn = q->dyn;
            if (!q->vis || (pass == PASS_MARK && !q->dyn) || (pass == PASS_OFF && q->dyn)) {
                continue;
            }
            if (q->kind == IMAGE && (q->size < 0 || q->size >= NART || !art[q->size])) {
                skipped += pass == PASS_DRAW;
                continue;
            }
            draw(q);
            if (pass == PASS_DRAW && q->dyn) {
                drawn++;
                if (q->kind >= 0 && q->kind < 6) {
                    k[q->kind]++;
                }
            } else if (pass == PASS_DRAW) {
                again++;
            }
        }
    }
    for (i = 0; i < 3 * SW * SH; i++) {
        raw[i] = (unsigned char) (fb[i] < 0 ? 0 : fb[i] > 255 ? 255 : fb[i] + 0.5f);
    }
    o = fopen(argv[6], "wb");
    fwrite(raw, 1, 3L * SW * SH, o);
    fclose(o);
    printf("ttview: %d styles, %d icons; %d slots, %d drawn (box %d text %d quad %d icon %d strip %d), %d fixed ones "
           "again on top, %d pictures not, %d missing\n", nstyles, nicons, nslots, drawn, k[0], k[1], k[2], k[3], k[4],
           again, skipped, missing);
    return 0;
}
#endif
