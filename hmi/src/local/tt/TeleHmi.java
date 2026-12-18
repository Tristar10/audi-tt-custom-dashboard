package local.tt;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import de.audi.atip.hmi.HMIService;
import de.audi.atip.hmi.event.EventDispatcherAdmin;
import de.audi.atip.hmi.event.RunnableEvent;
import de.esolutions.hmi.widgets.audi.base.eal.EALManager;

/**
 * tele53: small jobs that must run on the HMI thread (posted as RunnableEvent, like TeleJob).
 *
 * Adaptive sleeping: the stock event dispatcher (de.audi.tghu.fwhmi.HMIEventDispatcher) sleeps
 * busy/10 ms (up to 500) once it has been busy more than 50 ms without a break. StartupManager turns
 * it on; EventDispatcher.setAdaptiveSleepingEnabled is the public switch (it adds or removes the
 * dispatcher's sleep interceptor, so it is called here, on the HMI thread). sh tt.sh tele hmisleep off
 * turns it off while the telemetry view shows and back on when the view hides (or the switch goes).
 *
 * Queue samples (sh tt.sh tele rxlog): once a second the stock queue's contents
 * (EventDispatcherAdmin.dumpEventQueue, the JobQueue's own synchronized dump) and once the
 * dispatcher's statistics: which stock events are waiting ahead of our frames while driving.
 *
 * Java 1.4 class library only.
 */
final class TeleHmi implements Runnable {
    static final int SLEEP_ON = 0;
    static final int SLEEP_OFF = 1;
    static final int QUEUE = 2;
    static final int STATS = 3;

    private static final int TRACE_MAX = 60000;
    private static final StringBuffer TRACE = new StringBuffer();
    private static long traceFrom;

    private final int kind;
    private final long postedAt;

    private TeleHmi(int kind, long postedAt) {
        this.kind = kind;
        this.postedAt = postedAt;
    }

    private static HMIService service() {
        EALManager m = TeleBoot.ealManager();
        return m == null ? null : m.getTerminal().getFramework().getHMIService();
    }

    /** Any thread. False when the HMI is not reachable yet (try again later). */
    static boolean post(int kind) {
        try {
            HMIService h = service();
            if (h == null) {
                return false;
            }
            h.getEventDispatcher().postEvent(new RunnableEvent(new TeleHmi(kind, System.currentTimeMillis())));
            return true;
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("tele hmi: post failed ").append(String.valueOf(t)).toString());
            return false;
        }
    }

    /** A new trace window: forget the old samples. */
    static void traceStart(long now) {
        synchronized (TRACE) {
            TRACE.setLength(0);
            traceFrom = now;
        }
    }

    static String takeTrace() {
        synchronized (TRACE) {
            String s = TRACE.toString();
            TRACE.setLength(0);
            return s;
        }
    }

    public void run() {
        try {
            HMIService h = service();
            if (h == null) {
                return;
            }
            long t0 = System.currentTimeMillis();
            if (kind == SLEEP_ON || kind == SLEEP_OFF) {
                h.getEventDispatcher().setAdaptiveSleepingEnabled(kind == SLEEP_ON);
                TeleLog.note(new StringBuffer("tele hmi sleep: adaptive sleeping ").append(kind == SLEEP_ON ? "on" : "off")
                    .append(" (waited ").append(t0 - postedAt).append(" ms in the HMI queue")
                    .append(Boolean.getBoolean("disableAdaptiveSleeping") ? "; NOTE: -DdisableAdaptiveSleeping blocks the switch"
                        : "").append(")").toString());
                return;
            }
            EventDispatcherAdmin a = h.getEventDispatcherAdmin();
            if (a == null) {
                return;
            }
            StringBuffer b = new StringBuffer(3200);
            if (kind == QUEUE) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(4096);
                PrintStream ps = new PrintStream(bo);
                a.dumpEventQueue(ps);
                ps.flush();
                String q = bo.toString();
                int lines = 0;
                for (int i = 0; i < q.length(); i++) {
                    if (q.charAt(i) == '\n') {
                        lines++;
                    }
                }
                b.append("-- queue at +").append(t0 - traceFrom).append(" ms (this sample waited ").append(t0 - postedAt)
                    .append(" ms), ").append(lines).append(" lines\n");
                b.append(q.length() > 3000 ? q.substring(0, 3000).concat("\n[cut]\n") : q);
            } else {
                String[] d = a.getStatisticData();
                b.append("-- dispatcher statistics at +").append(t0 - traceFrom).append(" ms\n");
                for (int i = 0; d != null && i < d.length && i < 60; i++) {
                    b.append(d[i]).append('\n');
                }
            }
            synchronized (TRACE) {
                if (TRACE.length() + b.length() < TRACE_MAX) {
                    TRACE.append(b);
                }
            }
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("tele hmi job ").append(kind).append(" failed ").append(String.valueOf(t)).toString());
        }
    }
}
