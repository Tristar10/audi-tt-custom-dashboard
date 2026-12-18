package local.tt;

import java.io.InterruptedIOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * Head-unit end of the OpenHaldex link (wiki/Telemetry.md, same protocol as gauges/headunit/ttlink.c).
 *
 * Listens on one UDP port in 49153-49162 (the stock firewall passes that range from hotspot clients)
 * while the autocross view is enabled, and closes it when it is not, so ttlink can still be used
 * for link tests. CarPlay's AirPlay receiver binds ports in the same range (with wired CarPlay up,
 * 49160 was taken, tele3), so the receiver takes the first free port from the top (PORTS);
 * OpenHaldex (v1.1.19) sweeps the range with probes until a TTA1 answers and then keeps the port
 * the answer came from. Acks and commands go out of the same socket, so their source port is it.
 * Big-endian datagrams:
 *   TTG1 telemetry: "TTG1" key u32, seq u16, flags u8, count u8, count * (u16 id, s32 value*1000).
 *        Answered with TTA1: "TTA1" seq u16, 0 u16, rx u32, lost u32, uptime ms u32.
 *   TTP1 preset catalog: "TTP1" key u32, version u16, count u8, count * (id u8, mode u8, len u8, name).
 *   TTC1 command: "TTC1" key u32, seq u16, cmd u8, arg u8, version u16. cmd 1 APPLY_PRESET (arg
 *        preset id, version = catalog), 2 SET_MODE (arg 0..10, channel 12 numbering), 3 SET_LOCK
 *        (arg 0..100 %, enters MANUAL = 11); board v1.1.21, OpenHaldex docs/PRESETS.md.
 *   TTR1 reply to a TTC1 command: "TTR1" key u32, seq u16, result u8, active u8, version u16.
 * Two senders (tele33, agreed with the board sessions 2026-11-29/30): OpenHaldex with the key from
 * tele-key (slot 0) and the powertrain board with key + 1 (slot 1, mqbtelemetryreader). Each is acked
 * at its own address and port with its own seq/rx/lost. tele47 (user 2026-12-04): every channel has
 * one owner board (OWNER) and is read only from it, no fallback and no switching between boards: the
 * powertrain board owns its OBD values, OpenHaldex the rest (tele48). Commands (TTC1) go only to slot 0;
 * the powertrain board never gets one.
 *   TTQ1 stats query (any hotspot client, e.g. OpenHaldex for its phone app): "TTQ1" -> one datagram
 *        "TTS1" + JSON text, see stats(). Read-only.
 *
 * Java 1.4 library only (HMI-patching.md): no string +, no generics, no autoboxing.
 */
final class TeleLink implements Runnable {
    /** Tried in this order: top first, away from the ports CarPlay fills from the bottom. */
    static final int[] PORTS = {49162, 49161, 49160, 49159, 49158, 49157, 49156, 49155, 49154, 49153};
    static final int CHANNELS = TeleLayout.CHANNELS;
    /** A channel older than this is shown as no data. */
    static final long STALE_MS = 1500L;
    /** No datagram for this long: the link is down. */
    static final long LINK_MS = 2000L;
    /**
     * The owner board of each channel (0 OpenHaldex, 1 powertrain board), tele48 (2026-12-04): each
     * value from the board that reads it. The powertrain board polls OBD: 8 boost, 13 gear, 30 engine
     * torque, 31 selector, 32 timing, 33 knock. OpenHaldex decodes CAN: everything else, rpm, pedal and
     * the temperatures included (the powertrain board only relayed those from OpenHaldex over
     * ESP-NOW). Oil pressure (18) is not read on this car.
     */
    private static final int[] OWNER = new int[CHANNELS];
    static {
        int[] pt = {8, 13, 30, 31, 32, 33};
        for (int k = 0; k < pt.length; k++) {
            OWNER[pt[k]] = 1;
        }
    }

    private static final Object LOCK = new Object();
    /** Senders: 0 OpenHaldex (key), 1 powertrain board (key + 1). */
    static final int SENDERS = 2;
    private static final int[][] VAL = new int[SENDERS][CHANNELS];
    private static final long[][] AT = new long[SENDERS][CHANNELS];
    private static final int[] CAT_ID = new int[TeleLayout.MAXPRESET];
    private static final int[] CAT_MODE = new int[TeleLayout.MAXPRESET];
    private static final String[] CAT_NAME = new String[TeleLayout.MAXPRESET];

