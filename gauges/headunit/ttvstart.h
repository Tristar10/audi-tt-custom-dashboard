/*
 * ttvstart.h: the start animation and the moving background of ttvlive (tele65). Included by ttvlive.c.
 *
 * The jar decides (TeleStart): the payload's spare byte asks for an animation and says when to go.
 *   bit 0 the background moves; bit 1 the whole animation, bit 2 only its end (the lights draw the
 *   frames, at SHORT_RATE, no rev sweep); both: the closing, the same backwards into black; bit 3 go; bits 4-7 the animation's number, never 0. If the byte is not 0, the payload's last
 *   byte is the rpm / 100 (the background runs faster with it).
 * A new number: the pictures are loaded, the screen stays black. At "go" the clock starts and
 * /tmp/tt-view-anim says "NUMBER play", or "NUMBER no" if it cannot be shown; the jar runs its rev sweep by that.
 * The pictures come from start.ttp next to the pack (LZ4); without it all is as before.
 *
 * Times t in seconds from the start of the whole animation.
 */
#define AW 1024
#define AH 724
#define T_S2 0.95f
#define T_S3 1.85f
#define T_GO 2.77f
#define T_BAND 2.91f
static float g_late; /* Sport shows the girls first, then the card: this much later */
#define T_CARD (T_BAND + 1.14f) /* Sport: the card shuts over the girls */
#define T_VS (T_BAND + 0.62f + 0.13f + g_late) /* the second name lands against the first */
#define T_HIT (5.35f + g_late)
#define T_MEET (6.33f + g_late) /* the lights meet; the empty frames glow for a moment */
#define T_RING (5.51f + g_late) /* the lights set off round the empty frames */
#define T_DASH (6.68f + g_late) /* they meet: the frames switch on */
#define T_END (9.32f + g_late)
static Tex tsketch, tartw, tbase, tbase2, tdecal, tdoor, tring[2], tbg[2];
static const struct { const char *name; int x, y, w, h; } LAY[] = {
    {"ly-pink", 0, 0, 296, 317},
    {"ly-white", 1189, 0, 251, 348},
    {"ly-rail", 371, 91, 699, 57},
    {"ly-stripl", 44, 113, 676, 189},
    {"ly-stripr", 720, 113, 675, 189},
    {"ly-panel", 334, 117, 748, 325},
    {"ly-chibi", 308, 224, 827, 88},
    {"ly-sport", 0, 4, 550, 460},
};
enum { L_PINK, L_WHITE, L_RAIL, L_STRIPL, L_STRIPR, L_PANEL, L_CHIBI, L_SPORT, NLAY };
static Tex tlay[NLAY];
static const struct { float x, y, s, a; int wh; } XM[] = {
{1046.0f, 479.1f, 13.2f, 0.41f, 0},
{688.7f, 351.6f, 14.9f, 0.49f, 0},
{500.9f, 393.5f, 11.1f, 0.35f, 0},
{960.2f, 361.1f, 11.8f, 0.28f, 0},
{619.2f, 397.9f, 13.5f, 0.36f, 1},
{1304.9f, 380.7f, 15.4f, 0.26f, 0},
{112.8f, 161.3f, 8.3f, 0.53f, 1},
{1058.6f, 160.6f, 14.6f, 0.36f, 0},
{1142.4f, 28.2f, 15.3f, 0.37f, 1},
{130.5f, 51.7f, 7.8f, 0.30f, 1},
{655.2f, 326.0f, 13.6f, 0.25f, 0},
{479.3f, 372.3f, 12.3f, 0.48f, 1},
{914.1f, 491.0f, 11.5f, 0.42f, 0},
{1076.3f, 481.7f, 6.0f, 0.34f, 1},
{1221.9f, 386.2f, 13.4f, 0.44f, 0},
{1100.9f, 268.9f, 13.2f, 0.55f, 1},
{882.4f, 378.4f, 9.6f, 0.33f, 0},
{549.3f, 424.0f, 15.9f, 0.28f, 1},
{603.6f, 117.9f, 8.9f, 0.44f, 1},
{761.3f, 151.2f, 8.5f, 0.51f, 0},
{1424.0f, 419.4f, 6.0f, 0.39f, 0},
{527.9f, 299.7f, 10.7f, 0.31f, 1},
{606.1f, 355.8f, 6.8f, 0.41f, 0},
{1082.0f, 43.7f, 12.6f, 0.34f, 1},
{141.0f, 174.5f, 9.9f, 0.51f, 0},
{516.5f, 215.0f, 12.0f, 0.32f, 0},
{665.6f, 258.3f, 12.3f, 0.37f, 1},
{291.8f, 71.7f, 11.9f, 0.41f, 0},
{36.5f, 528.8f, 11.9f, 0.41f, 1},
{777.2f, 335.1f, 13.6f, 0.36f, 1},
{323.7f, 506.2f, 10.4f, 0.57f, 0},
{567.6f, 89.0f, 8.6f, 0.57f, 0},
{1427.1f, 373.3f, 13.7f, 0.41f, 0},
{280.3f, 103.8f, 10.3f, 0.28f, 0},
{198.9f, 285.3f, 9.6f, 0.54f, 0},
{374.0f, 447.5f, 12.1f, 0.56f, 0},
{1354.9f, 166.2f, 12.7f, 0.35f, 0},
{172.8f, 359.8f, 9.2f, 0.53f, 0},
{737.8f, 202.0f, 13.5f, 0.56f, 0},
{1320.4f, 397.4f, 15.5f, 0.32f, 1},
{1216.5f, 221.2f, 6.2f, 0.30f, 0},
{524.5f, 519.0f, 7.1f, 0.35f, 0},
{902.9f, 63.3f, 14.9f, 0.39f, 0},
{17.1f, 328.4f, 10.4f, 0.53f, 1},
{291.0f, 475.7f, 11.7f, 0.38f, 0},
{1152.8f, 272.5f, 9.3f, 0.58f, 1},
{399.8f, 430.0f, 7.6f, 0.42f, 1},
{208.4f, 23.3f, 15.9f, 0.54f, 0},
{365.3f, 387.2f, 6.9f, 0.28f, 0},
{45.9f, 131.6f, 14.7f, 0.45f, 1},
{401.8f, 114.0f, 10.8f, 0.45f, 1},
{1264.8f, 210.9f, 6.7f, 0.50f, 1},
{578.6f, 308.6f, 14.8f, 0.32f, 1},
{183.0f, 8.2f, 12.7f, 0.31f, 1},
{612.8f, 148.8f, 11.8f, 0.52f, 0},
{1193.0f, 131.8f, 14.3f, 0.45f, 0},
{483.4f, 291.4f, 9.5f, 0.50f, 1},
{993.7f, 422.0f, 6.6f, 0.44f, 0},
{588.2f, 463.9f, 10.4f, 0.40f, 1},
{483.5f, 24.5f, 8.5f, 0.41f, 1},
{526.8f, 369.0f, 6.3f, 0.39f, 1},
{1095.1f, 123.2f, 7.6f, 0.29f, 0},
{274.4f, 333.0f, 11.9f, 0.51f, 0},
{317.4f, 162.3f, 11.5f, 0.36f, 0},
{667.5f, 427.2f, 13.3f, 0.43f, 0},
{66.8f, 122.3f, 6.6f, 0.35f, 0},
{485.8f, 165.4f, 12.3f, 0.36f, 0},
{170.3f, 492.7f, 12.2f, 0.43f, 0},
{733.1f, 474.3f, 6.8f, 0.35f, 1},
{1424.9f, 354.9f, 6.0f, 0.29f, 1},
{1160.4f, 51.9f, 11.5f, 0.54f, 0},
{1295.0f, 66.6f, 13.1f, 0.31f, 1},
{354.2f, 499.6f, 7.8f, 0.30f, 0},
{232.7f, 53.8f, 9.3f, 0.44f, 1},
{993.3f, 193.5f, 8.7f, 0.53f, 0},
{961.8f, 309.5f, 7.4f, 0.26f, 1},
{637.0f, 190.5f, 13.7f, 0.49f, 1},
{711.0f, 476.4f, 11.0f, 0.56f, 0},
{608.2f, 244.4f, 6.0f, 0.34f, 0},
{1217.4f, 523.2f, 9.3f, 0.28f, 0},
{1094.0f, 398.3f, 9.5f, 0.51f, 0},
{1205.4f, 539.1f, 13.7f, 0.58f, 1},
{1347.4f, 538.0f, 14.6f, 0.53f, 1},
{1201.8f, 469.7f, 13.3f, 0.55f, 0},
{1193.0f, 142.8f, 14.8f, 0.54f, 0},
{512.6f, 206.8f, 6.3f, 0.36f, 0},
{399.6f, 67.7f, 8.3f, 0.28f, 0},
{1103.0f, 45.1f, 8.0f, 0.39f, 1},
{43.8f, 225.3f, 11.0f, 0.51f, 1},
{364.1f, 29.7f, 8.9f, 0.41f, 0},
};
typedef struct { float x, y, u, v; unsigned int c; } Pt;
static float cl(float p) { return p < 0 ? 0 : p > 1 ? 1 : p; }
static float ph(float t, float a, float b) { return cl((t - a) / (b - a)); }
static float eout(float p) { p = 1 - p; return 1 - p * p * p; }
static float ein(float p) { return p * p * p; }
static float eback(float p) { float c = 1.4f; p -= 1; return 1 + (c + 1) * p * p * p + c * p * p; }
static unsigned int al(unsigned int rgb, float a) { return (rgb & 0xffffff00u) | (unsigned int) (cl(a) * 255); }
static float rnd(int n) { unsigned int h = (unsigned int) n * 2654435761u; h ^= h >> 15; h *= 2246822519u; h ^= h >> 13; return (h & 0xffff) / 65535.0f; }

