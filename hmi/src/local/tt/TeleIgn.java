package local.tt;

import java.util.Hashtable;

import org.dsi.ifc.powermanagement.ClampSignal;
import org.dsi.ifc.powermanagement.DSIPowerManagement;
import org.dsi.ifc.powermanagement.DSIPowerManagementListener;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

import de.esolutions.hmi.widgets.audi.base.eal.EALManager;

/**
 * tele66: the ignition (terminal 15), so that the whole start animation plays once per ignition even when
 * the MMI stayed up during a short stop. A listener of its own for the one attribute, subscribed like
 * TeleVehicle; it only listens. Without the signal the MMI's start counts as the ignition.
 */
final class TeleIgn implements DSIPowerManagementListener {
    private static TeleIgn self;
    private static boolean done;
    private static long nextTry;
    private static int tries;
    private static boolean known;
    private static boolean on15;
    private static long offAt;
    private static volatile boolean off;

    private TeleIgn() {
    }

    /** The car says the ignition is off. */
    static boolean off() {
        return off;
    }

    /** Tick thread. */
    static void poll(long now) {
        if (done || tries >= 24 || (now < nextTry && nextTry - now < 10000L)) {
            return;
        }
        nextTry = now + 5000L;
        tries++;
        try {
            EALManager m = TeleBoot.ealManager();
            BundleContext bc = m == null ? null : m.getTerminal().getFramework().getBundleCxt();
            ServiceReference r = bc == null ? null : bc.getServiceReference("org.dsi.ifc.powermanagement.DSIPowerManagement");
            Object o = r == null ? null : bc.getService(r);
            if (!(o instanceof DSIPowerManagement)) {
                if (tries == 24) {
                    TeleLog.note("tele ignition: no signal, the MMI's start counts");
                }
                return;
            }
            if (self == null) {
                self = new TeleIgn();
                Hashtable p = new Hashtable();
                p.put("DEVICE_NAME", "org.dsi.ifc.powermanagement.DSIPowerManagementListener");
                p.put("DEVICE_INSTANCE", new Integer(0));
                bc.registerService("org.dsi.ifc.base.DSIListener", self, p);
            }
            ((DSIPowerManagement) o).setNotification(new int[] {DSIPowerManagement.ATTR_CLAMPSIGNAL}, self);
            done = true;
            TeleLog.note("tele ignition: subscribed");
        } catch (Throwable e) {
            TeleLog.note(new StringBuffer("tele ignition: subscribe failed ").append(String.valueOf(e)).toString());
        }
    }

    public void updateClampSignal(ClampSignal c, int valid) {
        if (c != null && valid == ATTRVALIDFLAG_VALID) {
            signal(c.clamp15, System.currentTimeMillis());
        }
    }

    static synchronized void signal(boolean v, long now) {
        if (known && v == on15) {
            return;
        }
        boolean was = known;
        known = true;
        on15 = v;
        off = !v;
        TeleLog.note(v ? "tele ignition: on" : "tele ignition: off");
        if (!v) {
            offAt = now;
        } else if (was && (now - offAt >= 2000L || now < offAt)) { // not a dip while the engine cranks
            TeleStart.ignition();
        }
    }

    public void updatePowerManagementState(int a, int b, int v) {
    }

    public void updatePowerManagementStateRight(int a, int b, int v) {
    }

    public void updateBEMState(int a, int v) {
    }

    public void updateTelMaxPopup(boolean a, int v) {
    }

    public void updateTStandbyPopup(boolean a, int v) {
    }

    public void updateRVCActive(boolean a, int v) {
    }

    public void updateChildLockState(int a, int v) {
    }

    public void updateLastOn(int a, int v) {
    }

    public void updateSplashScreenAnimation(int a, int v) {
    }

    public void asyncException(int code, String msg, int rt) {
        TeleLog.note(new StringBuffer("tele ignition: async exception ").append(code).append(' ').append(msg).toString());
    }
}
