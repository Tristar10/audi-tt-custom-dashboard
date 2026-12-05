package local.tt;

import java.io.File;
import java.io.InputStream;

/**
 * tele55: the shift sound straight into an NVIDIA audio channel, without the audio manager.
 *
 * Run5 (2026-12-05): NVIDIA's own test player (/mnt/app/armle/sbin/nvaudio_play) was heard on ANN2
 * every time, with and without an audio-manager connection. ANN2 is a 48 kHz mono 16-bit channel,
 * so the stereo ringtone played at half speed (the "odd" sound); the kit's file is 48 kHz mono.
 * The ringtone path needs 120-160 ms from the play call to "playing"; this path has no connection,
 * no ringtone player and a 3 x 512-sample buffer (32 ms).
 *
 * One player process per pull: started at the shift point, stopped (killed) when the revs drop.
 * The file is a few seconds of the sound repeated, so it never has to be restarted within a pull;
 * a watchdog stops it after MAX_MS. Java 1.4 class library only.
 */
final class TeleDirect {
    static final String PLAYER = "/mnt/app/armle/sbin/nvaudio_play";
    static final File WAV = new File("/mnt/app/root/tt/shift-ann2.wav");
    private static final String[] ENV = {
        "LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib",
        "IPL_CONFIG_DIR=/etc/eso/production",
    };
    static final long MAX_MS = 4000L;
    // package access (not private): the inner classes use them, and the 1.4 target has no nestmates
    static final Object LOCK = new Object();
    static Process proc;
    private static long startedAt;
    private static int runs;
    /** The player's last output line of the previous run (logged at the next start). */
    static volatile String lastOut = "";

    private TeleDirect() {
    }

    static boolean playing() {
        synchronized (LOCK) {
            return proc != null;
        }
    }

    /** Shift thread. Returns the log text; null when already playing. */
    static String start(String dev) {
        synchronized (LOCK) {
            if (proc != null) {
                return null;
            }
        }
        if (!WAV.exists()) {
            return "tele direct: no /mnt/app/root/tt/shift-ann2.wav (sh tt.sh tele shiftsound direct)";
        }
        long t0 = System.currentTimeMillis();
        Process p;
        try {
            p = Runtime.getRuntime().exec(new String[] {PLAYER, "-d", dev, "-f", WAV.getPath()}, ENV);
        } catch (Throwable t) {
            return new StringBuffer("tele direct: ").append(String.valueOf(t)).toString();
        }
        long t1 = System.currentTimeMillis();
        final int run;
        synchronized (LOCK) {
            proc = p;
            startedAt = t1;
            run = ++runs;
        }
        watch(p, run);
        String prev = lastOut;
        return new StringBuffer("tele direct ").append(dev).append(": player started (run ").append(run)
            .append(", start call ").append(t1 - t0).append(" ms)").append(prev.length() > 0 ? "; previous run said: " : "").append(prev)
            .toString();
    }

    /** Shift thread or tick thread. Returns the log text; null when nothing plays. */
    static String stop(String why) {
        Process p;
        long at;
        synchronized (LOCK) {
            p = proc;
            at = startedAt;
            proc = null;
        }
        if (p == null) {
            return null;
        }
        p.destroy();
        return new StringBuffer("tele direct: stopped after ").append(System.currentTimeMillis() - at).append(" ms (")
            .append(why).append(")").toString();
    }

    /** Reads the player's output (so it never blocks on a full pipe), and the watchdog. */
    private static void watch(Process p, int run) {
        for (int kind = 0; kind < 3; kind++) {
            Thread t = new Thread(new Watch(p, run, kind), kind == 0 ? "tt-tele-direct-out" : kind == 1 ? "tt-tele-direct-err" : "tt-tele-direct-dog");
            t.setDaemon(true);
            t.start();
        }
    }

    /** A named class, not an anonymous one: the 1.4 target allows no captured locals (PatchZoom). */
    static final class Watch implements Runnable {
        private final Process p;
        private final int run;
        private final int kind;

        Watch(Process p, int run, int kind) {
            this.p = p;
            this.run = run;
            this.kind = kind;
        }

        public void run() {
            if (kind == 0) {
                read(p.getInputStream());
                // the player exited (end of the file, or killed): free the slot so the shift thread
                // can start it again while the lights are still red
                synchronized (LOCK) {
                    if (proc == p) {
                        proc = null;
                    }
                }
            } else if (kind == 1) {
                read(p.getErrorStream());
            } else {
                try {
                    Thread.sleep(MAX_MS);
                } catch (InterruptedException ignored) {
                    // fall through
                }
                boolean mine;
                synchronized (LOCK) {
                    mine = proc == p;
                }
                if (mine) {
                    RgdBus.note(stop(new StringBuffer("watchdog, run ").append(run).toString()));
                }
            }
        }
    }

    static void read(InputStream in) {
        StringBuffer line = new StringBuffer();
        try {
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n') {
                    String s = line.toString().trim();
                    if (s.indexOf("failed") >= 0 || s.indexOf("Played") >= 0 || s.indexOf("error") >= 0) {
                        lastOut = s;
                    }
                    line.setLength(0);
                } else if (line.length() < 200) {
                    line.append((char) c);
                }
            }
            in.close();
        } catch (Throwable ignored) {
            // process gone
        }
    }
}
