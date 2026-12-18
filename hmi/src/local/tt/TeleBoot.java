package local.tt;

import de.esolutions.hmi.widgets.audi.base.eal.EALManager;

/**
 * The dashboard-only jar's two hooks into the stock HMI (tools/PatchDash.java) and what they tell
 * the dashboard. These replace the parts of the CarPlay jar the dashboard used to lean on
 * (ZoomGate, TtPanel, RgdBus):
 *
 * - DisplayManagerEvo.setupKDKBackground(skin, ...) runs once at MMI start: skin() starts the
 *   dashboard (TeleView) and the layer-list thread (TeleLayers).
 * - static AnimationMIB2HighSport.setViewSize(eal, layout, small) runs at MMI start and on every
 *   large/small cockpit view change: stage() keeps the cockpit's EALManager and the view size.
 *
 * Both hooks only look; the stock body always runs afterwards. Java 1.4 class library.
 */
public final class TeleBoot {
    private static final Object LOCK = new Object();
    private static boolean started;
    private static EALManager eal;
    /** 1 small view, 0 large, -1 not reported yet. */
    private static volatile int smallState = -1;
    private static volatile boolean mapShowing;

    private TeleBoot() {
    }

    /** Patched DisplayManagerEvo.setupKDKBackground: starts the dashboard once per HMI lifetime. */
    public static void skin(int skin) {
        synchronized (LOCK) {
            if (started) {
                return;
            }
            started = true;
        }
        TeleLog.note(new StringBuffer("dash start (skin ").append(skin).append(")").toString());
        try {
            TeleView.start();
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("dash: view start failed ").append(String.valueOf(t)).toString());
        }
        TeleLayers.start();
    }

    /** Patched AnimationMIB2HighSport.setViewSize(eal, layout, small). */
    public static void stage(Object o, boolean small) {
        try {
            if (o instanceof EALManager) {
                boolean first;
                synchronized (LOCK) {
                    first = eal == null;
                    eal = (EALManager) o;
                }
                if (first) {
                    TeleLog.note("dash: eal from setViewSize");
                }
            }
        } catch (Throwable ignored) {
        }
        int v = small ? 1 : 0;
        if (smallState != v) {
            smallState = v;
            TeleLog.note(small ? "dash: small view" : "dash: large view");
        }
    }

    /** True while the cockpit shows the small view. */
    public static boolean small() {
        return smallState == 1;
    }

    /** The cockpit's EALManager (from setViewSize, or found through the map controller). */
    static EALManager ealManager() {
        synchronized (LOCK) {
            if (eal != null) {
                return eal;
            }
        }
        try {
            java.lang.reflect.Field f = Class.forName(
                "de.esolutions.hmi.widgets.audi.evo.high.widgets.CombiMapController").getDeclaredField("hmiService");
            f.setAccessible(true);
            Object svc = f.get(null);
            if (svc instanceof de.audi.tghu.hmi.evo.IHMIServiceEvo) {
                Object t = ((de.audi.tghu.hmi.evo.IHMIServiceEvo) svc).getHMITerminal(0);
                if (t instanceof de.esolutions.hmi.widgets.audi.base.eal.HMITerminalEAL) {
                    EALManager m = ((de.esolutions.hmi.widgets.audi.base.eal.HMITerminalEAL) t).getEALManager();
                    synchronized (LOCK) {
                        eal = m;
                    }
                    TeleLog.note("dash: eal from hmiService");
                    return m;
                }
            }
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("dash: no eal: ").append(String.valueOf(t)).toString());
        }
        return null;
    }

    /** The cockpit shows the map: display context 10, or 89 (10 + 79 while the stock banner is up). */
    public static boolean mapShowing() {
        try {
            EALManager m = ealManager();
            if (m != null) {
                int ctx = m.getTerminal().getFramework().getHMIService().getDisplayManager().getCurrentContextID(0);
                int base = ctx >= 79 && ctx <= 157 ? ctx - 79 : ctx;
                mapShowing = base == 10;
            }
        } catch (Throwable ignored) {
        }
        return mapShowing;
    }
}
