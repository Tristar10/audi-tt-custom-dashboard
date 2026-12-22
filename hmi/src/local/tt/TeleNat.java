package local.tt;

import java.io.File;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * tele60: the finished slot list for ttvlive, the program that draws the whole view natively on
 * layer 61 (option B).
 *
 * While ttvlive runs (its switch file /tmp/tt-ovl-view is fresh; it holds "under", "over" or "hold"), the
 * tick sends each new layout here instead of to the HMI, Layers puts 61 in the cockpit's map lists
 * (and leaves the stock map out), and once that is done this view hides its own nodes. When ttvlive
 * stops, or dies and the file goes stale, the jar draws its own view again and Layers puts the lists back.
 *
 * Datagrams to 127.0.0.1:PORT, big-endian: "TTF1", seq (int), part, parts (byte), length (short),
 * payload part; parts 0 = the view is off. The payload is described in ttvlive.c. A frame with the
 * same content as the last is sent again only every 500 ms (ttvlive blanks after 2.5 s of silence).
 *
 * Java 1.4 class library.
 */
final class TeleNat {
    static final int PORT = 49172;
    static final int OFF = 0;
    /** 61 under the HMI layer (its pop-ups stay visible), or over it. */
    static final int UNDER = 1;
    static final int OVER = 2;
    /** As UNDER, but the display manager stays in our own list 905 (the HMI's own lists untouched by a switch). */
    static final int HOLD = 3;

    private static final File FILE = new File("/tmp/tt-ovl-view");
    private static final int PART = 1400;

    /** What ttvlive asks for (its file), read once a second on the tick thread. */
    private static volatile int asked;
    /** Layers: the lists that are in place now. */
    private static volatile int placed;
    /** When frames started to go out without a break; 0 = not sending. */
    private static volatile long since;

    private static DatagramSocket sock;
    private static InetAddress local;
    private static int fails;
    private static int seq;
    private static byte[] buf = new byte[16384];
    private static byte[] old = new byte[16384];
    private static int oldLen = -1;
    private static int len;
    private static long sentAt;
    private static long offAt;
    private static final byte[] PKT = new byte[12 + PART];

    private static final Object WAKE = new Object();
    private static boolean woken;
    /** When the picture last changed. */
    private static long changedAt;
    private static long statAt;
    private static int statSent;
    private static int statTicks;
    private static long statMs;

    private TeleNat() {
    }

    /** Tick thread, once a second. */
    static void poll() {
        long at = FILE.lastModified();
        long age = System.currentTimeMillis() - at;
        int a = OFF;
        if (at > 0 && age > -4000L && age < 4000L) {
            a = asked != OFF ? asked : UNDER;
            String l = TeleRef.readLine(FILE);
            if (l != null && l.length() > 0) {
                a = l.startsWith("over") ? OVER : l.startsWith("hold") ? HOLD : UNDER;
            }
        }
        if (a != asked) {
            asked = a;
            TeleLog.note(a == OFF ? "tele nat: ttvlive is gone, this view draws itself again"
                : a == OVER ? "tele nat: ttvlive runs, over the HMI layer" : a == HOLD
                    ? "tele nat: ttvlive runs, under the HMI layer, list 905 held" : "tele nat: ttvlive runs, under the HMI layer");
        }
        if (a == OFF) {
            since = 0L;
            oldLen = -1;
        }
    }

    static boolean running() {
        return asked != OFF;
    }

    /** Tick thread: something on the view changed in the last half second. */
    static boolean moving() {
        long d = System.currentTimeMillis() - changedAt;
        return d >= 0L && d < 500L;
    }

    static boolean over() {
        return asked == OVER;
    }

    /** Layers: the lists wanted now. They wait until the first frames are over there. */
    static int wanted() {
        long s = since;
        return asked != OFF && TeleView.isOn() && s != 0L && System.currentTimeMillis() - s > 400L ? asked : OFF;
    }

    static void placed(int lists) {
        placed = lists;
    }

    /** True while ttvlive's picture is on screen in place of this view's nodes. */
    static boolean shows() {
        return asked != OFF && placed == asked;
    }

    // ---------------------------------------------------------------- the tick's pace

    /** Receive thread: a new rpm is in, build the next frame now. */
    static void wake() {
        if (asked == OFF) {
            return;
        }
        synchronized (WAKE) {
            woken = true;
            WAKE.notify();
        }
    }

    /** Tick thread: waits ms, or until a new rpm, but at least 8 ms. */
    static void pause(long ms) {
        try {
            Thread.sleep(8L);
            synchronized (WAKE) {
                if (!woken && ms > 8L) {
                    WAKE.wait(ms - 8L);
                }
                woken = false;
            }
        } catch (InterruptedException ignored) {
        }
    }

    // ---------------------------------------------------------------- sending