    private static boolean started;
    private static volatile boolean wanted;
    private static int key;
    private static final long[] lastRx = new long[SENDERS];
    private static final int[] lastSeq = {-1, -1};
    private static final long[] rx = new long[SENDERS];
    private static final long[] lost = new long[SENDERS];
    /** Flags byte of each sender's last TTG1 (bit 0: test pattern). */
    private static final int[] lastFlags = new int[SENDERS];
    private static long bad;
    private static int catN;
    private static int catVer = -1;
    private static InetAddress ohAddr;
    /** Last TTG1 sender: commands can go there before a catalog arrived. */
    private static InetAddress tgAddr;
    private static int tgPort;
    static final int CMD_APPLY = 1;
    static final int CMD_MODE = 2;
    static final int CMD_LOCK = 3;
    /** Result of the last TTR1 and its seq, -1 none (TeleUi shows refusals). */
    private static int lastResult = -1;
    private static int lastResultSeq = -1;
    /** Demo values (no OpenHaldex): what the control page last asked for, so the demo confirms it. */
    static volatile boolean demoLink;
    static volatile int demoPreset = 2;
    static volatile int demoMode = 9;
    static volatile int demoLock = 255;
    private static int ohPort;
    private static int cmdSeq;
    private static final int[] rateHz = {-1, -1};
    private static final long[] rateWindow = new long[SENDERS];
    private static final int[] rateCount = new int[SENDERS];
    private static String lastReply = "";
    private static long acks;
    private static long errors;
    private static final String[] lastFrom = {"-", "-"};
    private static final int[] fromPort = new int[SENDERS];
    private static long winRx;
    private static long winAcks;
    private static long winBad;
    private static DatagramSocket sock;
    private static int boundPort;
    private static final long T0 = System.currentTimeMillis();

    // tele53: per-frame receive trace (sh tt.sh tele rxlog S), filled by the receive thread
    private static final int TR_MAX = 8000;
    private static final long[] TR_AT = new long[TR_MAX];
    private static final int[] TR_INFO = new int[TR_MAX]; // slot << 16 | seq
    private static final int[] TR_UP = new int[TR_MAX]; // the board's uptime (ch 60, ms) in the frame
    private static final int[] TR_RPM = new int[TR_MAX]; // rpm in this frame, -1 none
    private static int trN;
    private static long trFrom;
    private static long trUntil;

    /** tele53: start a receive trace of sec seconds (tick thread). */
    static void trace(int sec, long now) {
        synchronized (LOCK) {
            trN = 0;
            trFrom = now;
            trUntil = now + sec * 1000L;
        }
    }

    static boolean tracing(long now) {
        synchronized (LOCK) {
            return trUntil != 0 && now < trUntil;
        }
    }

