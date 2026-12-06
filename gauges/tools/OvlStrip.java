import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;

import javax.imageio.ImageIO;

import local.tt.TeleLayout;
import local.tt.TeleLayoutHalf;

/**
 * PC-only (not in the jar). The native overlay's rev strip (ttovl step 2): exports our approved
 * Classic strip, fully lit, as one picture for ttovl, and renders a check sheet: the Java strip as
 * it is now next to the overlay's version (Java's fill hidden, ttovl's picture tinted to the strip's
 * colour and cut square to the strip at the rpm, as ttovl draws it).
 *
 *   javac --release 8 -d out hmi/src/local/tt/*.java gauges/tools/TelePreview.java gauges/tools/OvlStrip.java
 *   java -cp out OvlStrip OUTDIR
 *
 * Writes OUTDIR/ovl-strip.rgba (header "TTS1", then x0, y0, w, h as big-endian int32, then w*h
 * premultiplied RGBA bytes, row by row) and OUTDIR/ovl-strip-check.png.
 *
 * The picture is the lit strip in the ice colour (shift point set out of reach, so no warm step
 * and no red), at 8000 rpm (whole strip lit, no white edge), kept only inside the strip's outline.
 * The dark numbers and ticks of the lit strip are in it; ttovl multiplies it by colour / ICE.
 */
public class OvlStrip {
    static Method draw;

