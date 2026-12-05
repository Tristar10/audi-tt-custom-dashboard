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
                boolean q = quiet;
                boolean loop = q ? TeleSound.quietLoud() : TeleSound.shiftLooping(); // tele54: only its own sound
                if (!loop && rr > 0 && rr >= rd) {
                    long t0 = System.currentTimeMillis();
                    String s = q ? TeleSound.quietUp() : TeleSound.loopStart(tone);
                    if (s != null) {
                        long t1 = System.currentTimeMillis();
                        RgdBus.note(new StringBuffer("tele shift sound at ").append(rr).append(" rpm (from ").append(rd)
                            .append(", on receipt: ").append(t0 - a).append(" ms after the frame, play call ")
                            .append(t1 - t0).append(" ms): ").append(s).toString());
                    }
                } else if (loop && rr < rd - 100) {
                    RgdBus.note(new StringBuffer("tele shift sound off at ").append(rr).append(" rpm (on receipt): ")
                        .append(q ? TeleSound.quietDown() : TeleSound.shiftLoopStop()).toString());
                }
            } catch (Throwable t) {
                RgdBus.note(new StringBuffer("tele shift thread error ").append(String.valueOf(t)).toString());
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ignored) {
                    // keep going
                }
            }
        }
    }
}
