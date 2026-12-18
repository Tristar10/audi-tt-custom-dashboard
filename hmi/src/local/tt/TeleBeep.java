package local.tt;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

import de.audi.tghu.navi.app.Navigation;
import de.audi.tghu.navi.app.audio.INaviAudioHandler;
import de.audi.tghu.waveplayer.RingTonePlayer;
import de.audi.tghu.waveplayer.WavePlayer;
import de.audi.tghu.waveplayer.WavePlayerListener;
import de.esolutions.hmi.widgets.audi.base.eal.EALManager;

/**
 * Shift tone probe (tele10, wiki/Telemetry.md): plays one of the head unit's own tones through
 * the stock wave player service (de.audi.tghu.waveplayer.WavePlayer, the one the message chime and
 * the ringtone preview use). Each caller gets its own player client, so the stock users keep
 * theirs. Every state the player reports is logged with the milliseconds since the request, to
 * measure the delay. Java 1.4 library only.
 *
 * tele35: on the car (tele20) every tone this way "finished" in 7-150 ms without a sound: a bare
 * playTone has no audio connection. The stock beeps first get one from the audio manager, wait for
 * it to fade in, then play the system tone and release it. The navigation app does all of that in
 * one call, NaviAudioHandler.requestBeepTone(connection, tone): the POI warning uses (235, 21
 * NAVPOI), the traffic mini map (120, 14 BEEP); the preset-store beep is (120, 17 BEEP_2) through
 * its own handler. navi() uses it; poll() logs the fade-in (isBeepTonePlaying goes true when the
 * tone is started) and the end, in ms since the request, to the frame (33 ms).
 */
final class TeleBeep implements WavePlayerListener {
    private static final TeleBeep LISTENER = new TeleBeep();
    private static final Object LOCK = new Object();
    private static RingTonePlayer system;
    private static RingTonePlayer ring;
    private static long t0;
    private static String what = "-";
    private static INaviAudioHandler navi;
    /** 0 idle, 1 requested (waiting for the fade-in), 2 tone started. */
    private static int naviPhase;

    private TeleBeep() {
    }

    /**
     * which: "system" (default) or "ring"; id: tone id, or -1 for the player's default tone.
     * Returns a line for the log.
     */
    static String play(String which, int id) {
        try {
            RingTonePlayer p = player("ring".equals(which));
            if (p == null) {
                return "tele beep: no wave player service";
            }
            synchronized (LOCK) {
                t0 = System.currentTimeMillis();
                what = new StringBuffer(which).append(' ').append(id < 0 ? "default" : String.valueOf(id)).toString();
            }
            if (id < 0) {
                p.playDefault(RingTonePlayer.PLAY_ONCE);
            } else {
                p.playTone(RingTonePlayer.PLAY_ONCE, id);
            }
            return new StringBuffer("tele beep: requested ").append(what).toString();
        } catch (Throwable t) {
            return new StringBuffer("tele beep failed ").append(String.valueOf(t)).toString();
        }
    }

    /** The navigation app's beep: audio connection, fade-in, system tone, release (stock code). */
    static String navi(int conn, int tone) {
        try {
            Navigation n = Navigation.getInstance();
            INaviAudioHandler h = n == null ? null : n.getNaviAudioHandler();
            if (h == null) {
                return "tele beep navi: no navigation audio handler yet";
            }
            if (h.isBeepTonePlaying()) {
                return "tele beep navi: busy (a navigation beep is still playing)";
            }
            synchronized (LOCK) {
                t0 = System.currentTimeMillis();
                what = new StringBuffer("navi ").append(conn).append(' ').append(tone).toString();
                navi = h;
                naviPhase = 1;
            }
            h.requestBeepTone(conn, tone);
            return new StringBuffer("tele beep: requested ").append(what).toString();
        } catch (Throwable t) {
            synchronized (LOCK) {
                naviPhase = 0;
            }
            return new StringBuffer("tele beep navi failed ").append(String.valueOf(t)).toString();
        }
    }

    /** Every frame: logs when the navigation beep starts (faded in) and ends. */
    static void poll(long now) {
        INaviAudioHandler h;
        int ph;
        long dt;
        String w;
        synchronized (LOCK) {
            h = navi;
            ph = naviPhase;
            dt = now - t0;
            w = what;
        }
        if (ph == 0 || h == null) {
            return;
        }
        boolean playing;
        try {
            playing = h.isBeepTonePlaying();
        } catch (Throwable t) {
            playing = false;
        }
        String msg = null;
        int next = ph;
        if (ph == 1 && playing) {
            msg = "faded in, tone started";
            next = 2;
        } else if (ph == 2 && !playing) {
            msg = "tone ended, connection released";
            next = 0;
        } else if (dt > 5000L) {
            msg = ph == 1 ? "no fade-in within 5 s" : "still playing after 5 s";
            next = 0;
        }
        if (msg != null) {
            synchronized (LOCK) {
                naviPhase = next;
            }
            TeleLog.note(new StringBuffer("tele beep ").append(w).append(": ").append(msg).append(" after ").append(dt)
                .append(" ms").toString());
        }
    }

    static String stop() {
        try {
            if (system != null) {
                system.abort();
            }
            if (ring != null) {
                ring.abort();
            }
            return "tele beep: aborted";
        } catch (Throwable t) {
            return new StringBuffer("tele beep abort failed ").append(String.valueOf(t)).toString();
        }
    }

    private static RingTonePlayer player(boolean wantRing) {
        synchronized (LOCK) {
            if (wantRing ? ring != null : system != null) {
                return wantRing ? ring : system;
            }
        }
        EALManager m = TeleBoot.ealManager();
        if (m == null) {
            return null;
        }
        BundleContext bc = m.getTerminal().getFramework().getBundleCxt();
        ServiceReference r = bc == null ? null : bc.getServiceReference("de.audi.tghu.waveplayer.WavePlayer");
        WavePlayer wp = r == null ? null : (WavePlayer) bc.getService(r);
        if (wp == null) {
            return null;
        }
        RingTonePlayer p = wantRing ? wp.getRingTonePlayer() : (RingTonePlayer) wp.getSystemTonePlayer();
        p.setListener(LISTENER);
        synchronized (LOCK) {
            if (wantRing) {
                ring = p;
            } else {
                system = p;
            }
        }
        return p;
    }

    public void state(int s) {
        TeleLog.note(new StringBuffer("tele beep ").append(what).append(": ").append(name(s)).append(" after ")
            .append(System.currentTimeMillis() - t0).append(" ms").toString());
    }

    public void playToneInfo(int info) {
        TeleLog.note(new StringBuffer("tele beep ").append(what).append(": tone info ").append(info).append(" after ")
            .append(System.currentTimeMillis() - t0).append(" ms").toString());
    }

    private static String name(int s) {
        switch (s) {
            case STATE_PLAYING:
                return "playing";
            case STATE_ABORTED:
                return "aborted";
            case STATE_FINISHED:
                return "finished";
            case STATE_INTERRUPTED:
                return "interrupted";
            default:
                return new StringBuffer("state ").append(s).toString();
        }
    }
}
