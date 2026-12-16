package local.tt;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Area;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

/**
 * PC-only (not in the jar), option B step 1 (2026-12-09): the native view's assets from the
 * reference frames (tele59 TeleRef + ttref.sh), the car's or the simulator's.
 *
 *   pack REFDIR SHOTDIR BG METRICS OUT.ttv
 *       REFDIR: sheet-N.txt (styles, cells) and the slot lists; SHOTDIR: sheet-N.png;
 *       BG: what is under the sheet cells (car: theme-classic.rgba; sim: a sheet frame with no
 *       cells, .png); METRICS: the car's metrics.txt (EALManager widths) or one from pcmetrics.
 *       Each glyph: alpha = how far the white ink moved the pixel from BG toward white
 *       (least squares over R, G, B), trimmed, with its offset from the text slot's corner.
 *   pcmetrics REFDIR OUT   the simulator's widths (its fonts) in the car's metrics.txt format
 *   rgb IN.png|IN.rgba OUT.rgb   1440 x 540 RGB for ttview-pc (RGBA over black)
 *   clip OUT.a8 VIEW       the simulator's visible area (TeleSim.visible), 8-bit coverage
 *   diff A.rgb B.rgb OUT.png [CLIP.a8]   differences: counts by size, and a picture (red = >24)
 *
 * TTV1 (big-endian): "TTV1"; styles: n, then k bold size fs glyphs, per glyph code adv ox oy w h
 * (int32) and w*h alpha bytes; kerns: n, then style a b d; strings: n, then style width len and
 * len chars (int16); icons: n, then id w h (int32) and w*h premultiplied RGBA made in white
 * (TeleIcons.argb, as the jar makes them; ttview tints them).
 */
public class ViewPack {
    static final int W = 1440;
    static final int H = 540;

    public static void main(String[] a) throws Exception {
        if (a[0].equals("pack")) {
            pack(new File(a[1]), new File(a[2]), new File(a[3]), new File(a[4]), new File(a[5]));
        } else if (a[0].equals("pcmetrics")) {
            pcmetrics(new File(a[1]), new File(a[2]));
        } else if (a[0].equals("rgb")) {
            int[] p = load(new File(a[1]));
            writeRgb(p, new File(a[2]));
        } else if (a[0].equals("clip")) {
            clip(new File(a[1]), Integer.parseInt(a[2]));
        } else if (a[0].equals("diff")) {
            diff(new File(a[1]), new File(a[2]), new File(a[3]), a.length > 4 ? new File(a[4]) : null);
        }
    }

    // ---------------------------------------------------------------- sheets and slot lists

    static class Style {
        int k, bold, size, fs;
        String chars;
        Map<Integer, int[]> cells = new LinkedHashMap<>(); // code -> sheet, x, y, cw, ch
        Map<Integer, Integer> adv = new LinkedHashMap<>();
    }

    static List<Style> styles(File ref) throws IOException {
        List<Style> st = new ArrayList<>();
        int sheets = 1;
        for (int n = 0; n < sheets; n++) {
            for (String l : lines(new File(ref, "sheet-" + n + ".txt"))) {
                String[] f = l.split(" ");
                if (f[0].equals("sheets")) {
                    sheets = Integer.parseInt(f[1]);
                } else if (f[0].equals("style") && n == 0) {
                    Style s = new Style();
                    s.k = Integer.parseInt(f[1]);
                    s.bold = Integer.parseInt(f[2]);
                    s.size = Integer.parseInt(f[3]);
                    s.fs = Integer.parseInt(f[4]);
                    s.chars = unquote(l.substring(l.indexOf('"')));
                    st.add(s);
                } else if (f[0].equals("cell")) {
                    Style s = st.get(Integer.parseInt(f[2]));
                    s.cells.put(Integer.parseInt(f[1]), new int[] {n, Integer.parseInt(f[5]), Integer.parseInt(f[6]),
                        Integer.parseInt(f[7]), Integer.parseInt(f[8])});
                }
            }
        }
        return st;
    }

