package local.tt;

/**
 * tele53: the shift sound decided on each received rpm frame, on its own thread.
 *
 * Before tele53 the shift sound was started from the drawing tick (TeleView.shiftTone), which waits
 * while the HMI thread is busy (30-60 ms on the road) and saw the smoothed (glide) rpm: run3's first
 * 1st-gear pull was first seen at 6632 rpm. Now the receive thread only hands over the raw rpm
 * (TeleLink.handle, after the ack: a few microseconds, the rpm drawing is not slowed) and this
 * thread starts or stops the ringtone loop. The audio call itself (WavePlayer playTone, 100-200 ms
 * until heard) runs here, so neither the receive thread nor the drawing waits for it.
 *
 * The tick thread still holds and releases the audio connection (armed: Tiptronic + Dynamic) and
 * sets the switch values; while live is set it leaves the start and stop to this thread (the
 * smoothed rpm would restart a loop this thread just stopped). Demo mode stays on the tick thread.
 *
 * tele55: lead time (start early by the measured sound delay) and the direct NVIDIA channel (TeleDirect).
 *
 * Java 1.4 class library only.
 */
final class TeleShift implements Runnable {
    /** Tick thread: loop sound configured, view showing, live board data (not demo). */
    static volatile boolean live;
    /** Start rpm and ringtone id (TeleView.shiftTone's parsed "loop" switch). */
    static volatile int red = 6200;
    static volatile int tone = 8;
    /** tele54: quiet mode (fade the silently repeating sound in, instead of starting the ringtone). */
    static volatile boolean quiet;
    /** tele54: demo sweep: the feeder thread hands the demo rpm over at 50 Hz, like the board. */
    static volatile boolean demoFeed;
    /**
     * tele55: lead time in ms. Run5: the ringtone is heard 120-160 ms after the play call, so at
     * 5000 rpm/s it came in at the limiter. The sound now starts when the rpm, carried on at its
     * current rate for this long, would reach the shift point (at most 1000 rpm early).
     */
    static volatile int lead = 250; // tele56: run7, user: "need more lead time at 250"
    /** tele55: play straight into this NVIDIA channel (TeleDirect) instead of the ringtone; null = ringtone. */
    static volatile String direct;

    /** Rate window: the rpm this long ago (the board's frames bunch over Wi-Fi, 15-100 ms apart). */
    private static final long RATE_MS = 80L;
    private static final int HIST = 16;
    private static final int[] histR = new int[HIST];
    private static final long[] histA = new long[HIST];
    private static int histN;

    private static final Object LOCK = new Object();
    private static int rpm;
    private static long at;
    private static boolean fresh;
    private static Thread thread;

    private TeleShift() {
    }

    static void start() {
        synchronized (LOCK) {
            if (thread != null) {
                return;
            }
            thread = new Thread(new TeleShift(), "tt-tele-shift");
        }
        thread.setDaemon(true);
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
        Thread feed = new Thread(new Runnable() {
            public void run() {
                for (;;) {
                    try {
                        Thread.sleep(20L);
                        if (demoFeed && live) {
                            long now = System.currentTimeMillis();
                            rpm(TeleLink.sweepRpm(now) * 1000, now);
                        }
                    } catch (Throwable t) {
                        // keep feeding
                    }
                }
            }
        }, "tt-tele-demofeed");
        feed.setDaemon(true);
        feed.setPriority(Thread.MAX_PRIORITY);
        feed.start();
    }

    /** Receive thread, each frame that carries rpm (value x 1000). Never blocks. */
    static void rpm(int milli, long now) {
        if (!live) {
            return;
        }
        synchronized (LOCK) {
            rpm = milli;
            at = now;
            fresh = true;
            LOCK.notify();
        }
    }

    public void run() {
        for (;;) {
            int r;
            long a;
            try {
                synchronized (LOCK) {
                    while (!fresh) {
                        LOCK.wait();
                    }
                    fresh = false;
                    r = rpm;
                    a = at;
                }
                if (!live) {
                    continue;
                }
                int rr = (r + 500) / 1000;
                int rd = red;
                // tele55: rate over the last >= 80 ms (rpm per second), and the rpm "lead" ms ahead
                int i = histN % HIST;
                histR[i] = rr;
                histA[i] = a;
                histN++;
                int rate = 0;
                for (int k = 1; k < HIST && k < histN; k++) {
                    int j = (histN - 1 - k) % HIST;
                    long dt = a - histA[j];
                    if (dt >= RATE_MS) {
                        if (dt <= 400L) {
                            rate = (int) ((rr - histR[j]) * 1000L / dt);
                        }
                        break;
                    }
                }
                int ld = lead;
                int ahead = rate > 0 ? (int) ((long) rate * ld / 1000L) : 0;
                ahead = ahead > 1000 ? 1000 : ahead;
                int pred = rr + ahead;
                String dev = direct;
                boolean q = quiet && dev == null;
                boolean loop = dev != null ? TeleDirect.playing() : q ? TeleSound.quietLoud() : TeleSound.shiftLooping(); // tele54: only its own sound
                if (!loop && rr > 0 && pred >= rd) {
                    long t0 = System.currentTimeMillis();
                    String s = dev != null ? TeleDirect.start(dev) : q ? TeleSound.quietUp() : TeleSound.loopStart(tone);
                    if (s != null) {
                        long t1 = System.currentTimeMillis();
                        TeleLog.note(new StringBuffer("tele shift sound at ").append(rr).append(" rpm (from ").append(rd)
                            .append(", ").append(rate).append(" rpm/s, lead ").append(ld).append(" ms: aimed at ").append(pred)
                            .append("; on receipt: ").append(t0 - a).append(" ms after the frame, play call ")
                            .append(t1 - t0).append(" ms): ").append(s).toString());
                    }
                } else if (loop && pred < rd - 100) {
                    // while still rising towards the shift point pred stays above it, so an early
                    // start is not stopped again; after the shift (falling) pred = rr
                    String s = dev != null ? TeleDirect.stop("revs dropped") : q ? TeleSound.quietDown() : TeleSound.shiftLoopStop();
                    if (s != null) {
                        TeleLog.note(new StringBuffer("tele shift sound off at ").append(rr).append(" rpm (on receipt): ")
                            .append(s).toString());
                    }
                }
            } catch (Throwable t) {
                TeleLog.note(new StringBuffer("tele shift thread error ").append(String.valueOf(t)).toString());
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ignored) {
                    // keep going
                }
            }
        }
    }
}