static int g_add; /* 1: adds light, covers nothing */
static void tri(const Tex *t, const Pt *a, const Pt *b, const Pt *c) {
    const Pt *p[3]; int k;
    p[0] = a; p[1] = b; p[2] = c;
    if (!t->id) return;
    if (t->id != cur_tex || nverts + 3 > MAXV) { flush(); cur_tex = t->id; }
    for (k = 0; k < 3; k++) {
        GLfloat *q = verts + VN * nverts++; unsigned int col = p[k]->c; float A = (col & 255) / 255.0f;
        q[0] = 2.0f * p[k]->x / win_w - 1; q[1] = 1 - 2.0f * p[k]->y / win_h; q[2] = p[k]->u; q[3] = p[k]->v;
        q[4] = (col >> 24) / 255.0f * A; q[5] = ((col >> 16) & 255) / 255.0f * A; q[6] = ((col >> 8) & 255) / 255.0f * A; q[7] = g_add ? 0 : A; q[8] = 0;
    }
}
static void q4(const Tex *t, Pt a, Pt b, Pt c, Pt d) { tri(t, &a, &b, &c); tri(t, &c, &b, &d); } /* a b / c d */
/* plain colour, per corner */
static void fill4(float x0, float y0, unsigned c0, float x1, float y1, unsigned c1, float x2, float y2, unsigned c2, float x3, float y3, unsigned c3) {
    float u = (whitex + 1.0f) / ATLAS, v = (whitey + 1.0f) / ATLAS;
    Pt a = {x0, y0, u, v, c0}, b = {x1, y1, u, v, c1}, c = {x2, y2, u, v, c2}, d = {x3, y3, u, v, c3};
    q4(&fixed.t, a, b, c, d);
}
static void line(float x0, float y0, float x1, float y1, float w, unsigned c) { /* soft on both sides */
    float dx = x1 - x0, dy = y1 - y0, l = sqrtf(dx * dx + dy * dy), nx, ny; unsigned z = c & 0xffffff00u;
    if (l < 0.01f) return;
    nx = -dy / l * w; ny = dx / l * w;
    fill4(x0 - nx, y0 - ny, z, x1 - nx, y1 - ny, z, x0, y0, c, x1, y1, c);
    fill4(x0, y0, c, x1, y1, c, x0 + nx, y0 + ny, z, x1 + nx, y1 + ny, z);
}
static void glow(float x, float y, float rx, float ry, unsigned c) {
    int k; float u = (whitex + 1.0f) / ATLAS, v = (whitey + 1.0f) / ATLAS;
    for (k = 0; k < 24; k++) {
        float a = k * 6.2831853f / 24, b = (k + 1) * 6.2831853f / 24;
        Pt m = {x, y, u, v, c}, p = {x + rx * cosf(a), y + ry * sinf(a), u, v, c & 0xffffff00u}, q = {x + rx * cosf(b), y + ry * sinf(b), u, v, c & 0xffffff00u};
        tri(&fixed.t, &m, &p, &q);
    }
}

/* ---- the picture pack: "TTP1", count, then name[16], w, h, size (little endian) and an LZ4 block each ---- */
#define PKMAX 32
static struct { char name[17]; int w, h, n; long at; } sp_pk[PKMAX];
static int npk;
static char pkname[512];
static unsigned int le32(const unsigned char *p) { return p[0] | p[1] << 8 | p[2] << 16 | (unsigned) p[3] << 24; }
static void pack_index(void) {
    unsigned char b[28]; long at = 8, size; int i, n; FILE *f;
    snprintf(pkname, sizeof pkname, "%s/view/start.ttp", artdir);
    f = fopen(pkname, "rb");
    if (!f) return;
    fseek(f, 0, SEEK_END); size = ftell(f); fseek(f, 0, SEEK_SET);
    n = fread(b, 1, 8, f) == 8 && !memcmp(b, "TTP1", 4) ? (int) le32(b + 4) : 0;
    for (i = 0; i < n && npk < PKMAX; i++) {
        if (fseek(f, at, SEEK_SET) || fread(b, 1, 28, f) != 28) break;
        memcpy(sp_pk[npk].name, b, 16);
        sp_pk[npk].w = (int) le32(b + 16); sp_pk[npk].h = (int) le32(b + 20); sp_pk[npk].n = (int) le32(b + 24); sp_pk[npk].at = at + 28;
        if (sp_pk[npk].w < 1 || sp_pk[npk].w > 2048 || sp_pk[npk].h < 1 || sp_pk[npk].h > 2048 || sp_pk[npk].n < 1 || sp_pk[npk].n > size - sp_pk[npk].at) break;
        at = sp_pk[npk].at + sp_pk[npk].n; npk++;
    }
    fclose(f);
}
static int unlz4(const unsigned char *s, int n, unsigned char *d, int m) { /* 0 = exactly m bytes came out */
    const unsigned char *e = s + n; int o = 0, t, l, c, off;
    while (s < e) {
        t = *s++; l = t >> 4;
        if (l == 15) do { if (s >= e || l > m) return -1; c = *s++; l += c; } while (c == 255);
        if (l > e - s || l > m - o) return -1;
        memcpy(d + o, s, l); s += l; o += l;
        if (s >= e) break;
        if (e - s < 2) return -1;
        off = s[0] | s[1] << 8; s += 2;
        if (!off || off > o) return -1;
        l = t & 15;
        if (l == 15) do { if (s >= e || l > m) return -1; c = *s++; l += c; } while (c == 255);
        l += 4;
        if (l > m - o) return -1;
        for (; l > 0; l--, o++) d[o] = d[o - off];
    }
    return o == m ? 0 : -1;
}
static unsigned char *art_px(const char *name, int w, int h) { /* malloc'd RGBA, or NULL */
    int i; FILE *f; unsigned char *z, *p = NULL;
    for (i = 0; i < npk && strcmp(sp_pk[i].name, name); i++) ;
    if (i == npk || sp_pk[i].w != w || sp_pk[i].h != h || !(f = fopen(pkname, "rb"))) return NULL;
    z = malloc(sp_pk[i].n);
    if (z && !fseek(f, sp_pk[i].at, SEEK_SET) && (int) fread(z, 1, sp_pk[i].n, f) == sp_pk[i].n && (p = malloc((size_t) w * h * 4)) && unlz4(z, sp_pk[i].n, p, w * h * 4)) { free(p); p = NULL; }
    free(z); fclose(f);
    return p;
}
static int load_tex(Tex *t, const char *name, int w, int h) { /* 1 = there */
    unsigned char *p = art_px(name, w, h);
    if (!p) { say("ttvlive: start.ttp has no good %s\n", name); return 0; }
    while (glGetError()) ;
    *t = texture(p, w, h);
    free(p);
    if (glGetError()) { say("ttvlive: no room for %s\n", name); return 0; }
    return 1;
}
static void drop_tex(Tex *t) { if (t->id) glDeleteTextures(1, &t->id); t->id = 0; }
static int bg_ok; /* the background's layers are loaded */
static void bg_load(void) {
    int i, ok = 1;
    pack_index();
    if (!npk) { say("ttvlive: no %s: still background, no start animation\n", pkname); return; }
    ok = load_tex(&tring[0], "bg-ringa", 460, 460) && load_tex(&tring[1], "bg-ringb", 460, 460) && load_tex(&tbg[0], "bg-classic", 1440, 540) && load_tex(&tbg[1], "bg-sport", 1440, 540);
    for (i = 0; i < NLAY && ok; i++) ok = load_tex(&tlay[i], LAY[i].name, LAY[i].w, LAY[i].h);
    if (!ok) { for (i = 0; i < 2; i++) { drop_tex(&tring[i]); drop_tex(&tbg[i]); } for (i = 0; i < NLAY; i++) drop_tex(&tlay[i]); }
    bg_ok = ok;
}
static unsigned char *base_px;
static void start_free(void) {
    flush(); cur_tex = 0;
    drop_tex(&tsketch); drop_tex(&tartw); drop_tex(&tbase); drop_tex(&tbase2); drop_tex(&tdecal); drop_tex(&tdoor);
    free(base_px); base_px = NULL;
}
/* One picture a call, so that the feed and the switch file are served in between. 1 = go on, 0 = failed. */
static int start_load(int view, int k) {
    unsigned char *p; int i, c;
    switch (k) {
    case 0: return load_tex(&tsketch, "in-sketch", 1024, 1024);
    case 1: return load_tex(&tartw, "in-art", AW, AH);
    case 2:
        base_px = art_px(view ? "in-sv0" : "in-vs0", AW, AH);
        if (!base_px) return 0;
        tbase = texture(base_px, AW, AH);
        return !glGetError();
    case 3: return load_tex(&tbase2, view ? "in-sv1" : "in-vs1", AW, AH);
    default: /* the names and logos, and the whole card for the break */
        p = art_px(view ? "in-svparts" : "in-vsparts", AW, AH);
        if (!p) return 0;
        tdecal = texture(p, AW, AH);
        for (i = 0; i < AW * AH * 4; i += 4) for (c = 0; c < 4; c++) base_px[i + c] = (unsigned char) (p[i + c] + (base_px[i + c] * (255 - p[i + 3]) + 127) / 255);
        free(p);
        tdoor = texture(base_px, AW, AH);
        free(base_px); base_px = NULL;
        return !glGetError();
    }
}
#define LOADS 5
static GLuint main_prog;
static float gauss(float d, float w) { d /= w; return expf(-d * d); }
static unsigned grey(float v, float r, float g, float b) { return ((unsigned) (cl(v * r) * 255) << 24) | ((unsigned) (cl(v * g) * 255) << 16) | ((unsigned) (cl(v * b) * 255) << 8) | 255; }