    /**
     * tele53, tick thread: the finished trace as text (summary first), once; null while it runs or
     * when there is none. Delivery delay = arrival - board send time, minus the smallest of that
     * board in the window: how much later than its best frame each frame came (clocks need not agree).
     */
    static String traceDone(long now) {
        int n;
        long from;
        long[] at;
        int[] info;
        int[] up;
        int[] rpm;
        synchronized (LOCK) {
            if (trUntil == 0 || now < trUntil) {
                return null;
            }
            trUntil = 0;
            n = trN;
            from = trFrom;
            at = new long[n];
            info = new int[n];
            up = new int[n];
            rpm = new int[n];
            System.arraycopy(TR_AT, 0, at, 0, n);
            System.arraycopy(TR_INFO, 0, info, 0, n);
            System.arraycopy(TR_UP, 0, up, 0, n);
            System.arraycopy(TR_RPM, 0, rpm, 0, n);
        }
        long[] minD = { Long.MAX_VALUE, Long.MAX_VALUE };
        for (int i = 0; i < n; i++) {
            int sl = info[i] >>> 16;
            long dd = at[i] - up[i];
            if (sl < 2 && up[i] != 0 && dd < minD[sl]) { // tele54: a board without ch 60 has no delay
                minD[sl] = dd;
            }
        }
        // per board: frames, gap histogram, delivery delay histogram
        int[][] gapH = new int[2][6];
        int[][] delH = new int[2][6];
        int[] cnt = new int[2];
        long[] prevAt = { 0, 0 };
        int[] prevUp = { 0, 0 };
        long[] gapMax = { 0, 0 };
        long[] delMax = { 0, 0 };
        StringBuffer rows = new StringBuffer(n * 48 + 100);
        rows.append("t_ms board seq gap_ms board_gap_ms delay_ms rpm\n");
        for (int i = 0; i < n; i++) {
            int sl = info[i] >>> 16;
            if (sl > 1) {
                continue;
            }
            int seq = info[i] & 0xFFFF;
            cnt[sl]++;
            long gap = prevAt[sl] > 0 ? at[i] - prevAt[sl] : -1;
            boolean hasUp = up[i] != 0;
            int bgap = prevAt[sl] > 0 && hasUp ? up[i] - prevUp[sl] : -1;
            long del = hasUp ? at[i] - up[i] - minD[sl] : -1;
            if (gap >= 0) {
                gapH[sl][bucket(gap)]++;
                if (gap > gapMax[sl]) {
                    gapMax[sl] = gap;
                }
            }
            if (hasUp) {
                delH[sl][bucket(del)]++;
                if (del > delMax[sl]) {
                    delMax[sl] = del;
                }
            }
            prevAt[sl] = at[i];
            prevUp[sl] = up[i];
            rows.append(at[i] - from).append(' ').append(sl == 0 ? "OH" : "PT").append(' ').append(seq).append(' ')
                .append(gap).append(' ').append(hasUp ? Integer.toString(bgap) : "-").append(' ')
                .append(hasUp ? Long.toString(del) : "-").append(' ')
                .append(rpm[i] < 0 ? "-" : Integer.toString((rpm[i] + 500) / 1000)).append('\n');
        }
        StringBuffer b = new StringBuffer(rows.length() + 600);
        b.append("tele rxlog: ").append(n).append(" frames in ").append((now - from) / 1000).append(" s");
        for (int sl = 0; sl < 2; sl++) {
            if (cnt[sl] == 0) {
                continue;
            }
            b.append(sl == 0 ? "; OpenHaldex " : "; powertrain ").append(cnt[sl]).append(" frames, gaps <15/15-25/25-40/40-70/70-120/120+ ms: ");
            hist(b, gapH[sl]);
            b.append(" max ").append(gapMax[sl]).append(", delivery delay over its best: ");
            hist(b, delH[sl]);
            b.append(" max ").append(delMax[sl]);
        }
        b.append('\n').append(rows);
        return b.toString();
    }

    private static int bucket(long ms) {
        return ms < 15 ? 0 : ms < 25 ? 1 : ms < 40 ? 2 : ms < 70 ? 3 : ms < 120 ? 4 : 5;
    }

    private static void hist(StringBuffer b, int[] h) {
        for (int i = 0; i < h.length; i++) {
            if (i > 0) {
                b.append('/');
            }
            b.append(h[i]);
        }
    }

    private TeleLink() {
    }

    /** Once per HMI lifetime. */
    static void start(int k) {
        synchronized (LOCK) {
            if (started) {
                return;
            }
            started = true;
            key = k;
        }
        Thread t = new Thread(new TeleLink(), "tt-tele-rx");
        t.setDaemon(true);
        t.setPriority(Thread.MAX_PRIORITY); // tele52: receive and ack at once, ahead of the busy HMI threads
        t.start();
        TeleShift.start(); // tele53: the shift sound, on each received rpm frame
    }

    /** The port the receiver holds now, 0 when none (bench and log). */
    static int boundPortNow() {
        return sock == null ? 0 : boundPort;
    }

    static boolean boundOpen() {
        return sock != null;
    }

    /** Open the port while the view is enabled; close it otherwise (so ttlink can bind it). */
    static void want(boolean w) {
        wanted = w;
    }

