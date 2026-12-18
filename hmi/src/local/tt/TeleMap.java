package local.tt;

import java.io.File;
import java.io.FileOutputStream;

import de.esolutions.hmi.widgets.audi.base.eal.EALManager;
import org.dsi.ifc.map.DSIMapViewerControl;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

/**
 * tele62: lets the stock map rest while ttvlive covers it. Without this the navigation may go on
 * drawing its picture while the car moves, although no layer list shows it (2026-12-16: slow frames on
 * the road, also without the iPhone). Our own calls on the map viewer's DSI service, no stock class is
 * replaced.
 *
 * /tmp/tt-map-rest (ttview.sh writes it, read every 2 s):
 *   none or hide   viewSetVisible(false), what the stock HMI does when the map tab is left (tele63:
 *           the default, it was the frames lost on the road)
 *   freeze  setFrameRateMode(0), "image frozen"
 *   auto    60 s each: nothing, hide, nothing, freeze, and again (one drive compares them)
 *   keep or anything else: the map is left alone, as in tele61
 * The stock HMI switches its map on by itself when the map tab is entered, so the call is repeated
 * every 2 s while the tab shows. When the native view ends the map is switched on again, if need be at
 * the next visit to the tab. /tmp/tt-map-rest.log: a line every 5 s (seconds since ttvlive started, as
 * in ttvlive.log, what is in force, the car's speed).
 *
 * All on the Layers thread. Java 1.4 class library.
 */
final class TeleMap {
    private static final File WANT = new File("/tmp/tt-map-rest");
    private static final File LOG = new File("/tmp/tt-map-rest.log");
    static final int KEEP = 0, HIDE = 1, FREEZE = 2;
    private static final int[] AUTO = { KEEP, HIDE, KEEP, FREEZE };
    private static final String[] NAME = { "keep", "hide", "freeze" };

    private static DSIMapViewerControl map;
    private static int tries;
    private static long nextTry;
    private static String asked = "";
    private static long readAt;
    private static long startAt;
    private static long sentAt;
    private static long logAt;
    private static int now = KEEP;
    private static boolean ran;

    private TeleMap() {
    }

    /** Every 200 ms. up: the native view's lists are in place and it is not going. */
    static void tick(boolean up) {
        long t = System.currentTimeMillis();
        boolean runs = TeleNat.running();
        if (runs && !ran) {
            startAt = t;
            logAt = 0L;
            readAt = 0L;
        }
        ran = runs;
        if (runs && (t - readAt >= 2000L || t < readAt)) {
            readAt = t;
            String l = TeleRef.readLine(WANT);
            asked = l == null ? "" : l.trim();
        }
        int want = up ? wanted(asked, t - startAt) : KEEP;
        boolean shows = TeleBoot.mapShowing();
        if (shows && (want != now || (want != KEEP && (t - sentAt >= 2000L || t < sentAt)))) {
            if (apply(now, want, want != now)) {
                now = want;
            }
            sentAt = t;
        }
        if (runs && asked.length() > 0 && (t - logAt >= 5000L || t < logAt)) {
            logAt = t;
            log(new StringBuffer("").append((t - startAt) / 1000L).append(" s ").append(NAME[now])
                .append(shows ? " map-tab " : " other-tab ").append(up ? "native " : "jar ").append("speed ").append(TeleVehicle.speed())
                .append('\n').toString());
        }
    }

    static int wanted(String s, long ms) {
        if (s.length() == 0 || s.startsWith("hide")) {
            return HIDE;
        }
        if (s.startsWith("freeze")) {
            return FREEZE;
        }
        return s.startsWith("auto") && ms >= 0L ? AUTO[(int) (ms / 60000L % AUTO.length)] : KEEP;
    }

    /** Leaves one state and enters the next; false: the service is not there, look again later. */
    private static boolean apply(int from, int to, boolean note) {
        try {
            DSIMapViewerControl m = viewer();
            if (m == null) {
                return false;
            }
            if (from == HIDE && to != HIDE) {
                m.viewSetVisible(true);
            }
            if (from == FREEZE && to != FREEZE) {
                m.setFrameRateMode(DSIMapViewerControl.FRAMERATEMODE_NORMAL_FRAMERATE);
            }
            if (to == HIDE) {
                m.viewSetVisible(false);
            } else if (to == FREEZE) {
                m.setFrameRateMode(DSIMapViewerControl.FRAMERATEMODE_IMAGE_FROZEN);
            }
            if (note) {
                TeleLog.note(new StringBuffer("tele map: ").append(NAME[from]).append(" -> ").append(NAME[to]).toString());
            }
            return true;
        } catch (Throwable e) {
            TeleLog.note(new StringBuffer("tele map: ").append(String.valueOf(e)).toString());
            map = null;
            return false;
        }
    }

    /** The main map's control service (DEVICE_INSTANCE 0; 1-4 are Google, map in map, cluster). */
    private static DSIMapViewerControl viewer() throws Exception {
        long t = System.currentTimeMillis();
        if (map != null || tries >= 24 || t < nextTry) {
            return map;
        }
        nextTry = t + 5000L;
        tries++;
        EALManager m = TeleBoot.ealManager();
        BundleContext bc = m == null ? null : m.getTerminal().getFramework().getBundleCxt();
        if (bc == null) {
            return null;
        }
        ServiceReference[] rs = bc.getServiceReferences("org.dsi.ifc.map.DSIMapViewerControl", null);
        for (int i = 0; rs != null && i < rs.length; i++) {
            if ("0".equals(String.valueOf(rs[i].getProperty("DEVICE_INSTANCE")))) {
                Object o = bc.getService(rs[i]);
                if (o instanceof DSIMapViewerControl) {
                    map = (DSIMapViewerControl) o;
                    TeleLog.note("tele map: map viewer service found");
                    return map;
                }
            }
        }
        if (tries == 1 || tries == 24) {
            TeleLog.note(new StringBuffer("tele map: no map viewer service 0 among ").append(rs == null ? 0 : rs.length).toString());
        }
        return null;
    }

    private static void log(String s) {
        FileOutputStream f = null;
        try {
            if (LOG.length() < 262144L) {
                f = new FileOutputStream(LOG.getPath(), true);
                f.write(s.getBytes());
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                if (f != null) {
                    f.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
