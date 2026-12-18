package local.tt;

import de.esolutions.hmi.widgets.audi.base.eal.EALManager;
import de.esolutions.hmi.widgets.audi.base.eal.IWrappedFont;
import java.util.Vector;

/**
 * tele59: the car's own text widths for the reference sheet's styles (HMI thread, once per sheet
 * plan): each character, each pair of number characters (kerning) and every string the pages showed,
 * to /tmp/tt-ref/metrics.txt. ttovl places its glyphs with these.
 */
final class TeleRefJob implements Runnable {
    private static final String PAIRS = "0123456789-+.%";
    /** Second characters of a pair: the number characters, the degree sign, C, k and the space. */
    private static final String PAIRS2 = "0123456789-+.%°Ck ";
    private final EALManager eal;
    private final int pct;

    TeleRefJob(EALManager eal, int pct) {
        this.eal = eal;
        this.pct = pct;
    }

    public void run() {
        long t0 = System.currentTimeMillis();
        StringBuffer o = new StringBuffer();
        int calls = 0;
        try {
            Vector specs = TeleRef.specs();
            Vector chars = TeleRef.specChars();
            Vector samples = TeleRef.samples();
            o.append("# tele59 text widths (EALManager.getTextWidth), fontPct ").append(pct).append('\n');
            o.append("# style k bold size fs | w code width | kern pair(codes) width-of-pair minus the two\n");
            IWrappedFont[] fonts = new IWrappedFont[specs.size()];
            for (int k = 0; k < specs.size(); k++) {
                int[] e = (int[]) specs.elementAt(k);
                int fs = Math.max(8, e[1] * pct / 100);
                IWrappedFont f = TeleView.font(e[0] != 0 ? 2 : 1, fs);
                fonts[k] = f;
                o.append("style ").append(k).append(' ').append(e[0]).append(' ').append(e[1]).append(' ').append(fs)
                    .append(f == null ? " nofont" : "").append('\n');
                if (f == null) {
                    continue;
                }
                String cs = new StringBuffer((String) chars.elementAt(k)).append(' ').toString();
                for (int j = 0; j < cs.length(); j++) {
                    char c = cs.charAt(j);
                    o.append("w ").append((int) c).append(' ').append(TeleView.textW(eal, String.valueOf(c), f, fs)).append('\n');
                    calls++;
                }
                for (int a = 0; a < PAIRS.length(); a++) {
                    char ca = PAIRS.charAt(a);
                    if (cs.indexOf(ca) < 0) {
                        continue;
                    }
                    int wa = TeleView.textW(eal, String.valueOf(ca), f, fs);
                    for (int b = 0; b < PAIRS2.length(); b++) {
                        char cb = PAIRS2.charAt(b);
                        if (cs.indexOf(cb) < 0) {
                            continue;
                        }
                        int wb = TeleView.textW(eal, String.valueOf(cb), f, fs);
                        int wp = TeleView.textW(eal, new StringBuffer().append(ca).append(cb).toString(), f, fs);
                        calls += 3;
                        if (wp != wa + wb) {
                            o.append("kern ").append((int) ca).append(' ').append((int) cb).append(' ').append(wp - wa - wb)
                                .append('\n');
                        }
                    }
                }
            }
            o.append("# str style width \"text\"\n");
            for (int i = 0; i < samples.size(); i++) {
                String e = (String) samples.elementAt(i);
                int sp = e.indexOf(' ');
                int k = Integer.parseInt(e.substring(0, sp));
                String q = e.substring(sp + 1);
                String s = unquote(q);
                int[] st = (int[]) specs.elementAt(k);
                int fs = Math.max(8, st[1] * pct / 100);
                if (fonts[k] != null) {
                    o.append("str ").append(k).append(' ').append(TeleView.textW(eal, s, fonts[k], fs)).append(' ').append(q)
                        .append('\n');
                    calls++;
                }
            }
        } catch (Throwable t) {
            o.append("# error ").append(String.valueOf(t)).append('\n');
        }
        long ms = System.currentTimeMillis() - t0;
        o.append("# ").append(calls).append(" calls, ").append(ms).append(" ms\n");
        TeleRef.write("metrics.txt", o);
        TeleLog.note(new StringBuffer("tele ref: metrics.txt, ").append(calls).append(" widths in ").append(ms).append(" ms")
            .toString());
    }

    private static String unquote(String q) {
        StringBuffer b = new StringBuffer();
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
}
