package local.tt;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Vector;

/**
 * tele59: reference frames for the native view (option B, 2026-12-06). The car draws its own look
 * so that ttovl can copy it 1:1: the head unit's screenshots of these frames are the reference.
 * Off unless /tmp/tt-tele-ref holds a request (ttref.sh writes it, one line):
 *   static PAGE   the page with everything that changes with the data left out (the background)
 *   dN PAGE       the page with fixed data set N: 1 mid (4200), 2 lights (5800), 3 shift (6300),
 *                 4 flash (6700), 5 launch armed, 6 launch ready
 *   sheet N       glyph sheet N (Classic only): each character of each text style the view uses,
 *                 white on black, one cell per character, clear of the stock dials and bars
 * PAGE: 0 live, 2 Haldex, 3 power. Each frame writes what it drew to /tmp/tt-ref (slot list, or the
 * sheet's cells). A layout of its own: the session's dyno curves, peaks and smoothing stay as they
 * are. Pure Java: the PC simulator runs it too.
 */
final class TeleRef {
    static final File REQ = new File("/tmp/tt-tele-ref");
    static final File OUT = new File("/tmp/tt-ref");
    /** A fixed clock: the flash's blink and the launch pulse are on, the same in every shot. */
    static final long NOW = 1000000L;
    static final int[] PAGES = {TeleLayout.PAGE_LIVE, TeleLayout.PAGE_HALDEX, TeleLayout.PAGE_POWER};
    static final int SETS = 6;
    /** Data set 7, for finding the slots that change only: every value unlike set 1 (never a shot). */
    static final int ALT = 7;
    private static final int SHEET_INK = 0xFFFFFFFF;
    /** Characters every style with a number gets, besides the ones seen in it. */
    private static final String NUM = "0123456789-+.%";
    private static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    /** Sheet areas on the Classic view clear of the stock dials, tab bar and bottom bar (x0, y0, x1, y1). */
    private static final int[][] SAFE = {{60, 104, 1380, 262}, {362, 262, 1078, 466}};

    /** Text size in percent of the layout's (TeleView.fontPct): the car's font size per style. */
    static volatile int fontPct = 70;
    static volatile boolean on;
    /** 0 static, 1..6 data set, -1 sheet. */
    static int what;
    static int page;
    static int sheet;
    /** Changes with every new request (frame key, cache). */
    static int gen;

    private static String reqLine;
    private static TeleLayout cached;
    private static int cachedGen = -1;
    private static int cachedSig;
    // the sheet's plan: text styles (int[]{bold, size}) and their characters; full strings seen
    private static Vector specs;
    private static Vector specChars;
    private static Vector samples;
    private static int planPct;
    private static boolean metricsDue;
    static int sheets;

    private TeleRef() {
    }

    /** Reads the request (tick thread, once a second). */
    static void poll() {
        String l = readLine(REQ);
        if (l == null ? reqLine == null : l.equals(reqLine)) {
            return;
        }
        reqLine = l;
        gen++;
        boolean ok = false;
        if (l != null) {
            java.util.StringTokenizer tk = new java.util.StringTokenizer(l);
            String w = tk.hasMoreTokens() ? tk.nextToken() : "";
            int n = -1;
            try {
                n = tk.hasMoreTokens() ? Integer.parseInt(tk.nextToken()) : 0;
            } catch (NumberFormatException e) {
                n = -1;
            }
            if (w.equals("sheet") && n >= 0) {
                what = -1;
                sheet = n;
                page = 0;
                ok = true;
            } else if (n == 0 || n == 2 || n == 3) {
                page = n;
                if (w.equals("static")) {
                    what = 0;
                    ok = true;
                } else if (w.length() == 2 && w.charAt(0) == 'd' && w.charAt(1) >= '1' && w.charAt(1) <= '0' + SETS) {
                    what = w.charAt(1) - '0';
                    ok = true;
                }
            }
            if (!ok) {
                RgdBus.note(new StringBuffer("tele ref: bad request '").append(l)
                    .append("' (static|d1..d6 0|2|3, or sheet N)").toString());
            }
        }
        on = ok;
        if (l == null) {
            RgdBus.note("tele ref: off");
        }
    }

    /** The frame key's extra bits: a new node set per request. */
    static int code() {
        return (gen & 0xFF) + 1;
    }