    public void run() {
        byte[] buf = new byte[600];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        for (;;) {
            DatagramSocket s = sock;
            if (!wanted) {
                if (s != null) {
                    s.close();
                    sock = null;
                    TeleLog.note("tele rx closed");
                }
                sleep(500L);
                continue;
            }
            try {
                if (s == null) {
                    s = open(); // all interfaces: the hotspot is uap0, not loopback
                    s.setSoTimeout(500);
                    sock = s;
                    TeleLog.note(new StringBuffer("tele rx listening udp ").append(boundPort).toString());
                }
                p.setLength(buf.length);
                s.receive(p);
                handle(s, buf, p.getLength(), p.getAddress(), p.getPort());
            } catch (InterruptedIOException timeout) {
                // nothing for half a second: the view shows staleness
            } catch (Throwable t) {
                long e;
                synchronized (LOCK) {
                    e = ++errors;
                }
                if (e <= 3 || e % 30 == 0) {
                    TeleLog.note(new StringBuffer("tele rx error #").append(e).append(' ').append(String.valueOf(t))
                        .toString());
                }
                if (s != null) {
                    s.close();
                }
                sock = null;
                sleep(2000L); // e.g. ttlink, or an HMI that has not exited yet, holds the port: bind again
            }
        }
    }

    private static void handle(DatagramSocket s, byte[] b, int n, InetAddress from, int port) throws Exception {
        long now = System.currentTimeMillis();
        if (n >= 12 && magic(b, 'T', 'T', 'G', '1')) {
            long k = rd32(b, 4);
            int sl = k == (key & 0xFFFFFFFFL) ? 0 : k == ((key + 1) & 0xFFFFFFFFL) ? 1 : -1;
            if (sl < 0) {
                bump(true);
                return;
            }
            int seq = rd16(b, 8);
            int flags = b[10] & 0xFF;
            int count = b[11] & 0xFF;
            if (12 + count * 6 > n) {
                bump(false);
                return;
            }
            int joined = -1;
            boolean rpmIn = false; // tele53
            int rpmV = 0;
            long rxN;
            long lostN;
            long gapMs = 0; // tele50
            int seqBefore = -1;
            int upBefore = 0;
            int upAfter = 0;
            synchronized (LOCK) {
                if (lastRx[sl] > 0) {
                    gapMs = now - lastRx[sl];
                    seqBefore = lastSeq[sl];
                    upBefore = VAL[sl][60];
                }
                if (lastSeq[sl] >= 0 && now - lastRx[sl] < 5000L) {
                    int gap = (seq - lastSeq[sl] - 1) & 0xFFFF;
                    if (gap > 0 && gap < 1000) {
                        lost[sl] += gap;
                    }
                }
                if (lastRx[sl] == 0 || now - lastRx[sl] >= LINK_MS) {
                    joined = sl;
                }
                lastSeq[sl] = seq;
                lastRx[sl] = now;
                lastFlags[sl] = flags;
                rx[sl]++;
                winRx++;
                rateCount[sl]++;
                if (now - rateWindow[sl] >= 1000L) {
                    rateHz[sl] = (int) (rateCount[sl] * 1000L / Math.max(1L, now - rateWindow[sl]));
                    rateCount[sl] = 0;
                    rateWindow[sl] = now;
                }
                for (int i = 0; i < count; i++) {
                    int o = 12 + i * 6;
                    int id = rd16(b, o);
                    if (id > 0 && id < CHANNELS) {
                        VAL[sl][id] = (int) rd32(b, o + 2);
                        AT[sl][id] = now;
                        if (id == TeleLayout.CH_RPM && OWNER[id] == sl) {
                            rpmIn = true;
                        }
                    }
                }
                rpmV = VAL[sl][TeleLayout.CH_RPM];
                if (trUntil != 0 && now < trUntil && trN < TR_MAX) {
                    TR_AT[trN] = now;
                    TR_INFO[trN] = (sl << 16) | seq;
                    TR_UP[trN] = VAL[sl][60];
                    TR_RPM[trN] = rpmIn ? rpmV : -1;
                    trN++;
                }
                rxN = rx[sl];
                lostN = lost[sl];
                upAfter = VAL[sl][60];
            }
            if (gapMs >= 500L) {
                // tele50: board uptime (ch 60) on both sides of the gap: its log times line up with ours
                TeleLog.note(new StringBuffer("tele rx gap ").append(gapMs).append(" ms from ")
                    .append(sl == 0 ? "OpenHaldex" : "powertrain").append(", seq ").append(seqBefore).append(" -> ")
                    .append(seq).append(", board up ").append(upBefore / 1000).append('.')
                    .append(pad3(Math.abs(upBefore % 1000))).append(" s -> ").append(upAfter / 1000).append('.')
                    .append(pad3(Math.abs(upAfter % 1000))).append(" s").append(state()).toString());
            }
            if (joined >= 0) {
                TeleLog.note(new StringBuffer("tele sender ").append(joined == 0 ? "OpenHaldex" : "powertrain")
                    .append(" up from ").append(from.getHostAddress()).append(':').append(port).toString());
            }
            byte[] a = new byte[20];
            a[0] = 'T';
            a[1] = 'T';
            a[2] = 'A';
            a[3] = '1';
            wr16(a, 4, seq);
            wr32(a, 8, rxN);
            wr32(a, 12, lostN);
            wr32(a, 16, now - T0);
            s.send(new DatagramPacket(a, a.length, from, port));
            synchronized (LOCK) {
                acks++;
                winAcks++;
                lastFrom[sl] = from.getHostAddress();
                fromPort[sl] = port;
                if (sl == 0) { // commands never go to the powertrain board
                    tgAddr = from;
                    tgPort = port;
                }
            }
            if (rpmIn) {
                TeleOvl.rpm(rpmV); // tele58: straight on to the native overlay, when it runs
                TeleNat.wake(); // tele60: the native view's next frame, now
                TeleShift.rpm(rpmV, now); // tele53: after the ack; only hands the value over
            }
        } else if (n >= 11 && magic(b, 'T', 'T', 'P', '1')) {
            if (rd32(b, 4) != key) {
                bump(true);
                return;
            }
            int ver = rd16(b, 8);
            int cnt = b[10] & 0xFF;
            int o = 11;
            int[] ids = new int[TeleLayout.MAXPRESET];
            int[] modes = new int[TeleLayout.MAXPRESET];
            String[] names = new String[TeleLayout.MAXPRESET];
            if (cnt > TeleLayout.MAXPRESET) {
                bump(false);
                return;
            }
            for (int i = 0; i < cnt; i++) {
                if (o + 3 > n) {
                    bump(false);
                    return;
                }
                int len = b[o + 2] & 0xFF;
                if (len < 1 || len > 16 || o + 3 + len > n) {
                    bump(false);
                    return;
                }
                ids[i] = b[o] & 0xFF;
                modes[i] = b[o + 1] & 0xFF;
                names[i] = new String(b, o + 3, len, "US-ASCII");
                o += 3 + len;
            }
            boolean changed;
            synchronized (LOCK) {
                changed = ver != catVer;
                catVer = ver;
                catN = cnt;
                for (int i = 0; i < cnt; i++) {
                    CAT_ID[i] = ids[i];
                    CAT_MODE[i] = modes[i];
                    CAT_NAME[i] = names[i];
                }
                ohAddr = from;
                ohPort = port;
            }
            if (changed) {
                TeleLog.note(new StringBuffer("tele catalog v=").append(ver).append(' ').append(cnt).append(" presets")
                    .toString());
            }
        } else if (n >= 4 && magic(b, 'T', 'T', 'Q', '1')) {
            byte[] j = stats(now).getBytes("US-ASCII");
            byte[] a = new byte[4 + j.length];
            a[0] = 'T';
            a[1] = 'T';
            a[2] = 'S';
            a[3] = '1';
            System.arraycopy(j, 0, a, 4, j.length);
            s.send(new DatagramPacket(a, a.length, from, port));
        } else if (n >= 14 && magic(b, 'T', 'T', 'R', '1')) {
            StringBuffer r = new StringBuffer("reply cmd ").append(rd16(b, 8)).append(" result ")
                .append(b[10] & 0xFF).append(" active ").append(b[11] & 0xFF);
            synchronized (LOCK) {
                lastReply = r.toString();
                lastResult = b[10] & 0xFF;
                lastResultSeq = rd16(b, 8);
            }
            TeleLog.note(new StringBuffer("tele ").append(lastReply).toString());
        } else {
            bump(false);
        }
    }

