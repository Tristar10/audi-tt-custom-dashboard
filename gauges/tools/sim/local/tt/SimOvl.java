package local.tt;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import javax.imageio.ImageIO;

/**
 * PC-only (not in the jar): ttovl's rev strip (native overlay ovl2), made and checked with the
 * simulator (tt-tele-sim, TeleSim's own drawing; the painted strip, as on the car).
 *
 * Writes OUTDIR/ovl-strip.rgba, format TTS4 (big-endian): "TTS4", x0, y0, w, h (int32); the lit
 * picture, the all-red one and the track (premultiplied RGBA, TeleStrip's box, straight from
 * TeleStrip.paint); the number count, then per number k, x, y, w, h, the dark and the light sprite;
 * the table max (int32), then per rpm 0..max: cut (TeleStrip.cutX), white edge x, y, h (int16, h 0 =
 * none); the mark count, then per mark x, y, w, h, RGBA (the shift point's red cut).
 * All frames are made with shadows off, as tele57 draws while ttovl runs.
 * Also OUTDIR/ovl-strip-check.png (the strip now vs the overlay, side by side) and, for the C check,
 * raw 1440x540 RGB frames: base-RPM-MS.rgb (the jar with tele57's ovlStrip switch on) and
 * now-RPM-MS.rgb (the jar alone). The C check: gcc -DPCTEST ttovl.c -o ttovl-pc, then
 * ttovl-pc ovl-strip.rgba base-R-M.rgb R 6400 M out.rgb and compare out.rgb with now-R-M.rgb
 * (2026-12-06: 24 cases incl. every number switch, the shift point, the red cut and flash-off,
 * all within 2 levels).
 *
 * Build against the jar's layout (TeleLayout, TeleIcons, TeleStrip from the build tree) and the
 * simulator's sources, run from the simulator's folder (it loads skins/):
 *   javac --release 8 -d out LAYOUT/TeleLayout.java LAYOUT/TeleIcons.java LAYOUT/TeleStrip.java SIM/sim/local/tt/*.java  *       SIM/src/local/tt/{TeleLink,TeleGlide,TeleUi}.java gauges/tools/sim/local/tt/SimOvl.java
 *   (cd SIM && java -Djava.awt.headless=true -cp out local.tt.SimOvl OUTDIR)
 */
public class SimOvl {
    static Object sim;
    static TeleLayout lay;
    static BufferedImage frame;
    static Method render;