    public static void main(String[] a) throws Exception {
        draw = TelePreview.class.getDeclaredMethod("draw", Graphics2D.class, TeleLayout.class, int.class, int.class);
        draw.setAccessible(true);
        File dir = new File(a[0]);

        // the outline: the band between the edges, sampled every px, 1.5 px margin for the soft edge
        Shape band = band(1.5);
        java.awt.Rectangle bb = band.getBounds();
        int x0 = bb.x, y0 = bb.y, w = bb.width, h = bb.height;

        BufferedImage lit = render(8000, 20000);
        int[] px = new int[w * h];
        byte[] out = new byte[w * h * 4];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = band.contains(x0 + x + 0.5, y0 + y + 0.5) ? lit.getRGB(x0 + x, y0 + y) : 0;
                px[y * w + x] = c;
                int al = c >>> 24;
                int o = 4 * (y * w + x);
                out[o] = (byte) (((c >>> 16) & 0xFF) * al / 255);
                out[o + 1] = (byte) (((c >>> 8) & 0xFF) * al / 255);
                out[o + 2] = (byte) ((c & 0xFF) * al / 255);
                out[o + 3] = (byte) al;
            }
        }
        DataOutputStream d = new DataOutputStream(new FileOutputStream(new File(dir, "ovl-strip.rgba")));
        d.writeBytes("TTS1");
        d.writeInt(x0);
        d.writeInt(y0);
        d.writeInt(w);
        d.writeInt(h);
        d.write(out);
        d.close();
        System.out.println("ovl-strip.rgba: " + x0 + "," + y0 + " " + w + "x" + h);

        // check sheet: rows at a few rpm; left Java now, right the overlay version
        int[] rpms = {4200, 5700, 6250, 6600};
        String[] what = {"4200 rpm", "5700 rpm (warming)", "6250 rpm (warm, last step)", "6600 rpm (past the shift point, red; flash-on frame)"};
        int cy0 = 90, ch = 230, cap = 40;
        BufferedImage sheet = new BufferedImage(2 * 1440 + 20, rpms.length * (ch + cap) + 60, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x15181C));
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setColor(Color.WHITE);
        g.setFont(new Font("Segoe UI", Font.BOLD, 30));
        g.drawString("Now: the Java view draws the strip", 20, 42);
        g.drawString("Overlay: ttovl draws the lit part on top (Java's fill hidden)", 1460, 42);
        BufferedImage idle = render(0, 6400);
        for (int r = 0; r < rpms.length; r++) {
            int oy = 60 + r * (ch + cap);
            g.setColor(new Color(0xB8C2CC));
            g.setFont(new Font("Segoe UI", Font.PLAIN, 24));
            g.drawString(what[r], 20, oy + 28);
            BufferedImage now = render(rpms[r], 6400);
            BufferedImage ov = overlay(now, idle, px, x0, y0, w, h, band, rpms[r], 6400);
            g.drawImage(now.getSubimage(0, cy0, 1440, ch), 0, oy + cap, null);
            g.drawImage(ov.getSubimage(0, cy0, 1440, ch), 1460, oy + cap, null);
        }
        g.dispose();
        ImageIO.write(sheet, "png", new File(dir, "ovl-strip-check.png"));
        System.out.println("ovl-strip-check.png");
    }

    /** The Java view at this rpm (3rd gear), on black. */
    static BufferedImage render(int rpm, int shift) throws Exception {
        TeleLayout t = new TeleLayout();
        t.link = true;
        t.rateHz = 20;
        t.now = 0; // flash-on frame
        for (int k = 0; k < t.gearShift.length; k++) {
            t.gearShift[k] = shift == 6400 ? t.gearShift[k] : 0;
        }
        t.baseShiftRpm = shift;
        set(t, TeleLayout.CH_RPM, rpm);
        set(t, TeleLayout.CH_GEAR, 3);
        set(t, TeleLayout.CH_SPEED, 60);
        set(t, TeleLayout.CH_COOLANT, 92);
        set(t, TeleLayout.CH_OIL, 98);
        BufferedImage im = new BufferedImage(1440, 540, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        if (shift == 6400) {
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, 1440, 540);
        }
        draw.invoke(null, g, t, TeleLayout.VIEW_LARGE, TeleLayout.PAGE_LIVE);
        g.dispose();
        return im;
    }

    static void set(TeleLayout t, int ch, double v) {
        t.val[ch] = (int) Math.round(v * 1000);
        t.has[ch] = true;
    }

    /**
     * What the car would show: Java at this rpm with its strip fill hidden (the idle strip's band),
     * and ttovl's drawing on top: the picture times colour/ICE, kept where it lies before the square
     * cut at s(rpm), and the 3 px white edge; nothing at a flash-off frame.
     */
    static BufferedImage overlay(BufferedImage now, BufferedImage idle, int[] px, int x0, int y0, int w, int h,
                                 Shape band, int rpm, int shift) {
        BufferedImage o = new BufferedImage(1440, 540, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = o.createGraphics();
        g.drawImage(now, 0, 0, null);
        g.setClip(band);
        g.drawImage(idle, 0, 0, null);
        g.dispose();
        TeleLayout t = new TeleLayout();
        double sc = TeleLayoutHalf.rpmToS(t, Math.max(0, Math.min(8000, rpm)));
        double[] c = new double[4];
        tp(sc, c);
        double ux = -c[3], uy = c[2]; // tangent (normal turned back)
        int col = rpm >= shift ? TeleLayout.RED : colourAt(rpm, shift);
        float tr = ((col >>> 24) & 0xFF) / (float) 0xE4, tg = ((col >>> 16) & 0xFF) / (float) 0xF3, tb = ((col >>> 8) & 0xFF) / (float) 0xFF;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                int al = p >>> 24;
                if (al == 0) {
                    continue;
                }
                double fx = x0 + x + 0.5 - c[0], fy = y0 + y + 0.5 - c[1];
                double dd = fx * ux + fy * uy; // ttovl's fragment shader: keep where dd < 0, 1 px soft
                float cov = (float) Math.max(0, Math.min(1, 0.5 - dd));
                if (cov <= 0) {
                    continue;
                }
                float a = al / 255f * cov;
                int bg = o.getRGB(x0 + x, y0 + y);
                int r = blend((p >>> 16) & 0xFF, tr, (bg >>> 16) & 0xFF, a);
                int gg = blend((p >>> 8) & 0xFF, tg, (bg >>> 8) & 0xFF, a);
                int b = blend(p & 0xFF, tb, bg & 0xFF, a);
                o.setRGB(x0 + x, y0 + y, (r << 16) | (gg << 8) | b);
            }
        }
        // the white edge (Java's box: vertical, 3 px, inside the strip)
        if (rpm > 0 && rpm < 8000) {
            double hv = TeleLayoutHalf.half(sc) / Math.max(0.5, -c[3]);
            Graphics2D e = o.createGraphics();
            e.setColor(new Color(0xFF, 0xFF, 0xFF));
            e.fillRect((int) Math.round(c[0]) - 2, (int) Math.round(c[1] - hv) + 2, 3, (int) Math.round(2 * hv) - 4);
            e.dispose();
        }
        return o;
    }

    static int blend(int v, float tint, int bg, float a) {
        return Math.max(0, Math.min(255, Math.round(Math.min(255f, v * tint) * a + bg * (1 - a))));
    }

    /** TeleLayout.stripColourAt: ice to sakura in four steps from 5000 rpm to the shift point. */
    static int colourAt(int rpm, int shift) {
        if (rpm <= 5000) {
            return TeleLayout.ICE;
        }
        int span = Math.max(1, shift - 5000);
        int step = Math.min(3, (rpm - 5000) * 4 / span);
        return TeleLayoutHalf.mix(TeleLayout.ICE, TeleLayout.SAKURA, step / 3f);
    }

    static void tp(double s, double[] o) {
        TeleLayoutHalf.tp(s, o);
    }

    /** The strip's outline grown by m px. */
    static Shape band(double m) {
        double len = TeleLayoutHalf.tpLen();
        Path2D.Double p = new Path2D.Double();
        double[] o = new double[4];
        int n = (int) Math.ceil(len);
        for (int i = 0; i <= n; i++) {
            double s = Math.min(len, i);
            tp(s, o);
            double hf = TeleLayoutHalf.half(s) + m;
            if (i == 0) {
                p.moveTo(o[0] + o[2] * hf, o[1] + o[3] * hf);
            } else {
                p.lineTo(o[0] + o[2] * hf, o[1] + o[3] * hf);
            }
        }
        for (int i = n; i >= 0; i--) {
            double s = Math.min(len, i);
            tp(s, o);
            double hf = TeleLayoutHalf.half(s) + m;
            p.lineTo(o[0] - o[2] * hf, o[1] - o[3] * hf);
        }
        p.closePath();
        Area a = new Area(p);
        a.add(new Area(new BasicStroke((float) (2 * m)).createStrokedShape(p)));
        return a;
    }
}