static void dust(float t, float vx, float a) {
    int i;
    g_add = 1;
    for (i = 0; i < 34; i++) {
        float n = 0.3f + 0.7f * rnd(i * 5 + 1), x = fmodf(1600 * rnd(i * 5 + 2) + 4000 + vx * n * t, 1600) - 80, y = 542 * rnd(i * 5 + 3) + 9 * sinf(t * 1.7f + i), r = 1.2f + 2.6f * n * n;
        glow(x, y, r, r, al(i % 5 == 0 ? 0xFF6FAE00u : 0xBFD8FF00u, a * n * (0.4f + 0.6f * fabsf(sinf(t * 2 + i)))));
    }
    g_add = 0;
}
static void black(float a) { fill4(0, 0, al(0, a), 1440, 0, al(0, a), 0, 542, al(0, a), 1440, 542, al(0, a)); }

/* ---- the emblem draws itself in light ---- */
#define SKW 1024.0f
static GLuint sk_prog;
static GLuint try_shader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type); glShaderSource(s, 1, &src, NULL); glCompileShader(s); return s;
}
static void sketch_setup(void) {
    static const char *const nm[4] = {"p", "t", "c", "e"}; int i; GLint ok = 0;
    sk_prog = glCreateProgram();
    glAttachShader(sk_prog, try_shader(GL_VERTEX_SHADER, "attribute vec2 p;\nattribute vec2 t;\nattribute vec4 c;\nattribute float e;\nvarying vec2 v;\nvarying vec4 k;\nvoid main(){ v = t; k = c + 0.0 * e; gl_Position = vec4(p, 0.0, 1.0); }\n"));
    /* k.r how far the light has come, k.g strength of the lines, k.b strength of the letters */
    glAttachShader(sk_prog, try_shader(GL_FRAGMENT_SHADER,
        "precision mediump float;\nuniform sampler2D s;\nvarying vec2 v;\nvarying vec4 k;\n"
        "void main(){ vec4 q = texture2D(s, v); float d = k.r * 1.35 - q.g; float on = smoothstep(0.0, 0.03, d); float hot = on * max(0.0, 1.0 - d * 6.0); hot *= hot;\n"
        "vec3 tint = mix(vec3(1.0, 0.33, 0.62), vec3(0.20, 0.72, 1.0), smoothstep(0.25, 0.72, v.x + 0.25 * (v.y - 0.5)));\n"
        "vec3 o = q.r * on * (mix(tint, vec3(1.0), 0.45) * k.g + vec3(1.0) * hot * 1.2) + q.b * on * tint * (0.42 * k.g + 1.3 * hot) + q.a * vec3(0.75, 0.88, 1.0) * k.b;\n"
        "gl_FragColor = vec4(o, 0.0); }\n"));
    for (i = 0; i < 4; i++) glBindAttribLocation(sk_prog, i, nm[i]);
    glLinkProgram(sk_prog); glGetProgramiv(sk_prog, GL_LINK_STATUS, &ok); while (glGetError()) ;
    if (!ok) { say("ttvlive: no light drawing on this display, so no start animation\n"); sk_prog = 0; return; }
    glUseProgram(sk_prog); glUniform1i(glGetUniformLocation(sk_prog, "s"), 0); glUseProgram(main_prog);
}
/* the sketch's point (u, v) (0..1) sits on (x, y); z screen pixels per texel */
static void sketch(float x, float y, float u, float v, float z, float rot, float front, float lines, float letters) {
    float c = cosf(rot), s = sinf(rot); int k; Pt q[4]; unsigned col = ((unsigned) (cl(front) * 255) << 24) | ((unsigned) (cl(lines) * 255) << 16) | ((unsigned) (cl(letters) * 255) << 8) | 255;
    for (k = 0; k < 4; k++) { float X = ((k & 1) - u) * SKW * z, Y = ((k >> 1) - v) * SKW * z; q[k].x = x + X * c - Y * s; q[k].y = y + X * s + Y * c; q[k].u = (float) (k & 1); q[k].v = (float) (k >> 1); q[k].c = col; }
    flush(); glUseProgram(sk_prog); q4(&tsketch, q[0], q[1], q[2], q[3]); flush(); glUseProgram(main_prog);
}
static void ringback(float x, float y, float z, float rot, unsigned c, float a) { /* the theme's rings, huge, turning behind */
    int k, m; g_add = 1;
    for (k = 0; k < 2; k++) { float r = 230 * z, cs = cosf(k ? -rot : rot), sn = sinf(k ? -rot : rot); Pt q[4];
        for (m = 0; m < 4; m++) { float X = (m & 1 ? r : -r), Y = (m >> 1 ? r : -r); q[m].x = x + X * cs - Y * sn; q[m].y = y + X * sn + Y * cs; q[m].u = m & 1; q[m].v = m >> 1; q[m].c = al(c, a); }
        q4(&tring[k], q[0], q[1], q[2], q[3]); }
    g_add = 0;
}
static void rays(float x, float y, float t, float a) { /* light shot out of the middle */
    int i; g_add = 1;
    for (i = 0; i < 40; i++) { float an = 6.2831853f * (i + 0.7f * rnd(i * 3 + 2)) / 40, r0 = 120 + 260 * rnd(i * 3) + 1500 * t * t, r1 = r0 + (160 + 460 * rnd(i * 3 + 1)) * (0.3f + t), w = 0.010f + 0.012f * rnd(i * 7); unsigned c = i % 3 == 0 ? 0xFF6FAE00u : i % 3 == 1 ? 0x66DBFF00u : 0xFFFFFF00u;
        fill4(x + r0 * cosf(an - w), y + r0 * sinf(an - w), c, x + r0 * cosf(an + w), y + r0 * sinf(an + w), c, x + r1 * cosf(an - w), y + r1 * sinf(an - w), al(c, a), x + r1 * cosf(an + w), y + r1 * sinf(an + w), al(c, a)); }
    g_add = 0;
}
static void opening_sport(float t) { /* everything within the panel left of the dial, middle about (238, 272) */
    float cutf, x = 238, y = 272;
    if (t < T_S2) { /* one eye fills it */
        float p = t / T_S2, d = ph(t, 0, 0.55f);
        g_add = 1; glow(x, y, 380, 300, al(0x16307000u, 0.6f * p)); g_add = 0;
        sketch(x, y, 0.572f, 0.497f, 2.15f * (1 + 0.06f * p), -0.03f + 0.03f * p, 0.003f + 0.44f * powf(d, 1.4f), 0.85f, 0.05f);
    } else if (t < T_S3) { /* the clip in her hair */
        float p = (t - T_S2) / (T_S3 - T_S2), d = ph(t, T_S2, T_S2 + 0.50f);
        g_add = 1; glow(x, y, 380, 300, al(0x16307000u, 0.6f)); g_add = 0;
        ringback(x, y, 1.25f, 0.4f + 0.5f * p, 0x2FD4FF00u, 0.12f);
        sketch(x + 14 - 22 * p, y - 6 + 10 * p, 0.600f, 0.215f, 1.50f + 0.08f * p, 0.20f - 0.05f * p, 0.26f + 0.40f * d, 0.80f, 0.05f);
    } else { /* her face, out to the whole drawing; the letters take fire and it bursts */
        float p = ph(t, T_S3, T_GO - 0.35f), go = ph(t, T_GO, T_GO + 0.36f), g = go * go, z = 0.88f - 0.36f * eout(p) + 1.5f * g, b = ph(t, T_GO - 0.57f, T_GO - 0.35f), sh = 3 * b * (1 - ph(t, T_GO - 0.35f, T_GO - 0.20f)) * sinf(t * 150), fade = 1 - ph(go, 0.35f, 1);
        float flick = b > 0 && b < 1 ? (sinf(t * 190) > 0 ? 1 : 0.45f) : 1, let = 0.10f + 0.90f * b * flick, fr = 0.34f + 0.66f * cl(p * 1.25f);
        g_add = 1; glow(x, y, 420, 320, al(0x1B3FA000u, 0.55f)); glow(90, y, 200, 250, al(0xC8265000u, 0.20f + 0.25f * b)); glow(390, y, 200, 250, al(0x1590C800u, 0.20f + 0.25f * b)); g_add = 0;
        ringback(x, y, 1.15f + 1.5f * g, 0.5f * t, 0x2FD4FF00u, 0.16f * fade); ringback(x, y, 0.70f + g, -0.8f * t, 0xFF6FAE00u, 0.12f * fade);
        if (go > 0) { sketch(x - 16 * go, y, 0.5f, 0.52f, z * 1.10f, 0, 1, 0.35f * fade, 0.35f * fade); sketch(x + 16 * go, y, 0.5f, 0.52f, z * 1.22f, 0, 1, 0.22f * fade, 0.22f * fade); }
        sketch(x + sh, y, 0.5f, 0.52f, z, 0, fr, (0.90f + 0.2f * b) * fade, let * fade);
        if (go > 0) rays(x, y, go, 0.8f * (1 - 0.5f * go));
    }
    dust(t, 30, 0.45f);
    cutf = t < T_S2 ? 1 - ph(t, 0, 0.10f) : t < T_S3 ? 0.85f * (1 - ph(t, T_S2, T_S2 + 0.07f)) : 0.85f * (1 - ph(t, T_S3, T_S3 + 0.08f)); if (cutf > 0) black(cutf);
}
static void opening(int view, float t) {
    float cutf; 
    if (t < T_S2) { /* her eyes: the light starts in them. In Sport they stand on either side of the dial */
        float p = t / T_S2, d = ph(t, 0, 0.55f), z = (view ? 3.75f : 2.55f) * (1 + 0.05f * p);
        g_add = 1; glow(720, 271, 900, 380, al(0x16307000u, 0.55f * p)); g_add = 0;
        sketch(720, view ? 285 : 262, 0.470f, 0.500f, z, -0.02f + 0.02f * p, 0.003f + 0.40f * powf(d, 1.7f), 0.85f, 0.05f);
        dust(t, 30, 0.45f);
    } else if (t < T_S3) { /* the clip in her hair, from the side */
        float p = (t - T_S2) / (T_S3 - T_S2), d = ph(t, T_S2, T_S2 + 0.50f), x = view ? 1200 : 760;
        g_add = 1; glow(x, 271, 800, 380, al(0x16307000u, 0.6f)); g_add = 0;
        ringback(x, 260, 2.4f, 0.4f + 0.5f * p, 0x2FD4FF00u, 0.10f);
        sketch(x - 40 * p, 250 + 16 * p, 0.575f, 0.215f, 1.95f + 0.10f * p, 0.20f - 0.05f * p, 0.26f + 0.40f * d, 0.80f, 0.05f);
        dust(t, -90, 0.45f);
    } else { /* all of her; the letters take fire and it bursts towards us */
        float p = ph(t, T_S3, T_GO - 0.35f), go = ph(t, T_GO, T_GO + 0.36f), g = go * go, z = (view ? 1.62f : 1.24f) - 0.20f * eout(p) + 2.6f * g, y = 262, b = ph(t, T_GO - 0.57f, T_GO - 0.35f), sh = 5 * b * (1 - ph(t, T_GO - 0.35f, T_GO - 0.20f)) * sinf(t * 150), fade = 1 - ph(go, 0.35f, 1);
        float flick = b > 0 && b < 1 ? (sinf(t * 190) > 0 ? 1 : 0.45f) : 1, let = 0.10f + 0.90f * b * flick, fr = 0.34f + 0.66f * cl(p * 1.25f);
        g_add = 1; glow(720, 271, 1000, 430, al(0x1B3FA000u, 0.55f)); glow(300, 300, 560, 360, al(0xC8265000u, 0.16f + 0.25f * b)); glow(1160, 300, 560, 360, al(0x1590C800u, 0.16f + 0.25f * b)); g_add = 0;
        ringback(720, 265, 2.9f + 3 * g, 0.5f * t, 0x2FD4FF00u, 0.16f * fade); ringback(720, 265, 1.75f + 2 * g, -0.8f * t, 0xFF6FAE00u, 0.12f * fade);
        if (go > 0) { sketch(720 - 34 * go, y, 0.5f, 0.52f, z * 1.10f, 0, 1, 0.35f * fade, 0.35f * fade); sketch(720 + 34 * go, y, 0.5f, 0.52f, z * 1.22f, 0, 1, 0.22f * fade, 0.22f * fade); }
        sketch(720 + sh, y, 0.5f, 0.52f, z, 0, fr, (0.80f + 0.2f * b) * fade, let * fade);
        if (go > 0) rays(720, 265, go, 0.8f * (1 - 0.5f * go));
        dust(t, -40, 0.5f);
        if (go > 0) { unsigned c = al(0xDCEBFF00u, 0.26f * sinf(3.14159f * go)); fill4(0, 0, c, 1440, 0, c, 0, 542, c, 1440, 542, c); }
    }
    cutf = t < T_S2 ? 1 - ph(t, 0, 0.10f) : t < T_S3 ? 0.85f * (1 - ph(t, T_S2, T_S2 + 0.07f)) : 0.85f * (1 - ph(t, T_S3, T_S3 + 0.08f)); if (cutf > 0) black(cutf);
    { float bar = 46 * (1 - eout(ph(t, T_BAND, T_BAND + 0.3f))); fill4(0, 0, 255, 1440, 0, 255, 0, bar, 255, 1440, bar, 255); fill4(0, 542 - bar, 255, 1440, 542 - bar, 255, 0, 542, 255, 1440, 542, 255); }
}