    /** Tick thread: the layout as it would be drawn. rxAt: when the board's rpm in it arrived (0: demo). */
    static void frame(TeleLayout t, int view, int theme, int fontPct, long rxAt, long now) {
        if (asked == OFF) {
            return;
        }
        encode(t, view, theme, fontPct, rxAt);
        boolean same = len == oldLen;
        for (int i = 4; same && i < len; i++) {
            same = buf[i] == old[i];
        }
        statTicks++;
        if (!same) {
            changedAt = now;
        }
        if (!same || now - sentAt >= 500L || now < sentAt) {
            send();
            sentAt = now;
            byte[] b = old;
            old = buf;
            oldLen = len;
            buf = b.length >= old.length ? b : new byte[old.length];
            statSent++;
            if (since == 0L) {
                since = now;
            }
        }
        offAt = 0L;
        statMs += System.currentTimeMillis() - now;
        if (now - statAt >= 10000L || now < statAt) {
            if (statAt != 0L && statTicks > 0) {
                TeleLog.note(new StringBuffer("tele nat: ").append(statSent).append(" frames sent of ").append(statTicks)
                    .append(" ticks in ").append(now - statAt).append(" ms, ").append(oldLen).append(" bytes, tick to sent avg ")
                    .append(statMs / statTicks).append(" ms, own view ").append(shows() ? "hidden" : "drawn").append(TeleLink.state()).toString());
            }
            statAt = now;
            statSent = 0;
            statTicks = 0;
            statMs = 0L;
        }
    }

    /** Tick thread: the view is not on screen. */
    static void off(long now) {
        oldLen = -1;
        if (asked == OFF || (offAt != 0L && now - offAt < 1000L && now >= offAt)) {
            return;
        }
        offAt = now;
        len = 0;
        packet(0, 0, 0, 0);
    }

    static byte[] payload(TeleLayout t, int view, int theme, int fontPct, long rxAt) {
        encode(t, view, theme, fontPct, rxAt);
        byte[] b = new byte[len];
        System.arraycopy(buf, 0, b, 0, len);
        return b;
    }

    private static void encode(TeleLayout t, int view, int theme, int fontPct, long rxAt) {
        len = 0;
        room(16);
        i32((int) rxAt);
        buf[len++] = (byte) view;
        buf[len++] = (byte) theme;
        buf[len++] = (byte) fontPct;
        buf[len++] = (byte) TeleStart.order(); // tele65: start animation and moving background
        int at = len;
        len += 2;
        int n = 0;
        for (int i = 0; i < t.count; i++) {
            int k = t.kind[i];
            if (!t.vis[i] || (k == TeleLayout.BOX && (t.w[i] <= 0 || t.h[i] <= 0)) || (k == TeleLayout.TEXT && t.text[i] == null)) {
                continue;
            }
            room(160);
            float r = t.rot[i];
            buf[len++] = (byte) (k | (t.bold[i] ? 8 : 0) | (t.align[i] << 4) | (r != 0f ? 64 : 0));
            i16(t.x[i]);
            i16(t.y[i]);
            i16(t.w[i]);
            i16(t.h[i]);
            i32(t.rgba[i]);
            i16(t.size[i]);
            if (r != 0f) {
                i32(Float.floatToIntBits(r));
            }
            if (k == TeleLayout.TEXT) {
                String s = t.text[i];
                int m = Math.min(64, s.length());
                buf[len++] = (byte) m;
                for (int j = 0; j < m; j++) {
                    i16(s.charAt(j));
                }
            } else if (k == TeleLayout.QUAD) {
                for (int j = 0; j < 4; j++) {
                    i16(t.qx[4 * i + j]);
                    i16(t.qy[4 * i + j]);
                }
            }
            n++;
        }
        buf[at] = (byte) (n >> 8);
        buf[at + 1] = (byte) n;
        // tele65: the last byte, rpm / 100 (the background runs faster with it)
        room(1);
        buf[len++] = (byte) (t.link && t.has[TeleLayout.CH_RPM] ? Math.max(0, Math.min(255, t.val[TeleLayout.CH_RPM] / 100000)) : 0);
    }

    private static void room(int more) {
        if (len + more > buf.length) {
            byte[] b = new byte[buf.length * 2];
            System.arraycopy(buf, 0, b, 0, len);
            buf = b;
        }
    }

    private static void i16(int v) {
        buf[len++] = (byte) (v >> 8);
        buf[len++] = (byte) v;
    }

    private static void i32(int v) {
        i16(v >> 16);
        i16(v);
    }

    private static void send() {
        int parts = (len + PART - 1) / PART;
        seq++;
        for (int p = 0; p < parts; p++) {
            int o = p * PART;
            if (!packet(p, parts, o, Math.min(PART, len - o))) {
                return;
            }
        }
    }

    private static boolean packet(int part, int parts, int from, int n) {
        try {
            if (sock == null) {
                if (fails > 20) {
                    return false;
                }
                local = InetAddress.getByName("127.0.0.1");
                sock = new DatagramSocket();
            }
            PKT[0] = 'T';
            PKT[1] = 'T';
            PKT[2] = 'F';
            PKT[3] = '1';
            PKT[4] = (byte) (seq >> 24);
            PKT[5] = (byte) (seq >> 16);
            PKT[6] = (byte) (seq >> 8);
            PKT[7] = (byte) seq;
            PKT[8] = (byte) part;
            PKT[9] = (byte) parts;
            PKT[10] = (byte) (n >> 8);
            PKT[11] = (byte) n;
            System.arraycopy(buf, from, PKT, 12, n);
            sock.send(new DatagramPacket(PKT, 12 + n, local, PORT));
            return true;
        } catch (Throwable t) {
            // nobody listening is fine (UDP); a broken socket is made again, a few times at most
            if (fails++ < 3) {
                TeleLog.note(new StringBuffer("tele nat send: ").append(String.valueOf(t)).toString());
            }
            try {
                if (sock != null) {
                    sock.close();
                }
            } catch (Throwable ignored) {
            }
            sock = null;
            return false;
        }
    }
}
