package local.tt;

import java.io.File;

/**
 * tele65: when the dashboard's start animation plays, and the rev sweep at its end. ttvlive draws the
 * animation (gauges/headunit/ttvstart.h); this class only asks for it in the frames it gets anyway.
 *
 * The view coming on plays one of two: by itself after the MMI's start or the ignition (TeleIgn; until ttvlive
 * is up, about 30 s, this view stays away), and on a double press.
 *   whole   only when the lever is known to be in P or N, on every page (tele69)
 *   short   always else, at any speed: the lights draw the frames, the values come in live, no rev sweep.
 *           A whole one that runs when the lever leaves P or N, or the car rolls, turns into it (tele68)
 *   close   a double press off: the short one backwards into black, or whatever plays fades out; then the view goes
 *
 * ttvlive holds the clock: it never skips a part when pictures take long, and says "dash" when the frames
 * switch on (the rev sweep counts from there) and "done" at the end (tele68).
 * The background moves only while the car stands (speed 0 for half a second); ttvlive lets it run out.
 *
 * Not with the OpenHaldex menu open or on coming back from another tab; the menu also ends one that runs. The shift sound and the power curves only ever see the real rpm.
 *
 *   /mnt/app/root/tt/tele-start-off   there = no start animation
 *   /mnt/app/root/tt/tele-bg-still    there = the background stands still, as before tele65
 *
 * All on the tick thread, except ask(). Java 1.4 class library.
 */
final class TeleStart {
    private static final File NO_START = new File("/mnt/app/root/tt/tele-start-off");
    private static final File STILL = new File("/mnt/app/root/tt/tele-bg-still");
    /** ttvlive's answer: "NUMBER play", "dash", "done", or "no". */
    private static final File ANSWER = new File("/tmp/tt-view-anim");

    /** The whole animation's clock (ms), the same as in ttvstart.h: the frames switch on, rev sweep up, at the top, down, the end. */
    private static final int DASH = 6680;
    private static final int UP = 7190;
    private static final int TOP = 7890;
    private static final int HOLD = 8290;
    private static final int DOWN = 9120;
    private static final int END = 9320;
    /** The whole one is only for the first moments after the MMI's start. */
    private static final long FIRST = 60000L;