    /** True once after a sheet plan is made: the HMI thread measures the font (TeleRefJob). */
    static boolean takeMetrics() {
        boolean d = metricsDue;
        metricsDue = false;
        return d;
    }

    static Vector specs() {
        return specs;
    }

    static Vector specChars() {
        return specChars;
    }

    static Vector samples() {
        return samples;
    }

    /** The requested frame for the view on screen, with cur's art and shift settings. Tick thread. */
    static TeleLayout frame(TeleLayout cur, int view) {
        int sig = view | (cur.themed ? 2 : 0) | (cur.carArt ? 4 : 0) | (cur.glowArt ? 8 : 0) | (cur.chibiArt ? 16 : 0)
            | (cur.bloomArt ? 32 : 0) | (cur.shadows ? 64 : 0) | (cur.paintedStrip ? 128 : 0) | (fontPct << 8);
        if (cached != null && cachedGen == gen && cachedSig == sig) {
            return cached;
        }
        long t0 = System.currentTimeMillis();
        StringBuffer log = new StringBuffer();
        StringBuffer name = new StringBuffer();
        TeleLayout t;
        if (what < 0) {
            t = sheetFrame(cur, view, sheet, log);
            name.append("sheet-").append(sheet);
        } else {
            name.append(view == TeleLayout.VIEW_LARGE ? "classic-" : "sport-").append(pageName(page)).append('-');
            boolean[] dyn = null;
            if (what == 0) {
                dyn = mask(cur, view, page, log);
                name.append("static");
            } else {
                name.append('d').append(what);
            }
            t = made(cur, what == 0 ? 1 : what, view, page, NOW);
            if (dyn != null) {
                for (int i = 0; i < t.count && i < dyn.length; i++) {
                    if (dyn[i]) {
                        t.vis[i] = false;
                    }
                }
            }
            log.append("# ").append(name).append(": view ").append(view).append(" page ").append(page)
                .append(" fontPct ").append(fontPct).append(" themed ").append(cur.themed).append(" slots ")
                .append(t.count).append('\n');
            log.append("# i kind dyn vis x y w h rgba size bold align rot text | quad\n");
            slotList(t, dyn, log);
        }
        name.append(".txt");
        write(name.toString(), log);
        cached = t;
        cachedGen = gen;
        cachedSig = sig;
        RgdBus.note(new StringBuffer("tele ref: ").append(name).append(' ').append(t.count).append(" slots, ")
            .append(System.currentTimeMillis() - t0).append(" ms").toString());
        return t;
    }

    static String pageName(int p) {
        return p == TeleLayout.PAGE_HALDEX ? "haldex" : p == TeleLayout.PAGE_POWER ? "power" : "live";
    }

    // ---------------------------------------------------------------- data

    /** A layout of its own with cur's art, look and shift settings. */
    private static TeleLayout fresh(TeleLayout cur) {
        TeleLayout t = new TeleLayout();
        t.themed = cur.themed;
        t.carArt = cur.carArt;
        t.glowArt = cur.glowArt;
        t.chibiArt = cur.chibiArt;
        t.bloomArt = cur.bloomArt;
        t.shadows = cur.shadows;
        t.paintedStrip = cur.paintedStrip;
        t.ovlStrip = false;
        t.testData = false;
        System.arraycopy(cur.gearShift, 0, t.gearShift, 0, t.gearShift.length);
        t.baseShiftRpm = cur.baseShiftRpm;
        t.limitRpm = cur.limitRpm;
        t.barFromRpm = cur.barFromRpm;
        t.barToRpm = cur.barToRpm;
        t.redlineRpm = cur.redlineRpm;
        t.imperial = cur.imperial;
        t.boostPsi = cur.boostPsi;
        return t;
    }

    private static void put(TeleLayout t, int ch, double v) {
        t.val[ch] = (int) Math.round(v * 1000.0);
        t.has[ch] = true;
    }