    /** Binds the first free port of PORTS; throws the last error when every one is taken. */
    private static DatagramSocket open() throws java.net.SocketException {
        java.net.SocketException last = null;
        for (int i = 0; i < PORTS.length; i++) {
            try {
                DatagramSocket d = new DatagramSocket(PORTS[i]);
                boundPort = PORTS[i];
                return d;
            } catch (java.net.SocketException e) {
                last = e;
            }
        }
        boundPort = 0;
        throw last;
    }

    /** Asks OpenHaldex to apply a preset (TTC1, sent once; channel 22 confirms). */
    static String apply(int presetId) {
        return command(CMD_APPLY, presetId);
    }

    /**
     * Sends one TTC1 (sent once; the stream confirms: channel 22 for a preset, 12 for a mode, 12 = 11
     * and 23 for a lock). Returns a line for the log; the seq is in lastSeq().
     */
    static String command(int cmd, int arg) {
        if (demoLink) {
            if (cmd == CMD_APPLY) {
                demoPreset = arg;
            } else if (cmd == CMD_MODE) {
                demoMode = arg;
                demoLock = 255;
                demoPreset = 255;
            } else if (cmd == CMD_LOCK) {
                demoMode = 11;
                demoLock = arg;
                demoPreset = 255;
            }
            return new StringBuffer("tele command (demo) ").append(cmd).append(' ').append(arg).toString();
        }
        InetAddress to;
        int port;
        int ver;
        int seq;
        synchronized (LOCK) {
            to = ohAddr != null ? ohAddr : tgAddr;
            port = ohAddr != null ? ohPort : tgPort;
            ver = cmd == CMD_APPLY ? catVer : 0;
            seq = cmdSeq = (cmdSeq + 1) & 0xFFFF;
        }
        DatagramSocket s = sock;
        if (to == null || s == null || (cmd == CMD_APPLY && ver < 0)) {
            return "tele command: no link to OpenHaldex yet";
        }
        byte[] c = new byte[14];
        c[0] = 'T';
        c[1] = 'T';
        c[2] = 'C';
        c[3] = '1';
        wr32(c, 4, key);
        wr16(c, 8, seq);
        c[10] = (byte) cmd;
        c[11] = (byte) arg;
        wr16(c, 12, ver);
        try {
            s.send(new DatagramPacket(c, c.length, to, port));
        } catch (Throwable t) {
            return new StringBuffer("tele apply failed ").append(String.valueOf(t)).toString();
        }
        return new StringBuffer("tele command ").append(cmd).append(' ').append(arg).append(" seq ").append(seq).toString();
    }

