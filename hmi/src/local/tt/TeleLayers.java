package local.tt;

import java.io.InputStream;

/**
 * The cockpit's layer lists for the native dashboard view (ttvlive, displayable 61), without the
 * CarPlay parts of the old Layers class. Stock lists (DisplayManagerMIB2High.defineContextsForG24):
 * map 10 = {16 HMI, 19 stock map}, map + banner 89 = {20 banner, 16, 19}.
 *
 * While ttvlive shows (TeleNat.wanted), 61 takes the stock map's place: 10 = {16 61} (HMI on top;
 * OVER: {61 16}), 89 = {20 + the same}. When it ends, the stock lists come back. A changed list
 * counts from the next switch into its context, so with the map on screen we go through our own
 * list 905 and back. The lists live in the display manager's memory only (dmdt dc); nothing is
 * written to flash. The first pass sets the lists once whatever is wanted (they may be left over
 * from an earlier HMI run).
 *
 * The same thread ticks TeleMap (stock map hidden under ttvlive) and TeleAuto (ttvlive started
 * when /mnt/app/root/tt/tele-fast exists). Java 1.4 class library.
 */
public final class TeleLayers implements Runnable {
    private static final String DMDT = "/eso/bin/apps/dmdt";
    static final String[] ENV = {
        "LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib",
        "IPL_CONFIG_DIR=/etc/eso/production",
    };
    private static final Object LOCK = new Object();
    private static boolean started;
    /** False until the first apply. */
    private static boolean known;
    /** The native view's lists in place (TeleNat.OFF, UNDER, OVER, HOLD). */
    private static int nat;
    private static long natLeft;
    private static long retryAt;
    private static int fails;

    private TeleLayers() {
    }

    /** TeleBoot.skin (MMI start): starts the thread once. */
    static void start() {
        synchronized (LOCK) {
            if (started) {
                return;
            }
            started = true;
        }
        try {
            Thread t = new Thread(new TeleLayers(), "ttDashLayers");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("layers: thread failed ").append(String.valueOf(t)).toString());
        }
    }

    public void run() {
        try {
            Thread.sleep(5000L);
        } catch (Throwable ignored) {
        }
        int n = 0;
        while (true) {
            try {
                TeleMap.tick(nat != TeleNat.OFF && TeleNat.wanted() != TeleNat.OFF);
                if (n % 5 == 0) {
                    TeleAuto.tick();
                }
                if (n++ % 10 == 0 || TeleNat.wanted() != nat) {
                    tick();
                }
            } catch (Throwable t) {
                TeleLog.note(new StringBuffer("layers: ").append(String.valueOf(t)).toString());
            }
            try {
                Thread.sleep(200L);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void tick() {
        long now = System.currentTimeMillis();
        int natWant = TeleNat.wanted();
        if (natWant == TeleNat.OFF && nat != TeleNat.OFF && TeleView.isOn()) {
            // ttvlive is going: the jar's own view comes up over its last picture first
            if (natLeft == 0) {
                natLeft = now;
            }
            if (now - natLeft < 1500L) {
                natWant = nat;
            }
        } else {
            natLeft = 0;
        }
        if (known && natWant == nat) {
            return;
        }
        if (now < retryAt) {
            return;
        }
        String rest = natWant == TeleNat.OVER ? "61 16" : natWant != TeleNat.OFF ? "16 61" : "16 19";
        boolean ok = dc("10", rest) && dc("89", "20 ".concat(rest));
        if (ok && natWant != nat) {
            ok = enter(natWant, rest);
        }
        if (!ok) {
            fails++;
            known = false; // some lists may have changed: set them all again
            retryAt = now + (fails < 5 ? 10000L : 60000L);
            TeleLog.note(new StringBuffer("layers: dmdt failed (").append(fails).append(")").toString());
            return;
        }
        fails = 0;
        boolean first = !known;
        known = true;
        if (natWant != nat || first) {
            nat = natWant;
            natLeft = 0;
            TeleNat.placed(natWant);
            TeleLog.note(new StringBuffer("layers: ").append(natWant == TeleNat.OFF ? "native view off" : "native view on")
                .append(" (10 = ").append(rest).append(", 89 = 20 ").append(rest).append(")").toString());
        }
    }

    /** A changed list counts from the next switch into its context: on the map, through 905 and back. */
    private static boolean enter(int natWant, String rest) {
        if (natWant == TeleNat.OFF && nat == TeleNat.HOLD) {
            return dmdt(new String[] {DMDT, "sb", "0"});
        }
        if (!TeleBoot.mapShowing()) {
            return true; // the HMI's next switch to the map uses it
        }
        if (!dc("905", rest) || !dmdt(new String[] {DMDT, "sc", "0", "905"})) {
            return false;
        }
        if (natWant == TeleNat.HOLD) {
            return true;
        }
        try {
            Thread.sleep(250L);
        } catch (InterruptedException ignored) {
        }
        return dmdt(new String[] {DMDT, "sb", "0"});
    }

    /** dmdt dc ID LIST; true when it ran and exited 0. */
    private static boolean dc(String id, String list) {
        try {
            String[] cmd = new String[] {DMDT, "dc", id, "", "", ""};
            int n = 3;
            int i = 0;
            while (i < list.length() && n < cmd.length) {
                int j = list.indexOf(' ', i);
                if (j < 0) {
                    j = list.length();
                }
                cmd[n++] = list.substring(i, j);
                i = j + 1;
            }
            String[] args = new String[n];
            System.arraycopy(cmd, 0, args, 0, n);
            return dmdt(args);
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("layers: dc ").append(id).append(' ').append(String.valueOf(t)).toString());
            return false;
        }
    }

    /** Runs dmdt; true when it exited 0. Killed after 4 s (it hung once on the car). */
    private static boolean dmdt(String[] args) {
        try {
            Process p = Runtime.getRuntime().exec(args, ENV);
            for (int i = 0; i < 200; i++) {
                try {
                    int r = p.exitValue();
                    drain(p.getInputStream());
                    drain(p.getErrorStream());
                    return r == 0;
                } catch (IllegalThreadStateException running) {
                    Thread.sleep(20L);
                }
            }
            p.destroy();
            TeleLog.note(new StringBuffer("layers: dmdt ").append(args[1]).append(" hung, killed").toString());
            return false;
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("layers: dmdt ").append(args[1]).append(' ').append(String.valueOf(t)).toString());
            return false;
        }
    }

    private static void drain(InputStream in) {
        try {
            byte[] b = new byte[256];
            while (in.read(b) > 0) {
                // discard
            }
            in.close();
        } catch (Throwable ignored) {
        }
    }
}