/* ---- the art panels ---- */
typedef struct { const Tex *t; float cx, cy, u, v, z; } View; /* texel (u, v) sits on (cx, cy), z pixels per texel */
static float cut[2] = {500, 930};
static View bv[3];
static void bands_setup(int view, float t) { /* the speed lines jump between two drawings; once it breaks the card is one picture */
    const Tex *door = t >= T_HIT ? &tdoor : t < T_HIT - 0.06f && ((int) (t * 14) & 1) ? &tbase2 : &tbase;
    float z = 1 + 0.06f * ph(t, T_BAND, T_HIT), sl = 14 * ph(t, T_BAND, T_HIT); int i;
    View c[3] = {{&tartw, 360, 205, 512, 392, 1.12f}, {door, 715, 271, 512, 362, 0.80f}, {&tartw, 1084, 146, 700, 212, 1.28f}};
    View s[3] = {{&tartw, 222, 170, 512, 398, 1.36f}, {&tartw, 262, 352, 728, 238, 1.50f}, {door, 240, 271, 512, 362, 0.75f}}; /* Sport: the girls on either side of the slash, then the card over both */
    for (i = 0; i < 3; i++) { bv[i] = view ? s[i] : c[i]; if (bv[i].t != door) bv[i].z *= z; if (bv[i].t != door) bv[i].cx += i ? -sl : sl; }
    if (t > T_VS && t < T_HIT) { float h = 1 - ph(t, T_VS, T_VS + 0.32f); for (i = 0; i < 3; i++) { bv[i].cx += 11 * h * sinf(t * 95); bv[i].cy += 9 * h * cosf(t * 81); } } /* everything shakes */
    cut[0] = view ? 9000 : 500; cut[1] = view ? 9001 : 930;
}
static Pt onart(int b, float x, float y, float dx, float dy, unsigned c) {
    const View *w = &bv[b]; Pt p;
    p.x = x + dx; p.y = y + dy; p.u = (w->u + (x - w->cx) / w->z) / AW; p.v = (w->v + (y - w->cy) / w->z) / AH; p.c = c;
    return p;
}
#define SL 70.0f
static float edgex(int i, float y) { return cut[i] + SL * (1 - 2 * y / 542); }
struct Part { float a, b, t; int from; };
static const struct Part PART_C[] = { /* top and bottom in the picture, start, where from: 0 the eye, 1 left, 2 right */
    {88.3f, 315.8f, 0.42f, 1},
    {353.3f, 573.3f, 0.62f, 2},
    {28.3f, 85.8f, 0.90f, 0},
    {580.8f, 638.3f, 0.99f, 0},
    {640.8f, 695.8f, 1.08f, 0},
};
static const struct Part PART_S[] = { /* the same for Sport's card */
    {163.3f, 350.0f, 0.42f, 1},
    {351.3f, 547.3f, 0.62f, 2},
    {127.3f, 162.0f, 0.90f, 0},
    {551.3f, 594.0f, 1.02f, 0},
};
/* KAF comes in from her girl's side, KAFU from hers, they clash along the slash, the logos are stamped on. */
static void parts(int view, float t) {
    const View *w = &bv[view ? 2 : 1]; int k, i, e, n = view ? 4 : 5; const struct Part *PART = view ? PART_S : PART_C; float hw = view ? 420 : 270;
    for (k = 0; k < n; k++) {
        float t0 = T_BAND + g_late + PART[k].t, p = ph(t, t0, t0 + 0.13f), q0 = 1 - p, hit = t > t0 + 0.13f ? 1 - ph(t, t0 + 0.13f, t0 + 0.45f) : 0, big = PART[k].from ? 0 : 2.4f, z = 1 + big * q0 * q0 + 0.07f * hit * hit, sx = PART[k].from == 1 ? -620 : PART[k].from == 2 ? 620 : 0;
        float m = (PART[k].a + PART[k].b) / 2, hh = (PART[k].b - PART[k].a) / 2, um = 512 - (m - 362) * 140 / 542, x = w->cx + (um - w->u) * w->z, y = w->cy + (m - w->v) * w->z; Pt q[4];
        if (p <= 0) continue;
        for (e = p < 1 && sx != 0 ? 3 : 0; e >= 0; e--) { /* three fading copies behind a part that flies in */
            float off = sx * (q0 * q0 + e * 0.10f * q0), a = e ? 0.30f - 0.07f * e : cl(p * 2);
            for (i = 0; i < 4; i++) { float du = (i & 1 ? hw : -hw) - (i >> 1 ? hh : -hh) * 140 / 542, dv = i >> 1 ? hh : -hh; q[i].x = x + off + du * w->z * z; q[i].y = y + dv * w->z * z; q[i].u = (um + du) / AW; q[i].v = (m + dv) / AH; q[i].c = al(0xFFFFFF00u, a); }
            q4(&tdecal, q[0], q[1], q[2], q[3]);
        }
        if (hit > 0) { g_add = 1; for (i = 0; i < 4; i++) q[i].c = al(0xFFFFFF00u, 0.8f * hit * hit); q4(&tdecal, q[0], q[1], q[2], q[3]); g_add = 0; }
    }
    { float h = t > T_VS ? 1 - ph(t, T_VS, T_VS + 0.50f) : 0, run = 1.5f * eout(ph(t, T_VS, T_VS + 0.30f)); int b = view ? 0 : 1; /* the clash: light tears along the slash between the names, both ways from the middle, sparks fly off it */
      if (h > 0) { g_add = 1;
          for (i = 0; i < 48; i++) { float u0 = -10 + 1044 * i / 48.0f, u1 = u0 + 1044 / 48.0f, x0 = w->cx + (u0 - w->u) * w->z, x1 = w->cx + (u1 - w->u) * w->z, y0 = w->cy + (570 - 440 * (u0 + 10) / 1044 - w->v) * w->z, y1 = w->cy + (570 - 440 * (u1 + 10) / 1044 - w->v) * w->z, d = fabsf(i - 23.5f) / 24, l = d < run ? h * (0.55f + 0.45f * gauss(d - run, 0.25f)) : 0;
              if (l <= 0 || (b && x0 < edgex(b - 1, y0)) || x1 > edgex(b, y1)) continue;
              line(x0, y0, x1, y1, 46 * h, al(0xFF7FC400u, 0.75f * l)); line(x0, y0, x1, y1, 9, al(0xFFFFFF00u, l)); }
          for (i = 0; i < 26; i++) { float s = rnd(i * 7) - 0.5f, dir = i & 1 ? 1 : -1, tt = 1 - h, v = 160 + 420 * rnd(i * 7 + 1), px = w->cx + s * 400 * w->z / 0.8f, py = w->cy - 9 - s * 168 * w->z / 0.8f, vx = v * (rnd(i * 7 + 2) - 0.5f) * 1.4f, vy = dir * v * 0.7f, X = px + vx * tt, Y = py + vy * tt; line(X, Y, X - vx * 0.09f, Y - vy * 0.09f, 4 * h, al(i & 1 ? 0xFF8CC000u : 0x8CE8FF00u, h)); }
          for (i = 0; i < 1; i++) fill4(0, 0, al(0xFFFFFF00u, 0.14f * h * h * h), 1440, 0, al(0xFFFFFF00u, 0.14f * h * h * h), 0, 542, al(0xFFFFFF00u, 0.14f * h * h * h), 1440, 542, al(0xFFFFFF00u, 0.14f * h * h * h));
          g_add = 0; } }
}
static float slashy(float x) { return 262 - 0.4215f * (x - 240); }
/* one side of the slash (0 above, 1 below) with the picture of view b, slid along the slash by d */
static void half(int side, int b, float d, float fl) {
    float dx = d, dy = -0.4215f * d; int k; float X[4] = {-60, 660, -60, 660}, Y[4]; Pt q[4]; unsigned f = al(0xFFFFFF00u, fl);
    Y[0] = side ? slashy(-60) : -10; Y[1] = side ? slashy(660) : -10; Y[2] = side ? 552 : slashy(-60); Y[3] = side ? 552 : slashy(660);
    for (k = 0; k < 4; k++) q[k] = onart(b, X[k], Y[k], dx, dy, ~0u);
    q4(bv[b].t, q[0], q[1], q[2], q[3]);
    if (fl > 0) fill4(X[0] + dx, Y[0] + dy, f, X[1] + dx, Y[1] + dy, f, X[2] + dx, Y[2] + dy, f, X[3] + dx, Y[3] + dy, f);
}
static void bands_sport(float t) { /* pink above from the left, white below from the right; the card shuts over them the same way */
    float p = ph(t, T_BAND, T_BAND + 0.28f), q = ph(t, T_BAND + 0.16f, T_BAND + 0.44f), c = ph(t, T_CARD, T_CARD + 0.24f), e = ph(t, T_BAND + 0.40f, T_BAND + 0.58f);
    if (c < 1) {
        if (p > 0) half(0, 0, -760 * (1 - eout(p)), 0.45f * (1 - ph(t, T_BAND + 0.18f, T_BAND + 0.5f)));
        if (q > 0) half(1, 1, 760 * (1 - eout(q)), 0.45f * (1 - ph(t, T_BAND + 0.34f, T_BAND + 0.66f)));
        if (e > 0) { float x = -60 + 720 * eout(e); line(-60, slashy(-60), x, slashy(x), 20, al(0xFF6FAE00u, 0.8f)); line(-60, slashy(-60), x, slashy(x), 6, al(0xFFFFFF00u, 1)); }
    }
    if (c > 0) { half(0, 2, -760 * (1 - eout(c)), 0); half(1, 2, 760 * (1 - eout(c)), 0);
        if (c >= 1) { float h = 1 - ph(t, T_CARD + 0.24f, T_CARD + 0.42f); g_add = 1; line(-60, slashy(-60), 660, slashy(660), 60 * h, al(0xFF7FC400u, 0.7f * h)); g_add = 0; } }
    parts(1, t);
}
static void bands(int view, float t) {
    static const float at[2][3] = {{0.0f, 0.24f, 0.12f}, {0.24f, 0.0f, 0.12f}};
    int b;
    if (view) { bands_sport(t); return; }
    for (b = 0; b < 3; b++) {
        float at_ = at[view][b], p = ph(t, T_BAND + at_, T_BAND + at_ + 0.30f), dy = (b == 1 ? 600 : -600) * (1 - eout(p)), dx = -dy * 2 * SL / 542, fl = 0.45f * (1 - ph(t, T_BAND + at_ + 0.18f, T_BAND + at_ + 0.5f));
        float tl = b ? edgex(b - 1, 0) : -80, tr = b < 2 ? edgex(b, 0) : 1520, bl = b ? edgex(b - 1, 542) : -80, br = b < 2 ? edgex(b, 542) : 1520; unsigned f = al(0xFFFFFF00u, fl);
        if (p <= 0) continue;
        q4(bv[b].t, onart(b, tl, 0, dx, dy, ~0u), onart(b, tr, 0, dx, dy, ~0u), onart(b, bl, 542, dx, dy, ~0u), onart(b, br, 542, dx, dy, ~0u));
        fill4(tl + dx, dy, f, tr + dx, dy, f, bl + dx, 542 + dy, f, br + dx, 542 + dy, f);
    }
    for (b = 0; b < 2; b++) {
        float p = ph(t, T_BAND + 0.45f, T_BAND + 0.62f), y1 = 542 * eout(p); unsigned c = b ? 0x66DBFF00u : 0xFF548F00u;
        if (p <= 0) continue;
        line(edgex(b, 0), 0, edgex(b, y1), y1, 16, al(c, 0.75f)); line(edgex(b, 0), 0, edgex(b, y1), y1, 4, al(0xFFFFFF00u, 1));
    }
    parts(view, t);
}