    static int lastSeq() {
        synchronized (LOCK) {
            return cmdSeq;
        }
    }

    /** The TTR1 result for seq, or -1 when none came (yet). */
    static int resultFor(int seq) {
        synchronized (LOCK) {
            return lastResultSeq == seq ? lastResult : -1;
        }
    }

    private static String pad3(int v) {
        String t = Integer.toString(v);
        return v < 10 ? "00".concat(t) : v < 100 ? "0".concat(t) : t;
    }

    /**
     * tele64, for the log lines: the car's speed and OpenHaldex's Bluetooth (its channel 46: 1 on, 0
     * silent while driving, - not sent). With Bluetooth on its data comes in bunches, about 25 pictures/s.
     */
    static String state() {
        String bt;
        synchronized (LOCK) {
            bt = AT[0][46] == 0L ? "-" : VAL[0][46] == 0 ? "0" : "1";
        }
        return ", speed ".concat(TeleVehicle.speed()).concat(", bt ").concat(bt);
    }

    /** tele49: when the owner board's latest sample of a channel arrived (0 never). */
    static long rxAt(int ch) {
        synchronized (LOCK) {
            return ch > 0 && ch < CHANNELS ? AT[OWNER[ch]][ch] : 0L;
        }
    }

    /** Copies the latest state into the layout's inputs. */
    static void snapshot(TeleLayout t, long now) {
        synchronized (LOCK) {
            boolean up0 = up(0, now);
            boolean up1 = up(1, now);
            t.link = up0 || up1;
            // flags bit 0: that board's test pattern (OpenHaldex v1.1.22), set on every packet of it
            t.testData = (up0 && (lastFlags[0] & 1) != 0) || (up1 && (lastFlags[1] & 1) != 0);
            for (int i = 0; i < CHANNELS; i++) {
                // tele47: per channel only its owner board (no fallback, no switching)
                int sl = OWNER[i];
                t.val[i] = VAL[sl][i];
                t.has[i] = fresh(sl, i, now);
            }
            t.catN = catN;
            for (int i = 0; i < catN; i++) {
                t.catId[i] = CAT_ID[i];
                t.catMode[i] = CAT_MODE[i];
                t.catName[i] = CAT_NAME[i];
            }
            t.rateHz = up0 ? rateHz[0] : up1 ? rateHz[1] : -1;
        }
    }

