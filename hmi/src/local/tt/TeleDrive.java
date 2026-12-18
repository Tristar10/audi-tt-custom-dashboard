package local.tt;

import java.util.Hashtable;

import org.dsi.ifc.cardrivingcharacteristics.DSICarDrivingCharacteristics;
import org.dsi.ifc.cardrivingcharacteristics.DSICarDrivingCharacteristicsListener;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

import de.esolutions.hmi.widgets.audi.base.eal.EALManager;

/**
 * tele40: the Audi drive select mode, read straight from the car's DSI service (Charisma). Our own
 * listener class; no stock class is replaced (the stock drive select receivers are class version
 * 49, and overriding those broke navigation). It subscribes the way stock components do: the
 * listener is registered as an OSGi "org.dsi.ifc.base.DSIListener" service with DEVICE_NAME =
 * the listener interface and DEVICE_INSTANCE 0, then setNotification(ATTR_CHARISMAACTIVEPROFILE)
 * on the DSI service. Profiles (stock constants): 1 comfort, 2 auto, 3 dynamic, 5 efficiency,
 * 7 individual, 255 not ready.
 */
final class TeleDrive implements DSICarDrivingCharacteristicsListener {
    static final int DYNAMIC = 3;
    private static final Object LOCK = new Object();
    private static TeleDrive self;
    private static DSICarDrivingCharacteristics dsi;
    private static volatile int profile = -1;
    private static long nextTry;
    private static int tries;

    private TeleDrive() {
    }

    /** The active drive select profile, -1 while unknown. */
    static int profile() {
        return profile;
    }

    static boolean dynamic() {
        return profile == DYNAMIC;
    }

    static String name(int p) {
        switch (p) {
        case 1:
            return "comfort";
        case 2:
            return "auto";
        case 3:
            return "dynamic";
        case 4:
            return "allroad";
        case 5:
            return "efficiency";
        case 6:
            return "race";
        case 7:
            return "individual";
        case 255:
            return "not ready";
        default:
            return p < 0 ? "unknown" : Integer.toString(p);
        }
    }

    static String status() {
        synchronized (LOCK) {
            return new StringBuffer("drive select ").append(name(profile)).append(" (").append(profile)
                .append(dsi != null ? "), subscribed" : "), not subscribed, tries ").append(dsi != null ? "" : Integer.toString(tries))
                .toString();
        }
    }