    /** Data set s (0: no link) into t. */
    static void data(TeleLayout t, int s) {
        for (int i = 0; i < TeleLayout.CHANNELS; i++) {
            t.has[i] = false;
            t.val[i] = 0;
        }
        String[] names = {"Street", "Autocross", "Launch", "Wet", "FWD"};
        int[] modes = {0, 9, 2, 9, 1};
        t.catN = names.length;
        for (int i = 0; i < names.length; i++) {
            t.catId[i] = i + 1;
            t.catName[i] = names[i];
            t.catMode[i] = modes[i];
        }
        t.link = s != 0;
        t.rateHz = s != 0 ? 20 : -1;
        if (s == 0) {
            return;
        }
        put(t, TeleLayout.CH_COOLANT, 92);
        put(t, TeleLayout.CH_OIL, 122);
        put(t, TeleLayout.CH_IAT, 38);
        put(t, TeleLayout.CH_DSG, 80);
        put(t, TeleLayout.CH_CLUTCH, 62);
        put(t, TeleLayout.CH_PRESET, 2);
        put(t, TeleLayout.CH_MODE, 9);
        put(t, TeleLayout.CH_LOCK_SET, 255);
        put(t, TeleLayout.CH_SELECTOR, 8);
        put(t, TeleLayout.CH_SPEED, 62);
        put(t, TeleLayout.CH_STEER, -120);
        put(t, TeleLayout.CH_LAUNCH, 0);
        // rpm, gear, pedal %, brake bar, boost kPa, Haldex target %, actual %, torque Nm
        double[][] d = {
            {4200, 3, 62, 19, 100, 40, 40, 280},
            {5800, 3, 99, 0, 110, 100, 100, 370},
            {6300, 3, 99, 0, 115, 60, 60, 330},
            {6700, 3, 28, 13, 120, 70, 60, 300},
            {3800, 1, 45, 62, 140, 40, 40, 200},
            {3800, 1, 45, 62, 0, 100, 100, 200},
            {2500, 5, 10, 40, -50, 0, 0, 100},
        };
        double[] v = d[s - 1];
        put(t, TeleLayout.CH_RPM, v[0]);
        put(t, TeleLayout.CH_GEAR, v[1]);
        put(t, TeleLayout.CH_PEDAL, v[2]);
        put(t, TeleLayout.CH_BRAKE, v[3]);
        put(t, TeleLayout.CH_BOOST, v[4]);
        put(t, TeleLayout.CH_HX_TARGET, v[5]);
        put(t, TeleLayout.CH_HX_ACTUAL, v[6]);
        put(t, TeleLayout.CH_ETORQUE, v[7]);
        if (s == 2) {
            put(t, TeleLayout.CH_OIL, 132);
        } else if (s == 4) {
            put(t, TeleLayout.CH_STEER, -300);
        } else if (s == ALT) {
            put(t, TeleLayout.CH_COOLANT, 110);
            put(t, TeleLayout.CH_OIL, 141);
            put(t, TeleLayout.CH_IAT, 51);
            put(t, TeleLayout.CH_DSG, 103);
            put(t, TeleLayout.CH_CLUTCH, 96);
            put(t, TeleLayout.CH_PRESET, 4);
            put(t, TeleLayout.CH_STEER, 215);
            put(t, TeleLayout.CH_SPEED, 121);
        } else if (s >= 5) {
            put(t, TeleLayout.CH_SPEED, 0);
            put(t, TeleLayout.CH_LAUNCH, 1);
            put(t, TeleLayout.CH_OIL, s == 5 ? 135 : 110);
            put(t, TeleLayout.CH_CLUTCH, s == 5 ? 95 : 45);
        }
    }

    /** The fixed session curve for the power page: Nm at rpm. */
    private static double curveNm(int rpm) {
        if (rpm <= 1800) {
            return 200 + 180.0 * (rpm - 1000) / 800.0;
        }
        if (rpm <= 5200) {
            return 380;
        }
        return 380 - 90.0 * (rpm - 5200) / 1800.0;
    }

    /** t built for (view, page) with data set s, settled (smoothing done), the clock ending at end. */
    private static TeleLayout made(TeleLayout cur, int s, int view, int page, long end) {
        TeleLayout t = fresh(cur);
        if (s != 0 && page == TeleLayout.PAGE_POWER) {
            // the power page's curves: one pass up the rev range (dynoSample keeps the best per band)
            data(t, s);
            int k = 0;
            for (int r = 1000; r <= 7000; r += 200) {
                put(t, TeleLayout.CH_RPM, r);
                put(t, TeleLayout.CH_ETORQUE, s == ALT ? 0.8 * curveNm(r) : curveNm(r));
                t.now = end - 20000L + k * 100L;
                k++;
                t.build(view, page);
            }
        }
        data(t, s);
        for (int k = 15; k >= 0; k--) {
            t.now = end - k * 100L; // the same blink phase as end at k = 0
            t.build(view, page);
        }
        return t;
    }