    private static boolean up(int sl, long now) {
        return lastRx[sl] != 0 && now - lastRx[sl] < LINK_MS;
    }

    private static boolean fresh(int sl, int ch, long now) {
        return AT[sl][ch] != 0 && now - AT[sl][ch] < STALE_MS;
    }

    /**
     * TTQ1 answer (for the OpenHaldex phone app), one line of JSON:
     * {"v":1,"up":uptime ms,"port":bound port,"bad":wrong datagrams,
     *  "senders":[{"slot":0,"key":k,"ip":"a.b.c.d","port":p,"rx":n,"lost":n,"seq":n,"age":ms,"hz":n,"flags":n},..],
     *  "ch":[[id,slot,value*1000,age ms],..]}
     * Senders never seen are left out; channels only while younger than 10 s.
     */
    static String stats(long now) {
        StringBuffer j = new StringBuffer(900);
        synchronized (LOCK) {
            j.append("{\"v\":1,\"up\":").append(now - T0).append(",\"port\":").append(sock == null ? 0 : boundPort)
                .append(",\"bad\":").append(bad).append(",\"senders\":[");
            boolean first = true;
            for (int sl = 0; sl < SENDERS; sl++) {
                if (lastRx[sl] == 0) {
                    continue;
                }
                if (!first) {
                    j.append(',');
                }
                first = false;
                j.append("{\"slot\":").append(sl).append(",\"key\":").append((key + sl) & 0xFFFFFFFFL)
                    .append(",\"ip\":\"").append(lastFrom[sl]).append("\",\"port\":").append(fromPort[sl])
                    .append(",\"rx\":").append(rx[sl]).append(",\"lost\":").append(lost[sl])
                    .append(",\"seq\":").append(lastSeq[sl]).append(",\"age\":").append(now - lastRx[sl])
                    .append(",\"hz\":").append(up(sl, now) ? rateHz[sl] : 0).append(",\"flags\":")
                    .append(lastFlags[sl]).append('}');
            }
            j.append("],\"ch\":[");
            first = true;
            for (int sl = 0; sl < SENDERS; sl++) {
                for (int i = 1; i < CHANNELS; i++) {
                    if (AT[sl][i] == 0 || now - AT[sl][i] >= 10000L) {
                        continue;
                    }
                    if (!first) {
                        j.append(',');
                    }
                    first = false;
                    j.append('[').append(i).append(',').append(sl).append(',').append(VAL[sl][i]).append(',')
                        .append(now - AT[sl][i]).append(']');
                }
            }
            j.append("]}");
        }
        return j.toString();
    }

    /** Fake values for a parked test without OpenHaldex: slow sweeps on every channel. */
    /** tele54: sh tt.sh tele demo sweep: 1st-gear pulls through the shift point, every 5 s. */
    static volatile boolean demoSweep;

    /** tele54 demo sweep rpm: 1500 idle, up at 5000 rpm/s to the limiter, 1 s there, down, again. */
    static int sweepRpm(long now) {
        long c = now % 5000L;
        if (c < 1200L) {
            return 1500;
        }
        c -= 1200L;
        if (c < 1080L) {
            return (int) (1500L + c * 5L);
        }
        c -= 1080L;
        if (c < 1000L) {
            return 6800 + (int) (c % 100L) * 3 / 2;
        }
        c -= 1000L;
        if (c < 600L) {
            return (int) (6900L - c * 9L);
        }
        return 1500;
    }

