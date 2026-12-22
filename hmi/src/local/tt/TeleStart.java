package local.tt;

import java.io.File;

/**
 * tele65: when the dashboard's start animation plays, and the rev sweep at its end. ttvlive draws the
 * animation (gauges/headunit/ttvstart.h); this class only asks for it in the frames it gets anyway.
 *
 *   whole   once per ignition (TeleIgn), when the view first comes on: by itself after the MMI's start, or
 *           with the first double press if it could not play then. Until ttvlive is up (about 30 s) this
 *           view stays away, so that the dashboard comes on with the animation
 *   short   after every other double press that switches the view on: the lights draw the frames, twice as fast
 *   close   after a double press that switches it off: the same backwards, into black; then the view goes
 *
 * Never while the car moves (over 3 km/h), with the OpenHaldex menu open, on another page or on coming
 * back from another tab. Any of these also ends one that runs: the dashboard is there at once. The
 * shift sound and the power curves only ever see the real rpm.
 *
 *   /mnt/app/root/tt/tele-start-off   there = no start animation
 *   /mnt/app/root/tt/tele-bg-still    there = the background stands still, as before tele65
 *
 * All on the tick thread, except ask(). Java 1.4 class library.
 */
final class TeleStart {
    private static final File NO_START = new File("/mnt/app/root/tt/tele-start-off");
    private static final File STILL = new File("/mnt/app/root/tt/tele-bg-still");
    /** ttvlive's answer: "NUMBER play" or "NUMBER no". */
    private static final File ANSWER = new File("/tmp/tt-view-anim");

    /** The whole animation's clock (ms), the same as in ttvstart.h: rev sweep up, at the top, down, the end. */
    private static final int UP = 7190;
    private static final int TOP = 7890;
    private static final int HOLD = 8290;
    private static final int DOWN = 9120;
    private static final int END = 9320;
    /** Sport's runs this much later; the short one starts here. */
    private static final int SPORT = 1000;
    private static final int SHORT = 5490;
    /** The whole one is only for the first moments after the MMI's start. */
    private static final long FIRST = 60000L;

    /** The short one's clock runs this much faster (FAST in ttvstart.h). */
    private static final int FAST = 2;
    /** The closing takes 700 ms in ttvlive. */
    private static final long CLOSE = 780L;
    /** After the ignition comes on with the MMI already up: the cockpit has its own start first. */
    private static final long SETTLE = 3000L;

    private static final int NONE = 0;
    private static final int WAIT = 1;
    private static final int PLAY = 2;

    private static volatile long askedAt;
    private static boolean wanted = true;
    private static boolean moves = true;
    /** The view has not come up by itself yet since the ignition. */
    private static volatile boolean first = true;
    /** The whole one has not played since the ignition. */
    private static volatile boolean fresh = true;
    private static volatile long ignAt;
    private static volatile long closeAsked;
    private static volatile long closeFrom;
    private static volatile long bootAt;
    private static volatile int state;
    private static int number;
    private static boolean whole;
    private static int view;
    private static long at;
    private static boolean go;

    // the rev sweep's borrowed values
    private static boolean link;
    private static boolean has;
    private static int val;
    private static int rate;

    private TeleStart() {
    }

    /** Tick thread, once a second. */
    static void readSwitches() {
        wanted = !NO_START.exists();
        moves = !STILL.exists();
    }

    /** Key thread: the view was just switched on by a double press. */
    static void ask() {
        askedAt = System.currentTimeMillis();
    }

    /** TeleIgn: the ignition came on. */
    static void ignition() {
        ignAt = System.currentTimeMillis();
        bootAt = 0L; // the wait for the first one counts from here
        fresh = true;
        first = true;
    }

    /** Key thread: switch off with the closing animation? False: switch off at once. */
    static boolean close() {
        if (!wanted || state != NONE || !TeleNat.shows() || TeleNat.over()) {
            return false;
        }
        closeFrom = 0L;
        closeAsked = System.currentTimeMillis();
        return true;
    }

    /** Key thread: pressed again while it closes: the view stays. */
    static boolean cancel() {
        boolean c = closeAsked != 0L;
        closeAsked = 0L;
        return c;
    }

    /** Tick thread, every tick. True once: the closing is over, switch the view off now. */
    static boolean closed(long now) {
        if (closeAsked == 0L) {
            return false;
        }
        if (closeFrom == 0L) {
            closeFrom = now;
            number = number % 15 + 1;
        }
        if (TeleNat.shows() && now >= closeFrom && now - closeFrom < CLOSE) {
            return false;
        }
        return cancel();
    }

    /** The view is not on screen. */
    static void off() {
        drop("the view is off");
    }

    private static void drop(String why) {
        if (state != NONE) {
            state = NONE;
            TeleLog.note(new StringBuffer("tele start: animation ").append(number).append(" dropped, ").append(why).toString());
        }
    }

    private static void begin(boolean all, int v, long now) {
        number = number % 15 + 1;
        if (all) {
            fresh = false;
        }
        whole = all;
        view = v;
        at = now;
        go = false;
        state = WAIT;
        ANSWER.delete();
        TeleLog.note(new StringBuffer("tele start: animation ").append(number).append(all ? " whole" : " short").toString());
    }