    /**
     * Slots of (view, page) that change with the data or the clock: set 1's slots that do not appear,
     * identical and in the same order, in every other set's build (no link, sets 2-6, ALT, the flash's
     * other blink phase). Matched as a longest common subsequence: some parts draw more or fewer
     * slots with the data (the launch banner, the Haldex page's axle dashes).
     */
    private static boolean[] mask(TeleLayout cur, int view, int page, StringBuffer log) {
        TeleLayout b = made(cur, 1, view, page, NOW);
        int n = b.count;
        boolean[] dyn = new boolean[n];
        for (int s = 0; s <= ALT + 1; s++) {
            if (s == 1) {
                continue;
            }
            TeleLayout o = s <= ALT ? made(cur, s, view, page, NOW) : made(cur, 4, view, page, NOW + 100L);
            int m = match(b, o, dyn);
            log.append("# set ").append(s <= ALT ? s : 40).append(": ").append(o.count).append(" slots, ").append(m)
                .append(" of set 1's ").append(n).append(" found").append('\n');
        }
        int c = 0;
        for (int i = 0; i < n; i++) {
            if (dyn[i]) {
                c++;
            }
        }
        log.append("# dynamic: ").append(c).append(" of ").append(n).append(" (set 40: set 4, blink off)").append('\n');
        return dyn;
    }

