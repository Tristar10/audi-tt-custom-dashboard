package local.tt;

import java.io.File;

import de.audi.app.sdsmanager.AppSDSManager;
import de.audi.app.sdsmanager.apps.terminalmode.ITerminalModeSDSHandler;

/**
 * v64: a short press of the steering-wheel voice button starts Siri while CarPlay is connected.
 *
 * Stock (SDSHMIListener): a short press starts Audi voice control, a long press starts Siri
 * (SDSHMIListener.handlePTTLong -> terminal mode -> CarPlaySpeechRequestHandler.startSpeechSession,
 * DSICarplay.requestSIRIAction START; release -> STOP).
 *
 * PatchZoom puts a call to shortPress() into SDSHMIListener.handlePTTShort, at the point where the
 * stock code would start an Audi voice session ("Starting session normally"), so every earlier stock
 * case is untouched: an Audi session already running, a pending abort, the wait state, and Siri
 * already active (a short press then ends Siri, as stock). When shortPress() says yes, the patched
 * code does what a long press does - handlePTTLong(), then the long-press release - so the phone
 * gets Siri button down + up, like a short press of a Siri button.
 *
 * Audi voice control instead: /mnt/app/root/tt-voice-audi (kit: sh tt.sh voice audi).
 */
public final class SiriKey {
    private static final File AUDI = new File("/mnt/app/root/tt-voice-audi");
    /** AppSDSManager.getPTTBlocked(): 5 = external speech blocked (stock isExternalSDSBlocked). */
    private static final int EXTERNAL_BLOCKED = 5;

    private SiriKey() {
    }

    /** true: the voice button's short press should start Siri. Never throws. */
    public static boolean shortPress(Object handler, Object manager) {
        try {
            if (AUDI.exists()) {
                RgdBus.note("voice button: Audi voice control (tt-voice-audi)");
                return false;
            }
            if (!(handler instanceof ITerminalModeSDSHandler) || !(manager instanceof AppSDSManager)) {
                RgdBus.note("voice button: no terminal-mode handler, Audi voice control");
                return false;
            }
            ITerminalModeSDSHandler tm = (ITerminalModeSDSHandler) handler;
            if (!tm.isTerminalModeDeviceActive()) {
                return false;
            }
            int blocked = ((AppSDSManager) manager).getPTTBlocked();
            if (blocked == EXTERNAL_BLOCKED) {
                RgdBus.note("voice button: phone speech blocked, Audi voice control");
                return false;
            }
            RgdBus.note("voice button: short press -> Siri");
            return true;
        } catch (Throwable t) {
            RgdBus.note(new StringBuffer("voice button: check failed, Audi voice control: ").append(String.valueOf(t)).toString());
            return false;
        }
    }
}