    static void demo(TeleLayout t, long now) {
        double s = (Math.sin(now / 1400.0) + 1.0) / 2.0;
        double f = (Math.sin(now / 900.0) + 1.0) / 2.0;
        t.link = true;
        t.rateHz = 20;
        boolean sw = demoSweep;
        put(t, TeleLayout.CH_RPM, sw ? sweepRpm(now) : 900 + 6200 * s);
        put(t, TeleLayout.CH_GEAR, sw ? 1 : 2 + (int) (s * 3.99));
        put(t, TeleLayout.CH_PEDAL, 100 * s);
        put(t, TeleLayout.CH_BRAKE, 60 * (1 - f) * (1 - s));
        put(t, TeleLayout.CH_BOOST, -60 + 200 * s);
        put(t, TeleLayout.CH_HX_TARGET, 100 * f);
        put(t, TeleLayout.CH_HX_ACTUAL, 100 * Math.max(0.0, f - 0.1));
        put(t, TeleLayout.CH_COOLANT, 92);
        put(t, TeleLayout.CH_OIL, 100 + 35 * s);
        put(t, TeleLayout.CH_IAT, 38);
        put(t, TeleLayout.CH_DSG, 80);
        put(t, TeleLayout.CH_CLUTCH, 45 + 50 * f);
        put(t, TeleLayout.CH_STEER, 180 * Math.sin(now / 2300.0));
        put(t, TeleLayout.CH_PRESET, demoPreset);
        put(t, TeleLayout.CH_MODE, demoMode);
        put(t, TeleLayout.CH_LOCK_SET, demoLock);
        String[] names = {"Street", "Autocross", "Launch", "Wet", "FWD"};
        int[] modes = {0, 9, 2, 9, 1};
        t.catN = names.length;
        for (int i = 0; i < names.length; i++) {
            t.catId[i] = i + 1;
            t.catName[i] = names[i];
            t.catMode[i] = modes[i];
        }
    }

    private static void put(TeleLayout t, int ch, double v) {
        t.val[ch] = (int) Math.round(v * 1000.0);
        t.has[ch] = true;
    }

    static String info() {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            return new StringBuffer("rx=").append(rx[0]).append(" lost=").append(lost[0]).append(" bad=").append(bad)
                .append(" rate=").append(rateHz[0]).append("Hz lastRx=")
                .append(lastRx[0] == 0 ? -1 : now - lastRx[0]).append("ms pt rx=").append(rx[1]).append(" lost=")
                .append(lost[1]).append(" rate=").append(rateHz[1]).append("Hz lastRx=")
                .append(lastRx[1] == 0 ? -1 : now - lastRx[1]).append("ms catalog=").append(catN).append(" v=")
                .append(catVer).append(" port=").append(sock == null ? 0 : boundPort).append(' ')
                .append(lastReply).toString();
        }
    }

    private static void bump(boolean keyWrong) {
        synchronized (LOCK) {
            bad++;
            winBad++;
        }
    }

    /** One line for the 10 s stats: port state and what arrived since the last call. */
    static String rxStats() {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            String r = new StringBuffer("rx port ").append(sock == null ? (wanted ? "binding" : "closed")
                : String.valueOf(boundPort))
                .append(", 10 s: rx ").append(winRx).append(" acks ").append(winAcks).append(" bad ").append(winBad)
                .append(", OpenHaldex ").append(lastFrom[0]).append(" last ")
                .append(lastRx[0] == 0 ? -1 : (now - lastRx[0]) / 1000).append(" s ago, powertrain ").append(lastFrom[1])
                .append(" last ").append(lastRx[1] == 0 ? -1 : (now - lastRx[1]) / 1000).append(" s ago, bind errors ").append(errors)
                .append(", catalog ").append(catN).toString();
            winRx = 0;
            winAcks = 0;
            winBad = 0;
            return r;
        }
    }

    private static boolean magic(byte[] b, char a, char c, char d, char e) {
        return b[0] == a && b[1] == c && b[2] == d && b[3] == e;
    }

    private static int rd16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    private static long rd32(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static void wr16(byte[] b, int o, int v) {
        b[o] = (byte) (v >> 8);
        b[o + 1] = (byte) v;
    }

    private static void wr32(byte[] b, int o, long v) {
        b[o] = (byte) (v >> 24);
        b[o + 1] = (byte) (v >> 16);
        b[o + 2] = (byte) (v >> 8);
        b[o + 3] = (byte) v;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