    /** Marks a's slots that are not in the longest common subsequence with b; returns how many are. */
    private static int match(TeleLayout a, TeleLayout b, boolean[] dyn) {
        int n = a.count;
        int m = b.count;
        int[] l = new int[(n + 1) * (m + 1)];
        int w = m + 1;
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                l[i * w + j] = same(a, i, b, j) ? l[(i + 1) * w + j + 1] + 1
                    : Math.max(l[(i + 1) * w + j], l[i * w + j + 1]);
            }
        }
        boolean[] hit = new boolean[n];
        int i = 0;
        int j = 0;
        int found = 0;
        while (i < n && j < m) {
            if (same(a, i, b, j) && l[i * w + j] == l[(i + 1) * w + j + 1] + 1) {
                hit[i] = true;
                found++;
                i++;
                j++;
            } else if (l[(i + 1) * w + j] >= l[i * w + j + 1]) {
                i++;
            } else {
                j++;
            }
        }
        for (int k = 0; k < n; k++) {
            if (!hit[k]) {
                dyn[k] = true;
            }
        }
        return found;
    }

    private static boolean same(TeleLayout a, int i, TeleLayout b, int j) {
        if (a.kind[i] != b.kind[j] || a.x[i] != b.x[j] || a.y[i] != b.y[j] || a.w[i] != b.w[j] || a.h[i] != b.h[j]
            || a.rgba[i] != b.rgba[j] || a.size[i] != b.size[j] || a.align[i] != b.align[j] || a.bold[i] != b.bold[j]
            || a.vis[i] != b.vis[j] || a.rot[i] != b.rot[j]) {
            return false;
        }
        String p = a.text[i];
        String q = b.text[j];
        if (p == null ? q != null : !p.equals(q)) {
            return false;
        }
        for (int k = 0; k < 4; k++) {
            if (a.qx[4 * i + k] != b.qx[4 * j + k] || a.qy[4 * i + k] != b.qy[4 * j + k]) {
                return false;
            }
        }
        return true;
    }

    private static void slotList(TeleLayout t, boolean[] dyn, StringBuffer log) {
        for (int i = 0; i < t.count; i++) {
            log.append(i).append(' ').append(t.kind[i]).append(' ').append(dyn != null && i < dyn.length && dyn[i] ? 1 : 0)
                .append(' ').append(t.vis[i] ? 1 : 0).append(' ').append(t.x[i]).append(' ').append(t.y[i]).append(' ')
                .append(t.w[i]).append(' ').append(t.h[i]).append(' ').append(Integer.toHexString(t.rgba[i])).append(' ')
                .append(t.size[i]).append(' ').append(t.bold[i] ? 1 : 0).append(' ').append(t.align[i]).append(' ')
                .append(t.rot[i]).append(' ').append(t.text[i] == null ? "-" : quote(t.text[i]));
            if (t.kind[i] == TeleLayout.QUAD) {
                log.append(" |");
                for (int k = 0; k < 4; k++) {
                    log.append(' ').append(t.qx[4 * i + k]).append(',').append(t.qy[4 * i + k]);
                }
            }
            log.append('\n');
        }
    }

    private static String quote(String s) {
        StringBuffer b = new StringBuffer("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7E || c == '"' || c == '\\') {
                b.append("\\u");
                String h = Integer.toHexString(c);
                for (int k = h.length(); k < 4; k++) {
                    b.append('0');
                }
                b.append(h);
            } else {
                b.append(c);
            }
        }
        return b.append('"').toString();
    }

    // ---------------------------------------------------------------- glyph sheet

    /** Every text style the view's pages use (both views, all data sets) and the characters seen in it. */
    private static void plan(TeleLayout cur) {
        Vector sp = new Vector();
        Vector ch = new Vector();
        Vector sm = new Vector();
        for (int v = 0; v < 2; v++) {
            for (int pi = 0; pi < PAGES.length; pi++) {
                for (int s = 0; s <= ALT; s++) {
                    TeleLayout o = made(cur, s, v, PAGES[pi], NOW);
                    for (int i = 0; i < o.count; i++) {
                        if (o.kind[i] != TeleLayout.TEXT || o.text[i] == null || o.text[i].length() == 0) {
                            continue;
                        }
                        int k = find(sp, o.bold[i], o.size[i]);
                        if (k < 0) {
                            sp.addElement(new int[] {o.bold[i] ? 1 : 0, o.size[i]});
                            ch.addElement(new StringBuffer());
                            k = sp.size() - 1;
                        }
                        StringBuffer cs = (StringBuffer) ch.elementAt(k);
                        String str = o.text[i];
                        for (int j = 0; j < str.length(); j++) {
                            addChar(cs, str.charAt(j));
                        }
                        if (sm.size() < 400) {
                            String key = new StringBuffer().append(k).append(' ').append(quote(str)).toString();
                            if (!sm.contains(key)) {
                                sm.addElement(key);
                            }
                        }
                    }
                }
            }
        }
        // numbers get every digit and sign, words every capital
        for (int k = 0; k < sp.size(); k++) {
            StringBuffer cs = (StringBuffer) ch.elementAt(k);
            String seen = cs.toString();
            boolean num = false;
            boolean cap = false;
            for (int j = 0; j < seen.length(); j++) {
                char c = seen.charAt(j);
                num |= c >= '0' && c <= '9';
                cap |= c >= 'A' && c <= 'Z';
            }
            if (num) {
                for (int j = 0; j < NUM.length(); j++) {
                    addChar(cs, NUM.charAt(j));
                }
            }
            if (cap) {
                for (int j = 0; j < UPPER.length(); j++) {
                    addChar(cs, UPPER.charAt(j));
                }
            }
        }
        // largest first (bold before regular), characters in code order; the samples' style numbers follow
        int n = sp.size();
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        for (int i = 1; i < n; i++) {
            for (int j = i; j > 0 && before((int[]) sp.elementAt(order[j]), (int[]) sp.elementAt(order[j - 1])); j--) {
                int x = order[j];
                order[j] = order[j - 1];
                order[j - 1] = x;
            }
        }
        int[] rank = new int[n];
        specs = new Vector();
        specChars = new Vector();
        for (int i = 0; i < n; i++) {
            rank[order[i]] = i;
            specs.addElement(sp.elementAt(order[i]));
            specChars.addElement(sorted(((StringBuffer) ch.elementAt(order[i])).toString()));
        }
        samples = new Vector();
        for (int i = 0; i < sm.size(); i++) {
            String e = (String) sm.elementAt(i);
            int sp1 = e.indexOf(' ');
            int k = Integer.parseInt(e.substring(0, sp1));
            samples.addElement(new StringBuffer().append(rank[k]).append(e.substring(sp1)).toString());
        }
        planPct = fontPct;
        metricsDue = true;
    }

    private static boolean before(int[] a, int[] b) {
        return a[1] != b[1] ? a[1] > b[1] : a[0] > b[0];
    }

    private static int find(Vector sp, boolean bold, int size) {
        for (int k = 0; k < sp.size(); k++) {
            int[] e = (int[]) sp.elementAt(k);
            if (e[0] == (bold ? 1 : 0) && e[1] == size) {
                return k;
            }
        }
        return -1;
    }

    private static void addChar(StringBuffer cs, char c) {
        if (c == ' ') {
            return;
        }
        for (int i = 0; i < cs.length(); i++) {
            if (cs.charAt(i) == c) {
                return;
            }
        }
        cs.append(c);
    }

    private static String sorted(String s) {
        char[] c = s.toCharArray();
        for (int i = 1; i < c.length; i++) {
            for (int j = i; j > 0 && c[j] < c[j - 1]; j--) {
                char x = c[j];
                c[j] = c[j - 1];
                c[j - 1] = x;
            }
        }
        return new String(c);
    }

    /** Sheet n: the cells that fall on it. Writes the cell list (and the sheet count) to the log. */
    private static TeleLayout sheetFrame(TeleLayout cur, int view, int n, StringBuffer log) {
        if (specs == null || planPct != fontPct) {
            plan(cur);
        }
        TeleLayout t = fresh(cur);
        t.refBegin();
        if (view != TeleLayout.VIEW_LARGE) {
            t.refText(380, 200, 40, true, SHEET_INK, "REF SHEET: CLASSIC VIEW ONLY");
            log.append("# sport view: no sheet\n");
            return t;
        }
        StringBuffer cells = new StringBuffer();
        int sh = 0;
        int r = 0;
        int x = SAFE[0][0];
        int y = SAFE[0][1];
        int rowH = 0;
        int used = 1;
        for (int k = 0; k < specs.size(); k++) {
            int[] e = (int[]) specs.elementAt(k);
            String cs = (String) specChars.elementAt(k);
            int sz = e[1];
            int cw = sz * 115 / 100 + 8;
            int chh = sz * 125 / 100 + 10;
            if (x != SAFE[r][0]) { // each style starts a row
                x = SAFE[r][0];
                y += rowH;
                rowH = 0;
            }
            for (int j = 0; j < cs.length(); j++) {
                if (x + cw > SAFE[r][2]) {
                    x = SAFE[r][0];
                    y += rowH;
                    rowH = 0;
                }
                if (y + chh > SAFE[r][3]) {
                    r++;
                    if (r >= SAFE.length) {
                        r = 0;
                        sh++;
                        used = 1;
                    }
                    x = SAFE[r][0];
                    y = SAFE[r][1];
                    rowH = 0;
                }
                if (used >= TeleLayout.MAX - 2) {
                    sh++;
                    r = 0;
                    x = SAFE[0][0];
                    y = SAFE[0][1];
                    rowH = 0;
                    used = 1;
                }
                char c = cs.charAt(j);
                if (sh == n) {
                    t.refText(x, y, sz, e[0] != 0, SHEET_INK, String.valueOf(c));
                    cells.append("cell ").append((int) c).append(' ').append(k).append(' ').append(e[0]).append(' ')
                        .append(sz).append(' ').append(x).append(' ').append(y).append(' ').append(cw).append(' ')
                        .append(chh).append('\n');
                }
                used++;
                x += cw;
                rowH = Math.max(rowH, chh);
            }
        }
        sheets = sh + 1;
        log.append("sheets ").append(sheets).append('\n');
        log.append("# fontPct ").append(fontPct).append("; style k: bold size fs characters\n");
        for (int k = 0; k < specs.size(); k++) {
            int[] e = (int[]) specs.elementAt(k);
            log.append("style ").append(k).append(' ').append(e[0]).append(' ').append(e[1]).append(' ')
                .append(Math.max(8, e[1] * fontPct / 100)).append(' ').append(quote((String) specChars.elementAt(k)))
                .append('\n');
        }
        log.append("# cell char(code) style bold size x y cellW cellH: text node at (x, y + 0.82 size), left aligned\n");
        log.append(cells);
        return t;
    }

    // ---------------------------------------------------------------- files

    static void write(String name, StringBuffer s) {
        FileOutputStream o = null;
        try {
            OUT.mkdirs();
            o = new FileOutputStream(new File(OUT, name));
            o.write(s.toString().getBytes("UTF-8"));
        } catch (Throwable t) {
            RgdBus.note(new StringBuffer("tele ref: cannot write ").append(name).append(' ').append(String.valueOf(t)).toString());
        } finally {
            try {
                if (o != null) {
                    o.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static String readLine(File f) {
        if (!f.exists()) {
            return null;
        }
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
            try {
                String l = r.readLine();
                return l == null ? null : l.trim();
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }
}