    /** Called every frame: subscribes once the DSI service is up (tries every 5 s, 24 times). */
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
            ServiceReference r = bc.getServiceReference("org.dsi.ifc.cardrivingcharacteristics.DSICarDrivingCharacteristics");
            Object o = r == null ? null : bc.getService(r);
            if (!(o instanceof DSICarDrivingCharacteristics)) {
                if (tries == 1 || tries == 24) {
                    TeleLog.note("tele drive select: DSI service not found yet");
                }
                return;
            }
            boolean reg;
            synchronized (LOCK) {
                reg = self == null;
                if (reg) {
                    self = new TeleDrive();
                }
            }
            if (reg) {
                Hashtable p = new Hashtable();
                p.put("DEVICE_NAME", "org.dsi.ifc.cardrivingcharacteristics.DSICarDrivingCharacteristicsListener");
                p.put("DEVICE_INSTANCE", new Integer(0));
                bc.registerService("org.dsi.ifc.base.DSIListener", self, p);
            }
            DSICarDrivingCharacteristics d = (DSICarDrivingCharacteristics) o;
            d.setNotification(new int[] { DSICarDrivingCharacteristics.ATTR_CHARISMAACTIVEPROFILE }, self);
            synchronized (LOCK) {
                dsi = d;
            }
            TeleLog.note("tele drive select: subscribed to the active profile");
        } catch (Throwable e) {
            TeleLog.note(new StringBuffer("tele drive select: subscribe failed ").append(String.valueOf(e)).toString());
        }
    }

    public void updateCharismaActiveProfile(int p, int valid) {
        int old = profile;
        if (valid != 1) { // ATTRVALIDFLAG_VALID
            TeleLog.note(new StringBuffer("tele drive select: profile ").append(p).append(" not valid (flag ").append(valid)
                .append(")").toString());
            profile = -1;
            return;
        }
        profile = p;
        if (p != old) {
            TeleLog.note(new StringBuffer("tele drive select: ").append(name(p)).append(" (profile ").append(p).append(")")
                .toString());
        }
    }

    public void asyncException(int code, String msg, int rt) {
        TeleLog.note(new StringBuffer("tele drive select: async exception ").append(code).append(' ').append(msg).toString());
    }

    public void updateSuspensionControlViewOptions(org.dsi.ifc.cardrivingcharacteristics.SuspensionControlViewOptions a0, int a1) {
    }

    public void updateSuspensionControlLiftMode(boolean a0, int a1) {
    }

    public void updateSuspensionControlCarJackMode(boolean a0, int a1) {
    }

    public void updateSuspensionControlTrailerMode(boolean a0, int a1) {
    }

    public void updateSuspensionControlLoadingMode(boolean a0, int a1) {
    }

    public void updateSuspensionControlActiveProfile(int a0, int a1) {
    }

    public void updateSuspensionControlAccessibleAirProfiles(org.dsi.ifc.cardrivingcharacteristics.SuspensionControlAirProfiles a0, int a1) {
    }

    public void updateSuspensionControlAccessibleDRCProfiles(org.dsi.ifc.cardrivingcharacteristics.SuspensionControlDRCProfiles a0, int a1) {
    }

    public void updateSuspensionControlVehicleStatus(int a0, int a1) {
    }

    public void updateSuspensionControlCurrentLevel(int a0, int a1) {
    }

    public void updateSuspensionControlTargetLevel(int a0, int a1) {
    }

    public void updateSuspensionControlHeightInfo(org.dsi.ifc.cardrivingcharacteristics.SuspensionControlHeightInfo a0, int a1) {
    }

    public void updateSuspensionControlOperationMessages(org.dsi.ifc.cardrivingcharacteristics.SuspensionControlOperationMessages a0, int a1) {
    }

    public void updateSuspensionControlSnowChainMode(boolean a0, int a1) {
    }

    public void updateSuspensionControlVehicleStateControl(boolean a0, int a1) {
    }

    public void updateSuspensionControlActiveMode(int a0, boolean a1, int a2) {
    }

    public void updateeABCEasyEntry(boolean a0, int a1) {
    }

    public void updateeABCPitchControl(boolean a0, int a1) {
    }

    public void updateeABCSpecialPosition(boolean a0, int a1) {
    }

    public void updateeABCPreview(int a0, int a1) {
    }

    public void updateeABCPreviewState(org.dsi.ifc.cardrivingcharacteristics.SuspensionControleABCPreview a0, int a1) {
    }

    public void updateSuspensionControlActuatorInfo(org.dsi.ifc.cardrivingcharacteristics.SuspensionControlActuatorInfo a0, int a1) {
    }

    public void updateCharismaViewOptions(org.dsi.ifc.cardrivingcharacteristics.CharismaViewOptions a0, int a1) {
    }

    public void updateCharismaActiveOperationMode(int a0, int a1) {
    }

    public void updateCharismaListUpdateInfo(org.dsi.ifc.cardrivingcharacteristics.CharismaListUpdateInfo a0, int a1) {
    }

    public void updateCharismaContent(int a0, int a1) {
    }

    public void updateCharismaTrailerDetection(boolean a0, int a1) {
    }

    public void updateCharismaTrailerSetting(boolean a0, int a1) {
    }

    public void updateCharismaProgButton(org.dsi.ifc.cardrivingcharacteristics.CharismaProgButton a0, int a1) {
    }

    public void responseCharismaListWithOptionMask(int a0, int a1, int a2, org.dsi.ifc.cardrivingcharacteristics.CharismaSetupTableWithOptionMask[] a3) {
    }

    public void responseCharismaListWithoutOptionMask(int a0, int a1, int a2, org.dsi.ifc.cardrivingcharacteristics.CharismaSetupTableWithoutOptionMask[] a3) {
    }

    public void requestCharismaPopup(int a0) {
    }

    public void acknowledgeCharismaPopup(int a0) {
    }

    public void acknowledgeCharismaSetFactoryDefault(boolean a0) {
    }

    public void updateCharismaSound(boolean a0, int a1) {
    }

    public void updateTADViewOptions(org.dsi.ifc.cardrivingcharacteristics.TADViewOptions a0, int a1) {
    }

    public void updateTADContent(int a0, int a1) {
    }

    public void requestTADPopup(int a0) {
    }

    public void acknowledgeTADPopup(int a0) {
    }

    public void acknowledgeTADSetFactoryDefault(boolean a0) {
    }

    public void acknowledgeTADMaxMinAngleReset(boolean a0) {
    }

    public void updateTADVehicleInfo(org.dsi.ifc.cardrivingcharacteristics.TADVehicleInfo a0, int a1) {
    }

    public void updateTADCurrentRollAngle(float a0, int a1) {
    }

    public void updateTADCurrentPitchAngle(float a0, int a1) {
    }

    public void updateTADPosMaxRollAngle(float a0, int a1) {
    }

    public void updateTADNegMaxRollAngle(float a0, int a1) {
    }

    public void updateTADPosMaxPitchAngle(float a0, int a1) {
    }

    public void updateTADNegMaxPitchAngle(float a0, int a1) {
    }

    public void updateSpoilerViewOptions(org.dsi.ifc.cardrivingcharacteristics.SpoilerViewOptions a0, int a1) {
    }

    public void updateSpoilerPositionSelection(int a0, int a1) {
    }

    public void updateSpoilerState(org.dsi.ifc.cardrivingcharacteristics.SpoilerState a0, int a1) {
    }

    public void updateSpoilerActuation(boolean a0, int a1) {
    }

    public void updateSpoilerMessages(int a0, int a1) {
    }

    public void updateSpoilerSystemOnOff(boolean a0, int a1) {
    }

    public void acknowledgeSpoilerSetFactoryDefault(boolean a0) {
    }

    public void updateSoundViewOptions(org.dsi.ifc.cardrivingcharacteristics.SoundViewOptions a0, int a1) {
    }

    public void updateSoundStyle(int a0, int a1) {
    }

    public void updateSoundSystemOnOff(boolean a0, int a1) {
    }

    public void updateSoundOnOff(boolean a0, int a1) {
    }

    public void acknowledgeSoundSetFactoryDefault(boolean a0) {
    }
}