    /** The short one's length (ttvstart.h: from T_SHORT to T_SHORT_END at SHORT_RATE). */
    private static final long SHORT_MS = 2880L;
    /** The closing takes 1200 ms in ttvlive. */
    private static final long CLOSE = 1290L;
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
    private static boolean dash;
    /** ttvlive has not answered. */
    private static boolean blind;
    /** So long after "go" (ms) the jar stops waiting for the answer. */
    private static final long BLIND = 1500L;
    private static long readAt;
    /** The last lever position the boards sent (5 P, 6 R, 7 N, 8 D, 9 S, 14 manual), 0 = none yet. */
    private static int lever;
    /** tele69: after the MMI's start the engine board may join later than ttvlive: so long (ms) the first one waits for the lever. */
    private static final long LEVER = 8000L;
    private static long leverFrom;
    private static long standAt;
    private static boolean stands;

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
        first = true;
    }

    /** Key thread: switch off with the closing animation? False: switch off at once. */
    static boolean close() {
        if (!wanted || state == WAIT || !TeleNat.shows() || TeleNat.over()) {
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
        closeFrom = 0L;
        whole = all;
        view = v;
        at = now;
        go = false;
        dash = false;
        state = WAIT;
        ANSWER.delete();
        TeleLog.note(new StringBuffer("tele start: animation ").append(number).append(all ? " whole" : " short").append(", lever ").append(lever).toString());
    }

    /** The lever is in P or N and the car stands. Without word from the boards: no. */
    private static boolean parked(TeleLayout l) {
        if (l.has[TeleLayout.CH_SPEED] && l.val[TeleLayout.CH_SPEED] > 3000) {
            return false;
        }
        if (lever > 0) {
            return lever == 5 || lever == 7;
        }
        return l.has[TeleLayout.CH_GEAR] && l.val[TeleLayout.CH_GEAR] < 500;
    }

    /** Before the layout is built. True: this view must not show itself now. */
    static boolean step(TeleLayout l, int v, boolean menu, long now) {
        if (bootAt == 0L || now < bootAt || now - bootAt > 86400000L * 365L) {
            bootAt = now; // the clock may jump once, when the car sets it
        }
        String no = !wanted ? "switched off" : menu ? "menu" : !l.themed ? "no theme"
            : TeleNat.over() ? "over the HMI layer" : null;
        int s = l.has[TeleLayout.CH_SELECTOR] ? (l.val[TeleLayout.CH_SELECTOR] + 500) / 1000 : 0;
        if (s > 0) {
            lever = s;
        }
        if (!l.has[TeleLayout.CH_SPEED] || l.val[TeleLayout.CH_SPEED] >= 500) {
            standAt = 0L;
        } else if (standAt == 0L || now < standAt) {
            standAt = now;
        }
        stands = standAt != 0L && now - standAt >= 500L;
        boolean all = parked(l);
        long asked = askedAt;
        // a running engine counts more than the signal
        boolean ign = !TeleIgn.off() || (l.link && l.has[TeleLayout.CH_RPM] && l.val[TeleLayout.CH_RPM] > 300000);
        if (state != NONE) {
            askedAt = 0L;
            if (no != null) {
                drop(no);
            } else if (closeAsked == 0L && closeFrom != 0L) {
                drop("pressed again while it closed");
            } else if (v != view) {
                drop("Classic/Sport changed");
            } else if (!TeleNat.running()) {
                drop("ttvlive is gone");
            } else if (whole && !all) {
                if (state == PLAY && time(now) >= DASH) {
                    drop("not parked, the dashboard is up");
                } else {
                    begin(false, v, now);
                }
            }
        } else if (first && ign && asked == 0L && closeAsked == 0L && (ignAt == 0L || now - ignAt >= SETTLE || now < ignAt)) {
            if (no != null || now - bootAt > FIRST || !(TeleNat.running() || TeleAuto.coming())) {
                first = false;
                if (no != null) {
                    TeleLog.note(new StringBuffer("tele start: not by itself, ").append(no).toString());
                }
                leverFrom = 0L;
            } else if (TeleNat.running() && lever == 0 && !l.has[TeleLayout.CH_GEAR]
                && !(l.has[TeleLayout.CH_SPEED] && l.val[TeleLayout.CH_SPEED] > 3000)
                && (leverFrom == 0L || now < leverFrom || now - leverFrom < LEVER)) {
                if (leverFrom == 0L || now < leverFrom) {
                    leverFrom = now;
                    TeleLog.note("tele start: waiting for the lever");
                }
                return true;
            } else if (TeleNat.running()) {
                leverFrom = 0L;
                first = false;
                askedAt = 0L;
                begin(all, v, now);
            } else {
                return true;
            }
        }
        if (state == NONE && asked != 0L) {
            if (no == null && !TeleNat.running() && TeleAuto.coming() && now >= asked && now - asked < FIRST) {
                return true; // it waits for ttvlive
            }
            askedAt = 0L;
            if (ign) {
                first = false;
            }
            if (no == null && TeleNat.running() && now >= asked && now - asked < FIRST) {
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
                if (a.endsWith("no")) {
                    drop("ttvlive cannot");
                } else {
                    state = PLAY;
                    blind = false;
                    at = now;
                    readAt = 0L;
                }
            } else if (now < at || now - at > (go ? BLIND : 10000L)) {
                if (go && now >= at) { // it plays all the same: by our own clock then, never cut it off
                    state = PLAY;
                    blind = true;
                    dash = true;
                    TeleLog.note(new StringBuffer("tele start: animation ").append(number).append(", no answer from ttvlive, by the clock").toString());
                } else {
                    drop("no answer");
                }
            }
        }
        if (state == PLAY) {
            if (now < readAt || now - readAt >= 40L) {
                readAt = now;
                String a = TeleRef.readLine(ANSWER);
                if (a != null && a.startsWith(new StringBuffer().append(number).append(' ').toString())) {
                    if (a.endsWith("done")) {
                        state = NONE;
                    } else if (a.endsWith("dash") && (!dash || blind)) {
                        blind = false;
                        dash = true;
                        at = now - DASH;
                    }
                }
            }
            if (state == PLAY && blind && now - at >= (whole ? END : SHORT_MS) * 3L / 2L) {
                state = NONE;
            }
            if (state == PLAY && (now < at || now - at >= (whole ? 3L * END : 5L * SHORT_MS))) {
                drop("it takes too long");
            }
        }
        return state != NONE && !TeleNat.shows();
    }

    static boolean busy() {
        return state != NONE || closeAsked != 0L;
    }

    /** The byte for ttvlive (ttvstart.h). */
    static int order() {
        int b = moves && stands ? 1 : 0;
        if (closeAsked != 0L && closeFrom != 0L) {
            b |= 6 | number << 4;
        } else if (state != NONE) {
            b |= (whole ? 2 : 4) | (go ? 8 : 0) | number << 4;
        }
        return b;
    }

    private static int time(long now) {
        int t = (int) (now - at);
        return dash || t < DASH ? t : DASH - 1;
    }

    /** Before TeleLayout.build, after the shift sound has seen the real rpm. True: call after() too. */
    static boolean before(TeleLayout l, long now, int top) {
        if (state == NONE || !whole) {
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
