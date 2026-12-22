package local.tt;

import java.io.File;
import java.io.FileOutputStream;

/**
 * tele63: the fast view without a laptop. While telemetry is on, this starts ttvlive (once per MMI
 * start) and gives it the order that ttview.sh gave by hand. All the rest stays as it was: TeleNat sends
 * the frames, Layers puts 61 in the map's place, TeleMap switches the stock map off, and telemetry off
 * brings the stock lists back. If ttvlive does not come, or goes, this view draws itself as before.
 *
 *   /mnt/app/root/tt/tele-fast    there = start by itself (the kit puts it there)
 *   /tmp/tt-fast-off              there = not now (ttview.sh off; gone after an MMI restart)
 *
 * Nothing happens before 30 s after the HMI's start and 5 s of telemetry: time to switch telemetry
 * off with the wheel, or to remove tele-fast, should this ever take the MMI down.
 * ttvlive is never killed and never started a second time once it has run: closing its window takes
 * the MMI down (2026-12-16).
 *
 * All on the Layers thread, once a second. Java 1.4 class library.
 */
final class TeleAuto {
    private static final File WANT = new File("/mnt/app/root/tt/tele-fast");
    private static final File NOT_NOW = new File("/tmp/tt-fast-off");
    private static final File GO = new File("/tmp/tt-view-go");
    private static final File BIN = new File("/mnt/app/root/tt/view/ttvlive");
    private static final File PACK = new File("/mnt/app/root/tt/view/car.ttv");
    /** ttview.sh writes its process id in place of the last word. */
    private static final String ORDER = "0 under jar";
    static final long AFTER_START = 30000L;

    private static long bootAt;
    private static long onAt;
    private static long goneAt;
    private static long orderAt;
    private static long startAt;
    private static int starts;
    private static volatile boolean came;
    private static volatile boolean told;

    private TeleAuto() {
    }

    /** Tick thread: ttvlive is not up yet, but this will start it. */
    static boolean coming() {
        return WANT.exists() && !NOT_NOW.exists() && !told && !came && BIN.exists() && PACK.exists();
    }

    static void tick() {
        long t = System.currentTimeMillis();
        if (bootAt == 0L || t < bootAt || t - bootAt > 86400000L * 365L) {
            bootAt = t; // the clock may jump once, when the car sets it
        }
        boolean there = GO.exists();
        boolean ours = there && ORDER.equals(trim(TeleRef.readLine(GO)));
        if (!WANT.exists() || NOT_NOW.exists()) {
            if (ours) {
                GO.delete();
                TeleLog.note("tele fast: switched off");
            }
            goneAt = 0L;
            return;
        }
        if (!TeleView.isOn()) {
            onAt = 0L;
            return; // an order may stay: ttvlive shows nothing while telemetry is off
        }
        if (onAt == 0L || t < onAt) {
            onAt = t;
        }
        if (TeleNat.running()) {
            came = true;
            goneAt = 0L;
            return;
        }
        if (t - bootAt < AFTER_START || t - onAt < 5000L) {
            return;
        }
        if (!there) {
            // after a ttview.sh by hand, the jar first takes the view back
            if (goneAt == 0L || t < goneAt) {
                goneAt = t;
            }
            if (came && t - goneAt < 8000L) {
                return;
            }
            if (write(GO, ORDER)) {
                orderAt = t;
            }
            return;
        }
        if (!ours) {
            return; // ttview.sh is at work
        }
        if (orderAt == 0L || t < orderAt) {
            orderAt = t;
        }
        if (came) {
            if (!told && t - orderAt > 15000L) {
                told = true;
                TeleLog.note("tele fast: ttvlive is gone, this view draws itself until the MMI restarts");
            }
            return;
        }
        // 3 s: one that already runs takes the order by itself
        if (t - orderAt < 3000L || (starts > 0 && t - startAt < 20000L && t >= startAt)) {
            return;
        }
        if (starts >= 2 || !BIN.exists() || !PACK.exists()) {
            if (!told) {
                told = true;
                TeleLog.note(new StringBuffer("tele fast: ttvlive does not come (").append(starts)
                    .append(" starts), this view draws itself").toString());
            }
            return;
        }
        starts++;
        startAt = t;
        start();
    }

    /** Through sh and into the background: ttvlive has no pipe to us and is not our child. */
    private static void start() {
        try {
            Runtime.getRuntime().exec(new String[] {"/bin/sh", "-c", new StringBuffer(BIN.getPath())
                .append(" -p ").append(PACK.getPath()).append(" -a /mnt/app/root/tt < /dev/null > /dev/null 2>&1 &")
                .toString()}, TeleLayers.ENV);
            TeleLog.note("tele fast: starting ttvlive");
        } catch (Throwable e) {
            TeleLog.note(new StringBuffer("tele fast: start failed ").append(String.valueOf(e)).toString());
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static boolean write(File f, String s) {
        try {
            FileOutputStream o = new FileOutputStream(f);
            o.write(s.concat("\n").getBytes());
            o.close();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }
}