/* ---- the background, taken apart ---- */
static float bgp, bgt; /* turn phase, clock */
static float fade_at(int view, float x, float y) { /* as Theme.mask */
    float a = view ? 40 : 330, b = view ? 450 : 1090, c = view ? 100 : 118, d = view ? 432 : 425, dx = fmaxf(0, fmaxf(a - x, x - b)) / 90, dy = fmaxf(0, fmaxf(c - y, y - d)) / 40, r = fminf(1, hypotf(dx, dy));
    return 0.55f * (0.12f + 0.88f * r * r * (3 - 2 * r));
}
static void ringset(int view, float cx, float cy, float z, float rot, unsigned c, float a) {
    int k, i, j, m;
    for (k = 0; k < 2; k++) {
        float r = 230 * z, cs = cosf(k ? -rot * 0.7f : rot), sn = sinf(k ? -rot * 0.7f : rot);
        for (j = 0; j < 8; j++) for (i = 0; i < 8; i++) {
            Pt q[4];
            for (m = 0; m < 4; m++) { float u = (i + (m & 1)) / 8.0f, v = (j + (m >> 1)) / 8.0f, X = (2 * u - 1) * r, Y = (2 * v - 1) * r; q[m].x = cx + X * cs - Y * sn; q[m].y = cy + X * sn + Y * cs; q[m].u = u; q[m].v = v; q[m].c = al(c, a * fade_at(view, q[m].x, q[m].y)); }
            q4(&tring[k], q[0], q[1], q[2], q[3]);
        }
    }
}
static void ripple(int view, float cx, float cy, float r, unsigned c, float a) {
    int k; for (k = 0; k < 40; k++) { float p = k * 6.2831853f / 40, q = (k + 1) * 6.2831853f / 40, x = cx + r * cosf(p), y = cy + r * sinf(p); if (y < 560 && y > -20 && x > -20 && x < 1460) line(x, y, cx + r * cosf(q), cy + r * sinf(q), 3.0f, al(c, a * fade_at(view, x, y))); }
}
static void arch(int view, float cx, float cy, float up) {
    int k, n = 30; float run = fmodf(bgt * 0.42f, 1.7f) - 0.2f;
    for (k = 0; k < n; k++) {
        float e0 = k / (float) n, e1 = (k + 1) / (float) n, p, q, l, a; if (e1 > up) break;
        p = 3.14159f * (1 + (10 + 160 * e0) / 180); q = 3.14159f * (1 + (10 + 160 * e1) / 180); l = gauss(e0 - run, 0.10f); a = fade_at(view, cx + 160 * cosf(p), cy + 160 * sinf(p));
        { float c0 = cosf(p), s0 = sinf(p), c1 = cosf(q), s1 = sinf(q); unsigned w = al(0xE8F0FF00u, a * (0.16f + 0.30f * l)), c = al(0x2FD4FF00u, cl(a * (0.35f + 1.1f * l)));
          fill4(cx + 161 * c0, cy + 161 * s0, w, cx + 161 * c1, cy + 161 * s1, w, cx + 139 * c0, cy + 139 * s0, w, cx + 139 * c1, cy + 139 * s1, w);
          fill4(cx + 175 * c0, cy + 175 * s0, c, cx + 175 * c1, cy + 175 * s1, c, cx + 169 * c0, cy + 169 * s0, c, cx + 169 * c1, cy + 169 * s1, c); }
    }
}
static void run_light(const float (*p)[2], int n, float s, float len, unsigned c, float w, float a) { /* a light of length len whose head is at s px along p */
    float at = 0; int i, k;
    for (i = 0; i + 1 < n; i++) {
        float dx = p[i + 1][0] - p[i][0], dy = p[i + 1][1] - p[i][1], l = hypotf(dx, dy), from = fmaxf(0, s - len - at), to = fminf(l, s - at); int m = (int) ((to - from) / 24) + 1;
        if (to > from && l > 0) for (k = 0; k < m; k++) { float a0 = from + (to - from) * k / m, a1 = from + (to - from) * (k + 1) / m, h = 1 - (s - at - a1) / len; unsigned q = al(c, a * h * h);
            line(p[i][0] + dx * a0 / l, p[i][1] + dy * a0 / l, p[i][0] + dx * a1 / l, p[i][1] + dy * a1 / l, w, q); line(p[i][0] + dx * a0 / l, p[i][1] + dy * a0 / l, p[i][0] + dx * a1 / l, p[i][1] + dy * a1 / l, w * 0.3f, al(0xFFFFFF00u, a * h * h)); }
        at += l;
    }
}
static const float F_PANEL[][2] = {{720, 216}, {1070, 216}, {1070, 412}, {1052, 430}, {370, 430}, {370, 234}, {388, 216}, {720, 216}};
static const float F_STRIP[][2] = {{720, 124}, {1067, 124}, {1387, 243}, {1366, 292}, {1067, 216}, {720, 216}, {335, 216}, {74, 292}, {53, 243}, {335, 124}, {720, 124}};
static const float F_RAIL[][2] = {{720, 102}, {1058, 102}, {1058, 136}, {382, 136}, {382, 102}, {720, 102}};
static const float F_SPORT[][2] = {{541, 106}, {215, 106}, {194, 98}, {176, 84}, {93, 113}, {40, 145}, {19, 169}, {16, 184}, {28, 275}, {57, 373}, {74, 409}, {96, 440}, {124, 452}, {155, 455}, {490, 455}, {465, 404}, {451, 349}, {449, 290}, {458, 235}, {478, 185}, {507, 140}, {541, 106}};
#define NF(f) ((int) (sizeof f / sizeof f[0]))
static void lay(int k, float dx, float dy, float a) {
    float x = LAY[k].x + dx, y = LAY[k].y + dy, X = x + LAY[k].w, Y = y + LAY[k].h; unsigned c = al(0xFFFFFF00u, a); Pt p = {x, y, 0, 0, c}, q = {X, y, 1, 0, c}, r = {x, Y, 0, 1, c}, s = {X, Y, 1, 1, c};
    if (a > 0) q4(&tlay[k], p, q, r, s);
}
static void bg_draw(int view, float t) { /* t < 0: settled */
    float in = t < 0 ? 1 : eout(ph(t, T_HIT, T_HIT + 0.9f)), dx, dy, sweep; int i, j, k; unsigned w = 0xffffffffu;
    static const float TR[4][14] = {{0, 300, 40, 300, 70, 330, 70, 400, 100, 430}, {300, 60, 260, 60, 230, 90, 120, 90}, {1440, 250, 1390, 250, 1360, 280, 1360, 330}, {1110, 470, 1180, 470, 1210, 440, 1300, 440}};
    static const int TN[4] = {5, 4, 4, 4};
    const Tex *b = &tbg[view];
    if (t >= 0 && t < T_HIT) return;
    /* the still pattern floats slowly; a wave of light crosses its blocks */
    dx = 9 * sinf(bgt * 0.33f) - 14 * (1 - in); dy = 5 * cosf(bgt * 0.27f);
    { Pt p = {-16 + dx, -8 + dy, 0, 0, w}, q = {1456 + dx, -8 + dy, 1, 0, w}, r = {-16 + dx, 550 + dy, 0, 1, w}, s = {1456 + dx, 550 + dy, 1, 1, w}; q4(b, p, q, r, s); }
    sweep = fmodf(bgt * 420, 2600) - 400; g_add = 1;
    for (i = 0; i < 2; i++) { float x0 = sweep + (i ? 0 : -190), x1 = x0 + 190; float X[4] = {x0 + 90, x1 + 90, x0 - 90, x1 - 90}; Pt q[4]; if (x1 < -100 || x0 > 1540) continue;
        for (k = 0; k < 4; k++) { float y = k > 1 ? 550 : -8; q[k].x = X[k]; q[k].y = y; q[k].u = (X[k] - dx + 16) / 1472; q[k].v = (y - dy + 8) / 558; q[k].c = al(0xFFFFFF00u, ((k & 1) ^ i) ? 0.95f : 0); } q4(b, q[0], q[1], q[2], q[3]); }
    g_add = 0;
    /* hazard stripes run */
    { float off = fmodf(bgp * 26, 28); for (i = -2; i < 53; i++) for (j = 0; j < 3; j++) { float y1 = 464 - j * 13.34f, y0 = y1 - 13.34f, x = i * 28 + off, xa = x + j * 13.34f, xb = xa + 13.34f, l = in * 1500; if (x > l) continue;
        fill4(xb, y0, al(0x1E46E000u, 0.55f * fade_at(view, xb, y0)), xb + 14, y0, al(0x1E46E000u, 0.55f * fade_at(view, xb + 14, y0)), xa, y1, al(0x1E46E000u, 0.55f * fade_at(view, xa, y1)), xa + 14, y1, al(0x1E46E000u, 0.55f * fade_at(view, xa + 14, y1))); } }
    arch(view, 231, 389, in); arch(view, 1209, 389, in);
    /* target rings turn against each other and send out a ripple */
    ringset(view, 140, 150, 0.4f + 0.6f * in, bgp * 0.22f + 2.2f * (1 - in), 0x2FD4FF00u, 0.62f); ringset(view, 1330, 430, (0.4f + 0.6f * in) * 0.82f, -bgp * 0.26f - 2.2f * (1 - in), 0x2FD4FF00u, 0.48f); ringset(view, 560, 470, 0.57f, bgp * 0.3f, 0xE8F0FF00u, 0.20f);
    { float r = fmodf(bgt * 0.30f, 1); ripple(view, 1330, 430, 30 + 330 * r, 0x2FD4FF00u, 1.1f * (1 - r) * (1 - r)); r = fmodf(bgt * 0.30f + 0.5f, 1); ripple(view, 140, 150, 40 + 330 * r, 0x2FD4FF00u, 1.1f * (1 - r) * (1 - r)); }
    /* pulses on the circuit traces */
    for (i = 0; i < 4; i++) { float p[7][2]; for (k = 0; k < TN[i]; k++) { p[k][0] = TR[i][2 * k] + dx; p[k][1] = TR[i][2 * k + 1] + dy; } run_light((const float (*)[2]) p, TN[i], fmodf(bgt * 150 + i * 170, 620), 80, 0x2FD4FF00u, 3.5f, 0.55f); }
    /* the x marks drift, turn and twinkle */
    for (i = 0; i < (int) (sizeof XM / sizeof XM[0]); i++) { float n = XM[i].s / 16, x = fmodf(XM[i].x + 2960 - bgp * 14 * n, 1480) - 20, y = XM[i].y + 4 * sinf(bgt * 0.6f + i), r = XM[i].s * 0.62f, an = 0.785f + 0.5f * sinf(bgt * 0.5f + i * 1.7f), c = r * cosf(an), s = r * sinf(an), a = XM[i].a * fade_at(view, x, y) * (0.75f + 0.9f * powf(0.5f + 0.5f * sinf(bgt * 1.3f + i * 2.4f), 4)) * in; unsigned q = al(XM[i].wh ? 0xE8F0FF00u : 0x2FD4FF00u, a);
        line(x - c, y - s, x + c, y + s, 1.7f, q); line(x + s, y - c, x - s, y + c, 1.7f, q); }
    /* the housings: dark until the lights that run round them meet (frames_trace), then on at once */
    {
        float a = t < 0 ? 1 : ph(t, T_DASH - 0.03f, T_DASH + 0.10f), fl = t < 0 ? 0 : (t > T_DASH - 0.03f) * (1 - ph(t, T_DASH, T_DASH + 0.45f)), po = t < 0 ? 1 : eout(ph(t, T_DASH, T_DASH + 0.7f)), d = 2 * sinf(bgt * 0.5f);
        if (t >= 0) black(0.62f * (1 - ph(t, T_DASH - 0.03f, T_DASH + 0.25f)));
        if (view == 0) {
            lay(L_PINK, -150 * (1 - po) + d, d * 0.6f, po); lay(L_WHITE, 150 * (1 - po) - d, d * 0.6f, po);
            for (k = L_RAIL; k <= L_PANEL; k++) { lay(k, 0, 0, a); if (fl > 0) { g_add = 1; lay(k, 0, 0, fl); lay(k, 0, 0, fl); g_add = 0; } }
            lay(L_CHIBI, 0, 0, t < 0 ? 1 : ph(t, T_DASH + 0.35f, T_DASH + 0.55f));
        } else { lay(L_SPORT, 0, 0, a); if (fl > 0) { g_add = 1; lay(L_SPORT, 0, 0, fl); lay(L_SPORT, 0, 0, fl); g_add = 0; } }
        if (t < 0) { /* settled: one light keeps circling each frame */
            g_add = 1;
            if (view == 0) { run_light(F_PANEL, NF(F_PANEL), fmodf(bgt * 330, 2500), 300, 0x35C8FF00u, 7, 0.95f); run_light(F_STRIP, NF(F_STRIP), fmodf(bgt * 430 + 900, 3400), 380, 0xFF5FA800u, 7, 0.85f); }
            else run_light(F_SPORT, NF(F_SPORT), fmodf(bgt * 360, 2300), 320, 0x35C8FF00u, 7, 0.95f);
            g_add = 0;
        }
    }
}
static float at_len(const float (*p)[2], int n, float s, float *x, float *y) { /* the point s px along; returns the whole length */
    float at = 0; int i; *x = p[0][0]; *y = p[0][1];
    for (i = 0; i + 1 < n; i++) { float dx = p[i + 1][0] - p[i][0], dy = p[i + 1][1] - p[i][1], l = hypotf(dx, dy), e = fmaxf(0, fminf(l, s - at)); if (s >= at && l > 0) { *x = p[i][0] + dx * e / l; *y = p[i][1] + dy * e / l; } at += l; }
    return at;
}
/* Two lights leave the top middle, one each way, leave a glowing line behind them and meet at the bottom. */
static void trace_frame(const float (*p)[2], int n, float t, float t0, float t1) {
    float x, y, X, Y, L = at_len(p, n, 0, &x, &y), q = ph(t, t0, t1), go = q * q * (3 - 2 * q), h = go * L / 2, burst = t > t1 ? 1 - ph(t, t1, t1 + 0.40f) : 0, keep = 1 - ph(t, T_DASH + 0.10f, T_DASH + 0.95f); int d, k, N = 44;
    if (q <= 0 || keep <= 0) return;
    for (d = 0; d < 2; d++) {
        unsigned c = d ? 0xFF4F9A00u : 0x2FC8FF00u;
        for (k = 0; k < N; k++) { /* the line so far: dim at its start, white hot at the head */
            float s0 = h * k / N, s1 = h * (k + 1) / N, near = q < 1 ? gauss(h - s1, 130) : 0, a = keep * (0.50f + 0.50f * near + 0.5f * burst);
            at_len(p, n, d ? L - s0 : s0, &x, &y); at_len(p, n, d ? L - s1 : s1, &X, &Y);
            line(x, y, X, Y, 13 + 9 * near + 9 * burst, al(c, 0.55f * a)); line(x, y, X, Y, 3.2f, al(0xFFFFFF00u, a));
        }
        if (q < 1) { /* the head: a flare and a few sparks thrown back */
            at_len(p, n, d ? L - h : h, &X, &Y); glow(X, Y, 62, 62, al(c, 0.55f)); glow(X, Y, 17, 17, al(0xFFFFFF00u, 1)); line(X - 80, Y, X + 80, Y, 2, al(c, 0.5f));
            for (k = 0; k < 7; k++) { float ag = t * 3.1f + rnd(k * 5 + d), age = fmodf(ag, 1), sb = fmaxf(0, h - 230 * age), an = 6.28f * rnd(k * 11 + (int) ag * 7); at_len(p, n, d ? L - sb : sb, &x, &y); x += cosf(an) * 46 * age; y += sinf(an) * 46 * age + 26 * age * age; glow(x, y, 4.5f * (1 - age), 4.5f * (1 - age), al(c, 1)); glow(x, y, 2, 2, al(0xFFFFFF00u, 1 - age)); }
        }
    }
    if (burst > 0) { at_len(p, n, L / 2, &x, &y); glow(x, y, 420 * (1.2f - burst), 60 * burst, al(0xBFE8FF00u, 0.9f * burst)); }
}
static void frames_trace(int view, float t) {
    if (t < T_RING) return;
    g_add = 1;
    if (view) trace_frame(F_SPORT, NF(F_SPORT), t, T_RING, T_MEET);
    else { trace_frame(F_STRIP, NF(F_STRIP), t, T_RING, T_MEET); trace_frame(F_PANEL, NF(F_PANEL), t, T_RING + 0.10f, T_MEET); trace_frame(F_RAIL, NF(F_RAIL), t, T_RING + 0.22f, T_MEET); }
    g_add = 0;
}
#ifdef VIEWTEST
static int dials;
static void dial(float x, float y, float r) { glow(x, y, r * 1.0f, r * 1.0f, 0x05070CFFu); { int k; for (k = 0; k < 60; k++) { float a = k * 0.10472f, b = a + 0.10472f; fill4(x, y, 0x05070CFFu, x + r * cosf(a), y + r * sinf(a), 0x05070CFFu, x, y, 0x05070CFFu, x + r * cosf(b), y + r * sinf(b), 0x05070CFFu); line(x + r * cosf(a), y + r * sinf(a), x + r * cosf(b), y + r * sinf(b), 3, 0x8A93A0FFu); if (k % 5 == 0) line(x + r * 0.86f * cosf(a), y + r * 0.86f * sinf(a), x + r * 0.95f * cosf(a), y + r * 0.95f * sinf(a), 2, 0xC8CED8FFu); } } }
#endif
#define GX (anim_view ? 7 : 12)
#define GY 5
static void corner(int i, int j, float *x, float *y) {
    float jx = i > 0 && i < GX ? (rnd(i * 31 + j * 57 + 9) - 0.5f) * 95 : 0, jy = j > 0 && j < GY ? (rnd(i * 71 + j * 13 + 4) - 0.5f) * 85 : 0;
    *x = -40 + 1520.0f * i / GX + jx; if (anim_view) *x = -40 + (*x + 40) * 0.46f; *y = -20 + 582.0f * j / GY + jy;
}
static int band_of(float x, float y) { return anim_view ? 2 : x < edgex(0, y) ? 0 : x < edgex(1, y) ? 1 : 2; }
#define GCX (anim_view ? 240 : 720)
static void cracks(float t) {
    float r = 950 * eout(ph(t, T_HIT - 0.20f, T_HIT)); int i, j, k;
    for (j = 0; j <= GY; j++) for (i = 0; i <= GX; i++) {
        float x, y, n[3][2]; corner(i, j, &x, &y);
        if (hypotf(x - GCX, y - 270) > r) continue;
        n[0][0] = n[1][0] = n[2][0] = 1e9f; n[0][1] = n[1][1] = n[2][1] = 0;
        if (i < GX) corner(i + 1, j, &n[0][0], &n[0][1]);
        if (j < GY) corner(i, j + 1, &n[1][0], &n[1][1]);
        if (i < GX && j < GY && ((i + j) & 1)) { corner(i, j + 1, &x, &y); corner(i + 1, j, &n[2][0], &n[2][1]); line(x, y, n[2][0], n[2][1], 1.6f, 0xFFFFFFD0u); corner(i, j, &x, &y); }
        else if (i < GX && j < GY) { corner(i + 1, j + 1, &n[2][0], &n[2][1]); line(x, y, n[2][0], n[2][1], 1.6f, 0xFFFFFFD0u); }
        for (k = 0; k < 2; k++) if (n[k][0] < 1e8f) line(x, y, n[k][0], n[k][1], 1.6f, 0xFFFFFFD0u);
    }
}
static void shards(float t) {
    int i, j, h, k;
    for (j = 0; j < GY; j++) for (i = 0; i < GX; i++) for (h = 0; h < 2; h++) {
        float c[4][2], v[3][2], mx, my, d, dl, p, a, s, dx, dy, r, cs, sn, g; int id = (j * GX + i) * 2 + h, b; Pt q[3];
        static const int pick[2][2][3] = {{{0, 1, 3}, {0, 3, 2}}, {{0, 1, 2}, {1, 3, 2}}};
        corner(i, j, &c[0][0], &c[0][1]); corner(i + 1, j, &c[1][0], &c[1][1]); corner(i, j + 1, &c[2][0], &c[2][1]); corner(i + 1, j + 1, &c[3][0], &c[3][1]);
        for (k = 0; k < 3; k++) { v[k][0] = c[pick[(i + j) & 1][h][k]][0]; v[k][1] = c[pick[(i + j) & 1][h][k]][1]; }
        mx = (v[0][0] + v[1][0] + v[2][0]) / 3; my = (v[0][1] + v[1][1] + v[2][1]) / 3;
        d = hypotf(mx - GCX, my - 270); dl = 0.16f * d / 800;
        p = (t - T_HIT - dl) / 0.62f; if (p >= 1) continue; if (p < 0) p = 0;
        a = 1 - ph(p, 0.35f, 0.85f); if (anim_view) a *= 1 - ph(mx + (mx - GCX) * p * 1.5f, 480, 640); s = 1 + p * (0.5f + 1.1f * rnd(id * 5));
        dx = (mx - GCX) / (d + 40) * (260 + 620 * rnd(id * 5 + 1)) * p * (1.3f - 0.3f * p); dy = (my - 270) / (d + 40) * (200 + 420 * rnd(id * 5 + 2)) * p + 420 * p * p;
        r = (rnd(id * 5 + 3) - 0.5f) * 5.0f * p; cs = cosf(r) * s; sn = sinf(r) * s;
        g = cosf(p * (3 + 5 * rnd(id * 5 + 4))); /* flips: foreshortened in x */
        if (p == 0) g = 1;
        b = band_of(mx, my);
        for (k = 0; k < 3; k++) {
            float ox = (v[k][0] - mx) * g, oy = v[k][1] - my;
            q[k] = onart(b, v[k][0], v[k][1], 0, 0, al(0xFFFFFF00u, a)); q[k].x = mx + dx + ox * cs - oy * sn; q[k].y = my + dy + ox * sn + oy * cs;
        }
        tri(bv[b].t, &q[0], &q[1], &q[2]);
        if (p > 0) { float gl = 0.55f * a * powf(fabsf(sinf(p * 9 + id)), 6) + 0.10f * a;
            for (k = 0; k < 3; k++) { q[k].u = (whitex + 1.0f) / ATLAS; q[k].v = (whitey + 1.0f) / ATLAS; q[k].c = al(k ? 0xBFE6FF00u : 0xFFFFFF00u, k ? gl * 0.4f : gl); }
            tri(&fixed.t, &q[0], &q[1], &q[2]);
            for (k = 0; k < 3; k++) line(q[k].x, q[k].y, q[(k + 1) % 3].x, q[(k + 1) % 3].y, 1.4f, al(0xE4F3FF00u, 0.8f * a)); }
    }
}