    /** Slot text lines: {style key "bold size", text} for every text slot in the slot lists. */
    static List<String[]> slotTexts(File ref) throws IOException {
        List<String[]> out = new ArrayList<>();
        File[] fs = ref.listFiles();
        for (File f : fs) {
            String n = f.getName();
            if (!n.endsWith(".txt") || n.startsWith("sheet") || n.equals("metrics.txt")) {
                continue;
            }
            for (String l : lines(f)) {
                if (l.startsWith("#")) {
                    continue;
                }
                String[] t = l.split(" ");
                if (t.length < 14 || !t[1].equals("1")) {
                    continue;
                }
                int q = l.indexOf('"');
                if (q < 0) {
                    continue;
                }
                int e = l.lastIndexOf('"');
                out.add(new String[] {t[10] + " " + t[9], unquote(l.substring(q, e + 1))});
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- pcmetrics

    static void pcmetrics(File ref, File out) throws IOException {
        List<Style> st = styles(ref);
        BufferedImage im = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        StringBuilder o = new StringBuilder("# simulator text widths (FontMetrics.stringWidth, TeleSim's fonts)\n");
        Map<String, Integer> byKey = new LinkedHashMap<>();
        FontMetrics[] fm = new FontMetrics[st.size()];
        for (Style s : st) {
            fm[s.k] = g.getFontMetrics(new Font(Chrome.FAMILY, s.bold != 0 ? Font.BOLD : Font.PLAIN, s.size));
            byKey.put(s.bold + " " + s.size, s.k);
            o.append("style ").append(s.k).append(' ').append(s.bold).append(' ').append(s.size).append(' ').append(s.fs)
                .append('\n');
            String cs = s.chars + " ";
            for (int j = 0; j < cs.length(); j++) {
                o.append("w ").append((int) cs.charAt(j)).append(' ').append(fm[s.k].stringWidth(cs.substring(j, j + 1)))
                    .append('\n');
            }
            String p1 = "0123456789-+.%", p2 = "0123456789-+.%°Ck ";
            for (int x = 0; x < p1.length(); x++) {
                char ca = p1.charAt(x);
                if (cs.indexOf(ca) < 0) {
                    continue;
                }
                for (int y = 0; y < p2.length(); y++) {
                    char cb = p2.charAt(y);
                    if (cs.indexOf(cb) < 0) {
                        continue;
                    }
                    int d = fm[s.k].stringWidth("" + ca + cb) - fm[s.k].stringWidth("" + ca) - fm[s.k].stringWidth("" + cb);
                    if (d != 0) {
                        o.append("kern ").append((int) ca).append(' ').append((int) cb).append(' ').append(d).append('\n');
                    }
                }
            }
        }
        o.append("# str style width \"text\"\n");
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String[] t : slotTexts(ref)) {
            Integer k = byKey.get(t[0]);
            if (k == null || !seen.add(k + " " + t[1])) {
                continue;
            }
            o.append("str ").append(k).append(' ').append(fm[k].stringWidth(t[1])).append(' ').append(quote(t[1])).append('\n');
        }
        write(out, o.toString());
        System.out.println("pcmetrics: " + st.size() + " styles, " + seen.size() + " strings");
    }

    // ---------------------------------------------------------------- pack

    static void pack(File ref, File shots, File bgf, File metrics, File out) throws IOException {
        List<Style> st = styles(ref);
        int[] bg = load(bgf);
        // metrics: per style widths, kerns, strings
        List<int[]> kerns = new ArrayList<>();
        List<Object[]> strs = new ArrayList<>();
        Style cur = null;
        for (String l : lines(metrics)) {
            String[] f = l.split(" ");
            if (f[0].equals("style")) {
                cur = st.get(Integer.parseInt(f[1]));
                if (cur.bold != Integer.parseInt(f[2]) || cur.size != Integer.parseInt(f[3])) {
                    throw new IOException("metrics style " + f[1] + " is not the sheet's");
                }
            } else if (f[0].equals("w")) {
                cur.adv.put(Integer.parseInt(f[1]), Integer.parseInt(f[2]));
            } else if (f[0].equals("kern")) {
                kerns.add(new int[] {cur.k, Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])});
            } else if (f[0].equals("str")) {
                strs.add(new Object[] {Integer.valueOf(f[1]), Integer.valueOf(f[2]), unquote(l.substring(l.indexOf('"')))});
            }
        }
        Map<Integer, int[]> sheetPx = new LinkedHashMap<>();
        DataOutputStream d = new DataOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(out)));
        d.writeBytes("TTV1");
        d.writeInt(st.size());
        int glyphs = 0;
        long inkSum = 0;
        for (Style s : st) {
            List<Integer> codes = new ArrayList<>(s.adv.keySet());
            for (Integer c : s.cells.keySet()) {
                if (!codes.contains(c)) {
                    codes.add(c);
                }
            }
            d.writeInt(s.k);
            d.writeInt(s.bold);
            d.writeInt(s.size);
            d.writeInt(s.fs);
            d.writeInt(codes.size());
            for (Integer c : codes) {
                int[] cell = s.cells.get(c);
                Integer adv = s.adv.get(c);
                d.writeInt(c);
                d.writeInt(adv == null ? -1 : adv);
                if (cell == null) { // the space: an advance only
                    d.writeInt(0);
                    d.writeInt(0);
                    d.writeInt(0);
                    d.writeInt(0);
                    continue;
                }
                int[] px = sheetPx.get(cell[0]);
                if (px == null) {
                    px = load(new File(shots, "sheet-" + cell[0] + ".png"));
                    sheetPx.put(cell[0], px);
                }
                // the cell's area, a little more to the left and top (overhang), less to the right
                int x0 = cell[1] - 4, y0 = cell[2] - 4, x1 = cell[1] + cell[3] - 4, y1 = cell[2] + cell[4] - 2;
                int cw = x1 - x0, ch = y1 - y0;
                int[] al = new int[cw * ch];
                int bx0 = cw, by0 = ch, bx1 = -1, by1 = -1;
                for (int y = 0; y < ch; y++) {
                    for (int x = 0; x < cw; x++) {
                        int i = (y0 + y) * W + x0 + x;
                        int p = px[i], b = bg[i];
                        double num = 0, den = 0;
                        for (int sft = 0; sft <= 16; sft += 8) {
                            int pc = (p >> sft) & 255, bc = (b >> sft) & 255;
                            num += (pc - bc) * (double) (255 - bc);
                            den += (255 - bc) * (double) (255 - bc);
                        }
                        int v = den < 1 ? 0 : (int) Math.round(255 * Math.max(0, Math.min(1, num / den)));
                        if (v < 6) {
                            v = 0; // background noise (shot compression, picture under the cell)
                        }
                        al[y * cw + x] = v;
                        if (v > 0) {
                            bx0 = Math.min(bx0, x);
                            by0 = Math.min(by0, y);
                            bx1 = Math.max(bx1, x);
                            by1 = Math.max(by1, y);
                        }
                    }
                }
                if (bx1 < 0) {
                    d.writeInt(0);
                    d.writeInt(0);
                    d.writeInt(0);
                    d.writeInt(0);
                    System.out.println("pack: style " + s.k + " '" + (char) (int) c + "': no ink");
                    continue;
                }
                int gw = bx1 - bx0 + 1, gh = by1 - by0 + 1;
                d.writeInt(x0 + bx0 - cell[1]);
                d.writeInt(y0 + by0 - cell[2]);
                d.writeInt(gw);
                d.writeInt(gh);
                for (int y = 0; y < gh; y++) {
                    for (int x = 0; x < gw; x++) {
                        int v = al[(by0 + y) * cw + bx0 + x];
                        d.writeByte(v);
                        inkSum += v;
                    }
                }
                glyphs++;
            }
        }
        d.writeInt(kerns.size());
        for (int[] k : kerns) {
            for (int v : k) {
                d.writeInt(v);
            }
        }
        d.writeInt(strs.size());
        for (Object[] s : strs) {
            String t = (String) s[2];
            d.writeInt((Integer) s[0]);
            d.writeInt((Integer) s[1]);
            d.writeInt(t.length());
            for (int i = 0; i < t.length(); i++) {
                d.writeShort(t.charAt(i));
            }
        }
        // icons: every (id, w, h) in the slot lists
        LinkedHashSet<String> icons = new LinkedHashSet<>();
        for (File f : ref.listFiles()) {
            String n = f.getName();
            if (!n.endsWith(".txt") || n.startsWith("sheet") || n.equals("metrics.txt")) {
                continue;
            }
            for (String l : lines(f)) {
                String[] t = l.split(" ");
                if (!l.startsWith("#") && t.length > 9 && t[1].equals("3")) {
                    icons.add(t[9] + " " + t[6] + " " + t[7]);
                }
            }
        }
        // every gear at the three sizes the layout uses, and the symbols the frames did not show
        for (int gh : new int[] {156, 104, 34}) {
            for (int i = 0; i < TeleIcons.GLYPH_CHARS.length(); i++) {
                icons.add((TeleIcons.GLYPH + i) + " " + Math.round(gh * TeleIcons.GLYPH_ASPECT) + " " + gh);
            }
        }
        icons.add(TeleIcons.WIFI + " 20 20");
        d.writeInt(icons.size());
        for (String ic : icons) {
            String[] t = ic.split(" ");
            int id = Integer.parseInt(t[0]), w = Integer.parseInt(t[1]), h = Integer.parseInt(t[2]);
            d.writeInt(id);
            d.writeInt(w);
            d.writeInt(h);
            int[] px = TeleIcons.argb(id, w, h, 0xFFFFFF);
            for (int p : px) {
                int al = p >>> 24;
                d.writeByte(((p >> 16) & 255) * al / 255);
                d.writeByte(((p >> 8) & 255) * al / 255);
                d.writeByte((p & 255) * al / 255);
                d.writeByte(al);
            }
        }
        d.close();
        System.out.println("pack: " + st.size() + " styles, " + glyphs + " glyphs (ink " + inkSum / 255 + " px), " + kerns.size()
            + " kerns, " + strs.size() + " strings, " + icons.size() + " icons -> " + out + " (" + out.length() + " bytes)");
    }

    // ---------------------------------------------------------------- pictures

    /** Pixels as 0xRRGGBB (PNG, or .rgba 1440 x 540 over black). */
    static int[] load(File f) throws IOException {
        int[] p = new int[W * H];
        if (f.getName().endsWith(".rgba")) {
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            for (int i = 0; i < W * H; i++) {
                int a = b[4 * i + 3] & 255;
                p[i] = ((b[4 * i] & 255) * a / 255) << 16 | ((b[4 * i + 1] & 255) * a / 255) << 8 | (b[4 * i + 2] & 255) * a / 255;
            }
            return p;
        }
        BufferedImage im = ImageIO.read(f);
        for (int y = 0; y < Math.min(H, im.getHeight()); y++) {
            for (int x = 0; x < W; x++) {
                p[y * W + x] = im.getRGB(x, y) & 0xFFFFFF;
            }
        }
        return p;
    }

    static void writeRgb(int[] p, File f) throws IOException {
        byte[] b = new byte[W * H * 3];
        for (int i = 0; i < W * H; i++) {
            b[3 * i] = (byte) (p[i] >> 16);
            b[3 * i + 1] = (byte) (p[i] >> 8);
            b[3 * i + 2] = (byte) p[i];
        }
        java.nio.file.Files.write(f.toPath(), b);
    }

    static int[] readRgb(File f) throws IOException {
        byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
        int[] p = new int[W * H];
        for (int i = 0; i < W * H; i++) {
            p[i] = (b[3 * i] & 255) << 16 | (b[3 * i + 1] & 255) << 8 | (b[3 * i + 2] & 255);
        }
        return p;
    }

    static void clip(File out, int view) throws IOException {
        Area a = TeleSim.visible(view);
        BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(java.awt.Color.WHITE);
        g.fill(a);
        g.dispose();
        byte[] b = new byte[W * H];
        for (int i = 0; i < W * H; i++) {
            b[i] = (byte) (im.getRGB(i % W, i / W) & 255);
        }
        java.nio.file.Files.write(out.toPath(), b);
    }

    static void diff(File fa, File fb, File out, File clipf) throws IOException {
        int[] a = readRgb(fa), b = readRgb(fb);
        byte[] clip = clipf == null ? null : java.nio.file.Files.readAllBytes(clipf.toPath());
        int[] hist = new int[5]; // 0, 1-2, 3-8, 9-24, >24
        BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        int bx0 = W, by0 = H, bx1 = 0, by1 = 0;
        for (int i = 0; i < W * H; i++) {
            if (clip != null && (clip[i] & 255) == 0) {
                im.setRGB(i % W, i / W, 0);
                continue;
            }
            int m = 0;
            for (int s = 0; s <= 16; s += 8) {
                m = Math.max(m, Math.abs(((a[i] >> s) & 255) - ((b[i] >> s) & 255)));
            }
            hist[m == 0 ? 0 : m <= 2 ? 1 : m <= 8 ? 2 : m <= 24 ? 3 : 4]++;
            int g = (b[i] >> 8 & 255) / 3;
            im.setRGB(i % W, i / W, m > 24 ? 0xFF0000 : m > 8 ? 0xFFB000 : m > 2 ? 0x406080 : g << 16 | g << 8 | g);
            if (m > 24) {
                bx0 = Math.min(bx0, i % W);
                by0 = Math.min(by0, i / W);
                bx1 = Math.max(bx1, i % W);
                by1 = Math.max(by1, i / W);
            }
        }
        ImageIO.write(im, "png", out);
        System.out.println("diff: same " + hist[0] + ", 1-2: " + hist[1] + ", 3-8: " + hist[2] + ", 9-24: " + hist[3] + ", >24: "
            + hist[4] + (hist[4] > 0 ? " in " + bx0 + "," + by0 + " .. " + bx1 + "," + by1 : ""));
    }

    // ---------------------------------------------------------------- text files

    static List<String> lines(File f) throws IOException {
        List<String> l = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new java.io.InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String s;
            while ((s = r.readLine()) != null) {
                l.add(s);
            }
        }
        return l;
    }

    static void write(File f, String s) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(s.getBytes("UTF-8"));
        }
    }

    static String unquote(String q) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i < q.length() - 1; i++) {
            char c = q.charAt(i);
            if (c == '\\' && i + 5 < q.length() && q.charAt(i + 1) == 'u') {
                b.append((char) Integer.parseInt(q.substring(i + 2, i + 6), 16));
                i += 5;
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 32 || c > 126 || c == '"' || c == '\\') {
                b.append(String.format("\\u%04x", (int) c));
            } else {
                b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
