package local.tt;

import java.lang.reflect.Field;
import java.util.Hashtable;

import org.dsi.ifc.carvehiclestates.DSICarVehicleStates;
import org.dsi.ifc.carvehiclestates.DSICarVehicleStatesListener;
import org.dsi.ifc.carvehiclestates.DynamicVehicleInfoHighFrequent;
import org.dsi.ifc.carvehiclestates.DynamicVehicleInfoHighFrequentViewOptions;
import org.dsi.ifc.carvehiclestates.DynamicVehicleInfoMidFrequent;
import org.dsi.ifc.carvehiclestates.DynamicVehicleInfoMidFrequentViewOptions;
import org.dsi.ifc.carvehiclestates.DynamicVehicleInfoSCR;
import org.dsi.ifc.carvehiclestates.KeyData;
import org.dsi.ifc.carvehiclestates.OilLevelData;
import org.dsi.ifc.carvehiclestates.SemiStaticDataViewOptions;
import org.dsi.ifc.carvehiclestates.SemiStaticVehicleData;
import org.dsi.ifc.carvehiclestates.VehicleInfoViewOptions;
import org.dsi.ifc.global.CarBCSpeed;
import org.dsi.ifc.global.CarViewOption;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

import de.esolutions.hmi.widgets.audi.base.eal.EALManager;

/**
 * tele45 probe (user 2026-12-03): does the TT feed the head unit the stock "Sport" data (the
 * performance-monitor feed: rpm, boost, power, torque, g, brake pressure, torque split ...)? Log only,
 * nothing on screen. Our own DSICarVehicleStates listener, subscribed like TeleDrive (OSGi
 * DSIListener service + setNotification); no stock class is replaced. Logs every view-option update
 * (which values the car says it supplies), the semi-static data, the high-frequency data at most once
 * a second with its update rate, the mid-frequency data every 5 s; 600 data lines per start at most.
 * The VIN and key attributes are not subscribed.
 */
final class TeleVehicle implements DSICarVehicleStatesListener {
    private static final int[] ATTRS = { 11, 12, 13, 14, 15, 16, 17, 18 };
    private static final Object LOCK = new Object();
    private static TeleVehicle self;
    private static DSICarVehicleStates dsi;
    private static long nextTry;
    private static int tries;
    private static int lines;
    private static long hfAt;
    private static int hfCount;
    private static long mfAt;
    private static long scrAt;
    private static volatile String speed = "?";

    private TeleVehicle() {
    }

    /** tele62: the car's speed as last reported, for TeleMap's log. */
    static String speed() {
        return speed;
    }

    static void poll(long now) {
        synchronized (LOCK) {
            if (dsi != null || tries >= 24 || now < nextTry) {
                return;
            }
            nextTry = now + 5000L;
            tries++;
        }
        try {
            EALManager m = TeleBoot.ealManager();
            BundleContext bc = m == null ? null : m.getTerminal().getFramework().getBundleCxt();
            if (bc == null) {
                return;
            }
            ServiceReference r = bc.getServiceReference("org.dsi.ifc.carvehiclestates.DSICarVehicleStates");
            Object o = r == null ? null : bc.getService(r);
            if (!(o instanceof DSICarVehicleStates)) {
                if (tries == 1 || tries == 24) {
                    TeleLog.note("tele vehicle: DSI service not found yet");
                }
                return;
            }
            boolean reg;
            synchronized (LOCK) {
                reg = self == null;
                if (reg) {
                    self = new TeleVehicle();
                }
            }
            if (reg) {
                Hashtable p = new Hashtable();
                p.put("DEVICE_NAME", "org.dsi.ifc.carvehiclestates.DSICarVehicleStatesListener");
                p.put("DEVICE_INSTANCE", new Integer(0));
                bc.registerService("org.dsi.ifc.base.DSIListener", self, p);
            }
            DSICarVehicleStates d = (DSICarVehicleStates) o;
            d.setNotification(ATTRS, self);
            synchronized (LOCK) {
                dsi = d;
            }
            TeleLog.note("tele vehicle: subscribed to the vehicle states (attributes 11-18)");
        } catch (Throwable e) {
            TeleLog.note(new StringBuffer("tele vehicle: subscribe failed ").append(String.valueOf(e)).toString());
        }
    }