/* Where a slot of the finished page comes from. */
static void slot_way(const Slot *s, int first_, int view, float t) {
    float cx = s->x + s->w / 2.0f, cy = s->y + s->h / 2.0f, d = 0, p; int where; /* 0 fade, 1 left, 2 right, 3 up, 4 slam, 5 drop */
    g_dx = g_dy = 0; g_s = g_a = 1;
    if (first_ || t < 0) return;
    if (s->kind == TEXT) { cx = s->x; cy = s->y + s->size / 2.0f; }
    if (view == 0) {
        if (s->kind == STRIP) { where = 0; }
        else if (cy < 137 && cx > 380 && cx < 1060) { where = 5; d = fabsf(cx - GCX) / 330 * 0.22f; }
        else if (cy > 190 && cx > 590 && cx < 850 && cy < 370) { where = 4; g_px = 720; g_py = 290; d = 0.10f; }
        else if (cy > 370 && cx > 370 && cx < 1070) { where = 3; d = 0.15f + (cx - 380) / 700 * 0.25f; }
        else if (cy > 200 && cx >= 370 && cx <= 590) { where = 1; d = 0.10f + (cy - 200) / 170 * 0.15f; }
        else if (cy > 200 && cx >= 850 && cx <= 1070) { where = 2; d = 0.10f + (cy - 200) / 170 * 0.15f; }
        else where = 0;
    } else {
        if (cx < 235 && cy > 170 && cy < 370) { where = 4; g_px = 150; g_py = 270; d = 0.10f; }
        else if (cx > 420) where = 0;
        else { where = 1; d = 0.05f + cy / 542 * 0.30f; }
    }
    p = ph(t, T_DASH + d, T_DASH + d + 0.38f); g_a = cl(p * 1.6f);
    if (where == 1) g_dx = -170 * (1 - eback(p));
    if (where == 2) g_dx = 170 * (1 - eback(p));
    if (where == 3) g_dy = 90 * (1 - eback(p));
    if (where == 5) g_dy = -90 * (1 - eback(p));
    if (where == 4) { g_s = 1 + 1.7f * (1 - eout(p)); }
}

