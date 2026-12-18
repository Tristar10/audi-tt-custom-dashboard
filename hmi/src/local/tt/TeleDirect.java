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
 * tele56: never kill the player. Run7 (2026-12-05): tele55 killed the player in the middle of the
 * sound each time the revs dropped; after about a minute ANN2 kept repeating one piece of the sound
 * and could not be stopped (heard under the ringtone too). In run5 the player always ran to the
 * end of its file and never stuck. So the file is now one 0.68 s clip, played to its end; the shift
 * thread starts it again while the revs are still at the shift point, and only after the previous
 * one has exited. "Stop" only stops the restarts. A player still running after MAX_MS (the clip is
 * 0.68 s) is a hung one: it is killed as the last resort and a short silence is played to the end
 * on the same channel, which replaces whatever the channel is repeating.
 *
 * Java 1.4 class library only.
 */
final class TeleDirect {
    static final String PLAYER = "/mnt/app/armle/sbin/nvaudio_play";
    static final File WAV = new File("/mnt/app/root/tt/shift-clip.wav");
    static final File SILENCE = new File("/mnt/app/root/tt/silence-ann2.wav");
    private static final String[] ENV = {
        "LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib",
        "IPL_CONFIG_DIR=/etc/eso/production",
    };
    static final long MAX_MS = 3000L;
    // package access (not private): the nested class uses them, and the 1.4 target has no nestmates
    static final Object LOCK = new Object();
    static Process proc;
    private static long startedAt;
    private static int runs;
    /** The run whose restarts were stopped (one log line per stop, not one per frame). */
    private static int stoppedRun;
    /** The player's last output line of the previous run (logged at the next start). */
    static volatile String lastOut = "";

    private TeleDirect() {
    }

    /** True while a player process is alive (the shift thread does not start another one). */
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
            return "tele direct: no /mnt/app/root/tt/shift-clip.wav (sh tt.sh tele shiftsound direct)";
        }
        long t0 = System.currentTimeMillis();
        Process p;
        try {
            p = Runtime.getRuntime().exec(new String[] {PLAYER, "-d", dev, "-f", WAV.getPath()}, ENV);
        } catch (Throwable t) {
            return new StringBuffer("tele direct: ").append(String.valueOf(t)).toString();
        }
        long t1 = System.currentTimeMillis();
        int run;
        synchronized (LOCK) {
            proc = p;
            startedAt = t1;
            run = ++runs;
        }
        watch(p, run, dev);
        String prev = lastOut;
        return new StringBuffer("tele direct ").append(dev).append(": clip started (run ").append(run)
            .append(", start call ").append(t1 - t0).append(" ms)").append(prev.length() > 0 ? "; previous run said: " : "").append(prev)
            .toString();
    }

    /**
     * Shift thread or tick thread: the revs dropped or the mode/view went off. Kills nothing (tele56):
     * the clip playing now runs to its end and the shift thread no longer starts another. Returns the
     * log text once per run; null otherwise.
     */
    static String stop(String why) {
        long at;
        int run;
        synchronized (LOCK) {
            if (proc == null || stoppedRun == runs) {
                return null;
            }
            at = startedAt;
            run = runs;
            stoppedRun = run;
        }
        return new StringBuffer("tele direct: no more restarts after run ").append(run).append(", clip ")
            .append(System.currentTimeMillis() - at).append(" ms in, left to finish (").append(why).append(")").toString();
    }

    /** Reads the player's output (so it never blocks on a full pipe), and the watchdog. */
    private static void watch(Process p, int run, String dev) {
        for (int kind = 0; kind < 3; kind++) {
            Thread t = new Thread(new Watch(p, run, kind, dev), kind == 0 ? "tt-tele-direct-out" : kind == 1 ? "tt-tele-direct-err" : "tt-tele-direct-dog");
            t.setDaemon(true);
            t.start();
        }
    }

    /** Plays the short silence to its end on the channel (after a hung player was killed). */
    static String unstick(String dev) {
        if (!SILENCE.exists()) {
            return "tele direct: no /mnt/app/root/tt/silence-ann2.wav to clear the channel";
        }
        try {
            Process s = Runtime.getRuntime().exec(new String[] {PLAYER, "-d", dev, "-f", SILENCE.getPath()}, ENV);
            Thread t = new Thread(new Watch(s, 0, 1, dev), "tt-tele-direct-unstick");
            t.setDaemon(true);
            t.start();
            read(s.getInputStream());
            s.waitFor();
            return new StringBuffer("tele direct: silence played on ").append(dev).append(" (exit ").append(s.exitValue()).append(")").toString();
        } catch (Throwable t) {
            return new StringBuffer("tele direct: silence failed: ").append(String.valueOf(t)).toString();
        }
    }

    /** A named class, not an anonymous one: the 1.4 target allows no captured locals (PatchZoom). */
    static final class Watch implements Runnable {
        private final Process p;
        private final int run;
        private final int kind;
        private final String dev;

        Watch(Process p, int run, int kind, String dev) {
            this.p = p;
            this.run = run;
            this.kind = kind;
            this.dev = dev;
        }

        public void run() {
            if (kind == 0) {
                read(p.getInputStream());
                try {
                    p.waitFor();
                } catch (Throwable ignored) {
                    // fall through
                }
                // the clip ended: free the slot so the shift thread can start it again while the
                // revs are still at the shift point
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
                boolean hung;
                synchronized (LOCK) {
                    hung = proc == p;
                }
                if (hung) {
                    // last resort only: a 0.68 s clip still playing after 3 s
                    p.destroy();
                    synchronized (LOCK) {
                        if (proc == p) {
                            proc = null;
                        }
                    }
                    TeleLog.note(new StringBuffer("tele direct: player of run ").append(run).append(" hung for ")
                        .append(MAX_MS).append(" ms, killed; ").append(unstick(dev)).toString());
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