    /** "name=value ..." of an object's public fields (view options: their state; speeds: their value). */
    private static String dump(Object o) {
        if (o == null) {
            return "null";
        }
        StringBuffer b = new StringBuffer();
        try {
            Field[] f = o.getClass().getFields();
            for (int i = 0; i < f.length; i++) {
                if ((f[i].getModifiers() & 8) != 0) { // static (no java.lang.reflect.Modifier on the car)
                    continue;
                }
                Object v = f[i].get(o);
                b.append(f[i].getName()).append('=');
                if (v instanceof CarViewOption) {
                    CarViewOption c = (CarViewOption) v;
                    b.append(c.state).append('/').append(c.reason);
                } else if (v instanceof CarBCSpeed) {
                    CarBCSpeed c = (CarBCSpeed) v;
                    b.append(c.speedValue).append(" u").append(c.speedUnit).append(" s").append(c.speedValueState);
                } else {
                    b.append(String.valueOf(v));
                }
                b.append(' ');
            }
        } catch (Throwable e) {
            b.append("dump failed ").append(String.valueOf(e));
        }
        return b.toString();
    }

    private static void line(String what, Object o, int valid, boolean data) {
        synchronized (LOCK) {
            if (data) {
                if (lines >= 600) {
                    return;
                }
                lines++;
            }
        }
        TeleLog.note(new StringBuffer("tele vehicle ").append(what).append(" (valid ").append(valid).append("): ")
            .append(dump(o)).toString());
    }

    public void updateVehicleInfoViewOptions(VehicleInfoViewOptions o, int v) {
        line("info view options", o, v, false);
    }

    public void updateDynamicVehicleInfoHighFrequentViewOptions(DynamicVehicleInfoHighFrequentViewOptions o, int v) {
        line("high view options", o, v, false);
    }

    public void updateDynamicVehicleInfoMidFrequentViewOptions(DynamicVehicleInfoMidFrequentViewOptions o, int v) {
        line("mid view options", o, v, false);
    }

    public void updateSemiStaticVehicleDataViewOptions(SemiStaticDataViewOptions o, int v) {
        line("static view options", o, v, false);
    }

    public void updateSemiStaticVehicleData(SemiStaticVehicleData o, int v) {
        line("static", o, v, false);
    }

    public void updateDynamicVehicleInfoHighFrequent(DynamicVehicleInfoHighFrequent o, int v) {
        long now = System.currentTimeMillis();
        int n;
        synchronized (LOCK) {
            hfCount++;
            if (now - hfAt < 1000L) {
                return;
            }
            n = hfCount;
            hfCount = 0;
            hfAt = now;
        }
        if (o != null && o.vehicleSpeed != null) {
            speed = String.valueOf(o.vehicleSpeed.speedValue);
        }
        line(new StringBuffer("high, ").append(n).append(" updates").toString(), o, v, true);
    }

    public void updateDynamicVehicleInfoMidFrequent(DynamicVehicleInfoMidFrequent o, int v) {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (now - mfAt < 5000L) {
                return;
            }
            mfAt = now;
        }
        line("mid", o, v, true);
    }

    public void updateDynamicVehicleInfoSCR(DynamicVehicleInfoSCR o, int v) {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (now - scrAt < 30000L) {
                return;
            }
            scrAt = now;
        }
        line("scr", o, v, true);
    }

    public void updateOilLevelViewOption(CarViewOption o, int v) {
    }

    public void updateOilLevelData(OilLevelData o, int v) {
    }

    public void updateVINViewOption(CarViewOption o, int v) {
    }

    public void updateVINData(String s, int v) {
    }

    public void updateKeyViewOption(CarViewOption o, int v) {
    }

    public void updateKeyData(KeyData o, int v) {
    }

    public void updateDrvSchoolSystem(boolean b, int v) {
    }

    public void asyncException(int code, String msg, int rt) {
        TeleLog.note(new StringBuffer("tele vehicle: async exception ").append(code).append(' ').append(msg).toString());
    }
}