static void anim_over(int view, float t) {
    float f;
    if (t < T_HIT) {
        black(1);
        if (t < T_BAND + 0.75f) { if (view) opening_sport(t); else opening(view, t); }
        bands_setup(view, t); bands(view, t);
        if (t > T_HIT - 0.20f) cracks(t);
        if (view) fill4(596, 0, 255, 1440, 0, 255, 596, 542, 255, 1440, 542, 255); /* behind the dial and right of it: nothing */
    } else { if (tdoor.id) { bands_setup(view, T_HIT); shards(t); } frames_trace(view, t); }
    f = t < T_HIT ? 0 : 0.32f * (1 - ph(t, T_HIT, T_HIT + 0.18f));
    if (f > 0) { unsigned c = al(0xF2F8FF00u, f); { float R = view ? 596 : 1440; fill4(0, 0, c, R, 0, c, 0, 542, c, R, 542, c); } }
}

/* ---------------------------------------------------------------- the jar's order */

#define T_SHORT 5.49f /* where the short one starts */
#define T_SHORT_END (T_DASH + 0.97f)
#define SHORT_RATE 0.75f /* its clock; TeleStart.SHORT_MS is its length */
#define CLOSE_S 1.20f /* the closing, from T_OUT back to where the lights set off */
#define T_OUT (T_DASH + 0.80f)
enum { ST_NONE, ST_LOAD, ST_WAIT, ST_PLAY, ST_CLOSE, ST_SHUT, ST_DONE };
static float shade; /* the closing: this much black over all */
static float cl_t, cl_rate; /* closed in the middle of an animation: it runs on from here and fades (cl_t < 0: the usual closing) */
static int st_state, st_no, st_view, st_short, st_step, st_frames, st_worst;
static long long st_from, st_last;
static int moving, slow; /* the background: the jar wants it to move; this unit cannot keep up */
static const char *animfile = "/tmp/tt-view-anim";
static long long test_us = -1; /* PC: the clock */
static long long now_us(void) { return test_us >= 0 ? test_us : mono_us(); }