    /** Before the layout is built. True: this view must not show itself now. */
    static boolean step(TeleLayout l, int v, boolean live, long now) {
        if (bootAt == 0L || now < bootAt || now - bootAt > 86400000L * 365L) {
            bootAt = now; // the clock may jump once, when the car sets it
        }
        String no = !wanted ? "switched off" : !live ? "menu or another page" : !l.themed ? "no theme"
            : TeleNat.over() ? "over the HMI layer" : l.has[TeleLayout.CH_SPEED] && l.val[TeleLayout.CH_SPEED] > 3000 ? "the car moves" : null;
        long asked = askedAt;
        // a running engine counts more than the signal
        boolean ign = !TeleIgn.off() || (l.link && l.has[TeleLayout.CH_RPM] && l.val[TeleLayout.CH_RPM] > 300000);
        if (state != NONE) {
            askedAt = 0L;
            if (no != null) {
                drop(no);
            } else if (v != view) {
                drop("Classic/Sport changed");
            } else if (!TeleNat.running()) {
                drop("ttvlive is gone");
            }
        } else if (first && ign && asked == 0L && (ignAt == 0L || now - ignAt >= SETTLE || now < ignAt)) {
            if (no != null || now - bootAt > FIRST || !(TeleNat.running() || TeleAuto.coming())) {
                first = false;
                if (no != null) {
                    TeleLog.note(new StringBuffer("tele start: not by itself, ").append(no).toString());
                }
            } else if (TeleNat.running()) {
                first = false;
                askedAt = 0L;
                begin(true, v, now);
            } else {
                return true;
            }
        }
        if (state == NONE && asked != 0L) {
            boolean all = fresh && ign;
            if (all && no == null && !TeleNat.running() && TeleAuto.coming() && now >= asked && now - asked < FIRST) {
                return true; // the first one waits for ttvlive
            }
            askedAt = 0L;
            if (ign) {
                first = false;
            }
            if (no == null && TeleNat.running() && now >= asked && now - asked < (all ? FIRST : 3000L)) {
                begin(all, v, now);
            }
        }
        if (state == WAIT) {
            if (!go && TeleNat.shows()) {
                go = true;
                at = now;
            }
            String a = go ? TeleRef.readLine(ANSWER) : null;
            if (a != null && a.startsWith(new StringBuffer().append(number).append(' ').toString())) {
                if (a.endsWith("play")) {
                    state = PLAY;
                    at = now;
                } else {
                    drop("ttvlive cannot");
                }
            } else if (now < at || now - at > (go ? 6000L : 10000L)) {
                drop("no answer");
            }
        }
        if (state == PLAY && (now < at || time(now) >= END)) {
            state = NONE;
        }
        return state != NONE && !TeleNat.shows();
    }

    static boolean busy() {
        return state != NONE || closeAsked != 0L;
    }

    /** The byte for ttvlive (ttvstart.h). */
    static int order() {
        int b = moves ? 1 : 0;
        if (closeAsked != 0L && closeFrom != 0L) {
            b |= 6 | number << 4;
        } else if (state != NONE) {
            b |= (whole ? 2 : 4) | (go ? 8 : 0) | number << 4;
        }
        return b;
    }

    private static int time(long now) {
        return whole ? (int) (now - at) - (view == TeleLayout.VIEW_SMALL ? SPORT : 0) : (int) (now - at) * FAST + SHORT;
    }

    /** Before TeleLayout.build, after the shift sound has seen the real rpm. True: call after() too. */
    static boolean before(TeleLayout l, long now, int top) {
        if (state == NONE) {
            return false;
        }
        int t = state == PLAY ? time(now) : 0;
        if (t >= DOWN) {
            return false;
        }
        link = l.link;
        has = l.has[TeleLayout.CH_RPM];
        val = l.val[TeleLayout.CH_RPM];
        rate = l.rateHz;
        int real = link && has ? val : 0;
        double v;
        if (t < UP) {
            v = 0;
        } else if (t < TOP) {
            v = top * 1000.0 * smooth((t - UP) / (double) (TOP - UP));
        } else if (t < HOLD) {
            v = top * 1000.0;
        } else {
            v = top * 1000.0 + (real - top * 1000.0) * smooth((t - HOLD) / (double) (DOWN - HOLD));
        }
        l.intro = true;
        l.link = true;
        l.has[TeleLayout.CH_RPM] = true;
        l.val[TeleLayout.CH_RPM] = (int) (v / 10000.0 + 0.5) * 10000; // the number in steps of 10
        if (!link) {
            l.rateHz = -1;
        }
        return true;
    }

    /** After TeleLayout.build: the real values back. */
    static void after(TeleLayout l) {
        l.intro = false;
        l.link = link;
        l.has[TeleLayout.CH_RPM] = has;
        l.val[TeleLayout.CH_RPM] = val;
        l.rateHz = rate;
    }

    private static double smooth(double p) {
        return p * p * (3.0 - 2.0 * p);
    }
}