    public static void main(String[] a) throws Exception {
        Constructor<?> c = TeleSim.class.getDeclaredConstructor(boolean.class, int.class, File.class);
        c.setAccessible(true);
        sim = c.newInstance(true, 30, new File("photos"));
        lay = (TeleLayout) get("layout");
        frame = (BufferedImage) get("frame");
        render = TeleSim.class.getDeclaredMethod("render");
        render.setAccessible(true);
        File out = new File(a[0]);

        // the texture: the lit strip (ice to sakura, dark numbers) fully lit; and the all-red one
        // the sim paints its strip pictures once, at the first frame, with that frame's shift point:
        // paint them at the real one (6400) first, or the ice-to-sakura fade lands past the strip's end
        shot(0, 6400, true, true);
        TeleStrip ps = TeleStrip.paint(lay);
        sprites(true);
        sprites(false);
        for (int k = 1; k <= 8; k++) { if (DARK[k] != null) System.out.println("num " + k + " at " + SX[k] + "," + SY[k] + " " + DARK[k].getWidth() + "x" + DARK[k].getHeight() + " light " + (LIGHT[k] != null)); }
        System.out.println("cut3000 " + TeleStrip.cutX(lay, 3000));
        int[] litA = ps.lit;
        // ttovl file: "TTS2", x0, y0, w, h, then the lit picture, then the red one (premultiplied RGBA)
        DataOutputStream d = new DataOutputStream(new FileOutputStream(new File(out, "ovl-strip.rgba")));
        d.writeBytes("TTS4");
        d.writeInt(TeleStrip.X0);
        d.writeInt(TeleStrip.Y0);
        d.writeInt(TeleStrip.W);
        d.writeInt(TeleStrip.H);
        for (int pic = 0; pic < 3; pic++) {
            // straight from the jar's own pictures (what the car draws), not from a rendered frame:
            // a frame's soft edge rows are already blended with the track under them. The third is
            // the track: ttovl paints a sliver of it over the jar's light number beside a dark one.
            int[] src = pic == 0 ? ps.lit : pic == 1 ? ps.litRed : ps.track;
            byte[] b = new byte[TeleStrip.W * TeleStrip.H * 4];
            for (int y = 0; y < TeleStrip.H; y++) {
                for (int x = 0; x < TeleStrip.W; x++) {
                    int p = src[y * TeleStrip.W + x];
                    int al = pic == 2 ? p >>> 24 : litA[y * TeleStrip.W + x] >>> 24;
                    int o = 4 * (y * TeleStrip.W + x);
                    b[o] = (byte) (((p >>> 16) & 0xFF) * al / 255);
                    b[o + 1] = (byte) (((p >>> 8) & 0xFF) * al / 255);
                    b[o + 2] = (byte) ((p & 0xFF) * al / 255);
                    b[o + 3] = (byte) al;
                }
            }
            d.write(b);
        }
        // number sprites: count, then per number k, x, y, w, h, dark and light premultiplied RGBA
        int nn = 0;
        for (int k = 1; k <= 8; k++) {
            if (DARK[k] != null) {
                nn++;
            }
        }
        d.writeInt(nn);
        for (int k = 1; k <= 8; k++) {
            if (DARK[k] == null) {
                continue;
            }
            d.writeInt(k);
            d.writeInt(SX[k]);
            d.writeInt(SY[k]);
            d.writeInt(DARK[k].getWidth());
            d.writeInt(DARK[k].getHeight());
            for (int pic = 0; pic < 2; pic++) {
                BufferedImage im = pic == 0 ? DARK[k] : LIGHT[k];
                for (int y = 0; y < im.getHeight(); y++) {
                    for (int x = 0; x < im.getWidth(); x++) {
                        int p = im.getRGB(x, y);
                        int al = p >>> 24;
                        d.writeByte(((p >>> 16) & 0xFF) * al / 255);
                        d.writeByte(((p >>> 8) & 0xFF) * al / 255);
                        d.writeByte((p & 0xFF) * al / 255);
                        d.writeByte(al);
                    }
                }
            }
        }
        // per-rpm table 0..TABLE_MAX, from the jar's own layout code: the cut (TeleStrip.cutX) and the
        // white edge's box (x, y, h; h 0 = no edge), exactly as TeleLayout draws them
        d.writeInt(TABLE_MAX);
        double[] eo = new double[4];
        for (int rpm = 0; rpm <= TABLE_MAX; rpm++) {
            d.writeShort(TeleStrip.cutX(lay, rpm));
            if (rpm > lay.barFromRpm && rpm < lay.barToRpm) {
                double se = lay.rpmToS(rpm);
                TeleLayout.tp(se, eo);
                double hv = TeleLayout.half(se) / Math.max(0.5, -eo[3]);
                d.writeShort((int) Math.round(eo[0]) - 2);
                d.writeShort((int) Math.round(eo[1] - hv) + 2);
                d.writeShort((int) Math.round(2 * hv) - 4);
            } else {
                d.writeShort(0);
                d.writeShort(0);
                d.writeShort(0);
            }
        }
        // marks TeleLayout draws over the lit strip (before the numbers): the shift point's red cut
        d.writeInt(1);
        d.writeInt(TeleLayout.TP_X[2] - 1);
        d.writeInt(TeleLayout.TP_Y[2] - TeleLayout.HALF_MAX - 4);
        d.writeInt(3);
        d.writeInt(2 * TeleLayout.HALF_MAX + 8);
        d.writeInt(TeleLayout.RED);
        d.close();
        System.out.println("bar " + lay.barFromRpm + ".." + lay.barToRpm + ", cut 6000 " + TeleStrip.cutX(lay, 6000));

        int[] rpms = {3000, 5500, 6200, 6700};
        String[] what = {"3000 rpm", "5500 rpm", "6200 rpm", "6700 rpm (past the shift point, flash-on frame)"};
        int cy0 = 40, ch = 300, cap = 40;
        BufferedImage sheet = new BufferedImage(2 * 1440 + 20, rpms.length * (ch + cap) + 60, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x15181C));
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setColor(Color.WHITE);
        g.setFont(new Font("Segoe UI", Font.BOLD, 30));
        g.drawString("Now (simulator): the Java view draws the strip", 20, 42);
        g.drawString("Overlay (simulator): Java's lit strip hidden, ttovl's picture on top", 1460, 42);
        for (int r = 0; r < rpms.length; r++) {
            int oy = 60 + r * (ch + cap);
            g.setColor(new Color(0xB8C2CC));
            g.setFont(new Font("Segoe UI", Font.PLAIN, 24));
            g.drawString(what[r], 20, oy + 28);
            BufferedImage now = shot(rpms[r], 6400, true, true);
            BufferedImage ov = shot(rpms[r], 6400, false, true);
            boolean over = rpms[r] >= 6400;
            int cut = TeleStrip.cutX(lay, rpms[r]);
            int[] tex = over ? ps.litRed : ps.lit;
            for (int y = 0; y < TeleStrip.H; y++) {
                for (int x = 0; x < TeleStrip.W && TeleStrip.X0 + x < cut; x++) {
                    int al = litA[y * TeleStrip.W + x] >>> 24;
                    if (al == 0) {
                        continue;
                    }
                    int sx = TeleStrip.X0 + x, sy = TeleStrip.Y0 + y;
                    int p = tex[y * TeleStrip.W + x], q = ov.getRGB(sx, sy);
                    ov.setRGB(sx, sy, mix(p, q, al));
                }
            }
            // the white edge (Java's box, under the overlay now, so ttovl draws it)
            double[] o = new double[4];
            TeleLayout.tp(lay.rpmToS(rpms[r]), o);
            double hv = TeleLayout.half(lay.rpmToS(rpms[r])) / Math.max(0.5, -o[3]);
            Graphics2D e = ov.createGraphics();
            e.setColor(Color.WHITE);
            e.fillRect((int) Math.round(o[0]) - 2, (int) Math.round(o[1] - hv) + 2, 3, (int) Math.round(2 * hv) - 4);
            e.setColor(new Color(TeleLayout.RED >>> 8));
            e.fillRect(TeleLayout.TP_X[2] - 1, TeleLayout.TP_Y[2] - TeleLayout.HALF_MAX - 4, 3, 2 * TeleLayout.HALF_MAX + 8);
            e.dispose();
            // numbers as Java switches them: dark once the rpm is past k*1000, else the light one
            // where the lit part reaches into its box
            Graphics2D ng = ov.createGraphics();
            for (int k = 1; k <= 8; k++) {
                if (DARK[k] == null) {
                    continue;
                }
                if (rpms[r] > k * 1000) {
                    ng.drawImage(DARK[k], SX[k], SY[k], null);
                } else if (SX[k] < cut) {
                    // only the part the lit picture covers (the jar's light number shows beside it)
                    ng.setClip(0, 0, cut, 540);
                    ng.drawImage(LIGHT[k], SX[k], SY[k], null);
                    ng.setClip(null);
                }
            }
            ng.dispose();
            g.drawImage(now.getSubimage(0, cy0, 1440, ch), 0, oy + cap, null);
            g.drawImage(ov.getSubimage(0, cy0, 1440, ch), 1460, oy + cap, null);
        }
        g.dispose();
        ImageIO.write(sheet, "png", new File(out, "ovl-strip-check.png"));
        ImageIO.write(shot(5500, 6400, true, true), "png", new File(out, "sim-5500.png"));
        // raw frames for the C check (ttovl -DPCTEST): the jar with tele57's switch on, and as now
        int[][] cases = {{1001, 0}, {1500, 0}, {2001, 0}, {3000, 0}, {3001, 0}, {3990, 0}, {4001, 0}, {5001, 0}, {5500, 0}, {6001, 0}, {6200, 0}, {6399, 0}, {6400, 0}, {6450, 100}, {6700, 0}, {6700, 100}, {6765, 0}, {6772, 0}, {6780, 0}, {6995, 0}, {7001, 0}, {7900, 0}, {7950, 0}, {8000, 0}};
        for (int ci = 0; ci < cases.length; ci++) {
            NOW = cases[ci][1];
            raw(shot(cases[ci][0], 6400, false, true), new File(out, "base-" + cases[ci][0] + "-" + NOW + ".rgb"));
            raw(shot(cases[ci][0], 6400, true, true), new File(out, "now-" + cases[ci][0] + "-" + NOW + ".rgb"));
        }
        NOW = 0;
        System.out.println("done");
    }

    static void raw(BufferedImage im, File f) throws Exception {
        byte[] b = new byte[im.getWidth() * im.getHeight() * 3];
        for (int y = 0, o = 0; y < im.getHeight(); y++) {
            for (int x = 0; x < im.getWidth(); x++, o += 3) {
                int p = im.getRGB(x, y);
                b[o] = (byte) (p >> 16);
                b[o + 1] = (byte) (p >> 8);
                b[o + 2] = (byte) p;
            }
        }
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(b);
        fo.close();
    }

    static final int TABLE_MAX = 9000;
    static long NOW = 0;
    static final BufferedImage[] DARK = new BufferedImage[9];
    static final BufferedImage[] LIGHT = new BufferedImage[9];
    static final int[] SX = new int[9];
    static final int[] SY = new int[9];

    /** A strip number's text slot (or its shadow): a digit 1-8 inside the strip pictures' box. */
    static boolean isNumber(int i) {
        String t = lay.text[i];
        return lay.kind[i] == TeleLayout.TEXT && t != null && t.length() == 1 && t.charAt(0) >= '1' && t.charAt(0) <= '8'
            && lay.x[i] >= TeleStrip.X0 && lay.x[i] < TeleStrip.X0 + TeleStrip.W
            && lay.y[i] >= TeleStrip.Y0 - 10 && lay.y[i] < TeleStrip.Y0 + TeleStrip.H;
    }

    /**
     * The numbers alone on a transparent picture, drawn by the simulator itself (its font, shadow
     * slots included): dark = as on the lit strip (8000 rpm), light = as on the track (0 rpm).
     */
    static void sprites(boolean dark) throws Exception {
        shot(dark ? 8000 : 0, 20000, true, true);
        Method font = TeleSim.class.getDeclaredMethod("font", boolean.class, int.class);
        font.setAccessible(true);
        for (int k = 1; k <= 8; k++) {
            BufferedImage full = new BufferedImage(1440, 540, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = full.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            boolean any = false;
            for (int i = 0; i < lay.count; i++) {
                if (!lay.vis[i] || !isNumber(i) || lay.text[i].charAt(0) - '0' != k) {
                    continue;
                }
                any = true;
                int c = lay.rgba[i];
                java.awt.geom.AffineTransform saved = g.getTransform();
                if (lay.rot[i] != 0) {
                    g.rotate(Math.toRadians(lay.rot[i]), lay.x[i], lay.y[i]);
                }
                g.setColor(new Color((c >>> 24) & 0xFF, (c >>> 16) & 0xFF, (c >>> 8) & 0xFF, c & 0xFF));
                Font f = (Font) font.invoke(sim, lay.bold[i], lay.size[i]);
                g.setFont(f);
                int tw = g.getFontMetrics(f).stringWidth(lay.text[i]);
                int x = lay.x[i];
                if (lay.align[i] == TeleLayout.CENTER) {
                    x -= tw / 2;
                } else if (lay.align[i] == TeleLayout.RIGHT) {
                    x -= tw;
                }
                g.drawString(lay.text[i], x, lay.y[i] + Math.round(0.82f * lay.size[i]));
                g.setTransform(saved);
            }
            g.dispose();
            if (!any) {
                continue;
            }
            int x0 = 1440, y0 = 540, x1 = 0, y1 = 0;
            for (int y = 0; y < 540; y++) {
                for (int x = 0; x < 1440; x++) {
                    if ((full.getRGB(x, y) >>> 24) != 0) {
                        x0 = Math.min(x0, x);
                        y0 = Math.min(y0, y);
                        x1 = Math.max(x1, x);
                        y1 = Math.max(y1, y);
                    }
                }
            }
            if (x1 < x0) {
                continue;
            }
            if (dark) {
                SX[k] = x0;
                SY[k] = y0;
                DARK[k] = full.getSubimage(x0, y0, x1 - x0 + 1, y1 - y0 + 1);
            } else {
                // same box as the dark one (both versions sit at the same place)
                int bx0 = Math.min(x0, SX[k]), by0 = Math.min(y0, SY[k]);
                int bx1 = Math.max(x1, SX[k] + DARK[k].getWidth() - 1), by1 = Math.max(y1, SY[k] + DARK[k].getHeight() - 1);
                BufferedImage dk = new BufferedImage(bx1 - bx0 + 1, by1 - by0 + 1, BufferedImage.TYPE_INT_ARGB);
                dk.getGraphics().drawImage(DARK[k], SX[k] - bx0, SY[k] - by0, null);
                DARK[k] = dk;
                LIGHT[k] = full.getSubimage(bx0, by0, bx1 - bx0 + 1, by1 - by0 + 1);
                SX[k] = bx0;
                SY[k] = by0;
            }
        }
    }

    static int mix(int p, int q, int al) {
        int r = (((p >>> 16) & 0xFF) * al + ((q >>> 16) & 0xFF) * (255 - al)) / 255;
        int g = (((p >>> 8) & 0xFF) * al + ((q >>> 8) & 0xFF) * (255 - al)) / 255;
        int b = ((p & 0xFF) * al + (q & 0xFF) * (255 - al)) / 255;
        return (r << 16) | (g << 8) | b;
    }

    static Object get(String f) throws Exception {
        Field x = TeleSim.class.getDeclaredField(f);
        x.setAccessible(true);
        return x.get(sim);
    }

    static void set(int ch, int v) {
        lay.val[ch] = v * 1000;
        lay.has[ch] = true;
    }

    /** One simulator frame at this rpm (3rd gear); litShown false hides the lit strip slot. */
    static BufferedImage shot(int rpm, int shift, boolean litShown, boolean numbers) throws Exception {
        for (int i = 0; i < TeleLayout.CHANNELS; i++) {
            lay.has[i] = false;
        }
        lay.link = true;
        lay.rateHz = 20;
        lay.now = NOW; // 0: flash-on frame
        lay.paintedStrip = true;
        // tele57 turns the shadows off while ttovl runs (user: no unnecessary work): both sides without
        lay.shadows = false;
        TeleIcons.shadows = false;
        lay.baseShiftRpm = shift;
        int[] gs = {0, 6000, 6300, 6400, 6400, 6400, 6400, 6400, 0, 0};
        for (int k = 0; k < gs.length; k++) {
            lay.gearShift[k] = shift == 6400 ? gs[k] : 0;
        }
        set(TeleLayout.CH_RPM, rpm);
        set(TeleLayout.CH_GEAR, 3);
        set(TeleLayout.CH_SPEED, 60);
        set(TeleLayout.CH_COOLANT, 92);
        set(TeleLayout.CH_OIL, 98);
        set(TeleLayout.CH_IAT, 38);
        set(TeleLayout.CH_DSG, 80);
        set(TeleLayout.CH_CLUTCH, 45);
        set(TeleLayout.CH_PEDAL, 98);
        set(TeleLayout.CH_BOOST, 140);
        set(TeleLayout.CH_HX_TARGET, 86);
        set(TeleLayout.CH_HX_ACTUAL, 86);
        lay.ovlStrip = !litShown; // tele57's own switch: Java leaves out the lit strip, edge and numbers
        lay.build(TeleLayout.VIEW_LARGE, TeleLayout.PAGE_LIVE);
        if (!numbers) {
            for (int i = 0; i < lay.count; i++) {
                if (isNumber(i)) {
                    lay.vis[i] = false;
                }
            }
        }
        render.invoke(sim);
        BufferedImage c = new BufferedImage(frame.getWidth(), frame.getHeight(), BufferedImage.TYPE_INT_RGB);
        c.getGraphics().drawImage(frame, 0, 0, null);
        return c;
    }
}