static void answer(const char *what) {
    char tmp[512]; FILE *f;
    snprintf(tmp, sizeof tmp, "%s.new", animfile);
    f = fopen(tmp, "w");
    if (f) { fprintf(f, "%d %s\n", st_no, what); fclose(f); rename(tmp, animfile); }
}
static void start_reset(void) { /* the view is off, or the jar has dropped it */
    if (st_state != ST_NONE) {
        if (st_state != ST_DONE && st_state != ST_SHUT) say("ttvlive: start animation %d dropped\n", st_no);
        start_free();
    }
    st_state = ST_NONE; st_no = 0;
}
/* Something has to be drawn again although the feed is quiet. */
static int start_busy(void) { return st_state == ST_LOAD || st_state == ST_WAIT || st_state == ST_PLAY || st_state == ST_CLOSE; }

/* The order byte, once per drawn frame. 1 = keep the screen black. */
static int start_order(int b, int view, int plain) {
    long long now = now_us();
    static long long tick; float dt = tick ? (now - tick) / 1e6f : 0;
    int up = 0;
    tick = now;
    if (dt < 0 || dt > 0.5f) dt = 0;
    moving = (b & 1) && bg_ok;
    anim_view = view; g_late = view ? 1.00f : 0;
    anim_t = -1; shade = 0;
    if (!(b & 6)) start_reset();
    else if (b >> 4 != st_no || view != st_view) {
        cl_t = -1;
        if ((b & 6) == 6 && st_state == ST_PLAY && view == st_view) { cl_rate = st_short ? SHORT_RATE : 1; cl_t = (now - st_from) / 1e6f * cl_rate + (st_short ? T_SHORT + g_late : 0); }
        else start_reset();
        st_no = b >> 4; st_view = view; st_short = b >> 2 & 1; st_step = 0; st_state = (b & 6) == 6 ? ST_CLOSE : st_short ? ST_WAIT : ST_LOAD;
        if (st_state != ST_CLOSE && (!bg_ok || !sk_prog)) { st_state = ST_DONE; answer("no"); }
        st_from = now;
    }
    if (st_state == ST_LOAD) {
        if (!start_load(view, st_step)) { say("ttvlive: no start animation\n"); start_free(); st_state = ST_DONE; answer("no"); }
        else if (++st_step == LOADS) { say("ttvlive: start animation %d loaded in %d ms\n", st_no, (int) ((now_us() - st_from) / 1000)); st_state = ST_WAIT; }
    }
    if (st_state == ST_WAIT && (b & 8)) { st_state = ST_PLAY; st_from = st_last = now = now_us(); st_frames = st_worst = 0; answer("play"); }
    if (st_state == ST_PLAY) {
        int d = (int) (now - st_last);
        anim_t = (now - st_from) / 1e6f * (st_short ? SHORT_RATE : 1) + (st_short ? T_SHORT + g_late : 0);
        if (d > st_worst) st_worst = d;
        st_last = now; st_frames++;
        if (anim_t >= (st_short ? T_SHORT_END : T_END)) {
            say("ttvlive: start animation %d (%s) done, %d frames in %d ms, longest gap %d ms\n", st_no, st_short ? "short" : "whole", st_frames, (int) ((now - st_from) / 1000), st_worst / 1000);
            start_free(); anim_t = -1; st_state = ST_DONE;
        } else up = !st_short && anim_t > T_DASH + 0.4f && anim_t < T_END - 0.55f;
    }
    if (st_state == ST_CLOSE) { /* without the pictures it only goes dark */
        float p = (now - st_from) / 1e6f / CLOSE_S;
        if (p >= 1) { say("ttvlive: view closed\n"); start_free(); st_state = ST_SHUT; }
        else if (cl_t >= 0) { anim_t = cl_t + p * CLOSE_S * cl_rate; if (anim_t >= T_END) anim_t = -1; shade = ph(p, 0, 0.75f); }
        else { if (bg_ok && !plain) anim_t = T_OUT - p * (T_OUT - T_RING); shade = plain || !bg_ok ? p : ph(p, 0.62f, 0.97f); }
    }
    bg_on = anim_t >= 0 || (moving && !slow);
    { static float run; float want = anim_t >= 0 ? (float) up : cl((bg_rpm - 1500) / 5000.0f); run += (want - run) * fminf(1, dt * 4); bgt += dt; bgp += (1 + 5 * run) * dt; }
    if (bgt > 3600) bgt = 0; /* the clock stays fine enough; the pattern jumps once an hour */
    if (bgp > 3600) bgp = 0;
    return st_state == ST_LOAD || st_state == ST_WAIT || st_state == ST_SHUT;
}
