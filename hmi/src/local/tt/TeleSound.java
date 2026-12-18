package local.tt;

import java.util.Hashtable;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

import de.audi.atip.audio.HMIAudioService;
import de.audi.atip.audio.HMIAudioServiceListener;
import de.audi.atip.interapp.tts.TTSService;
import de.audi.tghu.waveplayer.RingTonePlayer;
import de.audi.tghu.waveplayer.WavePlayer;
import de.audi.tghu.waveplayer.WavePlayerImpl;
import de.audi.tghu.waveplayer.WavePlayerListener;
import de.esolutions.hmi.widgets.audi.base.eal.EALManager;

/**
 * Sound lab (tele36, wiki/Telemetry.md "Shift tone"): every way the head unit can make a shift cue,
 * each logged with its delay, so one parked session (sh tt.sh tele soundlab) shows which is heard.
 *
 * The stock beeps (radio preset store, POI warning, traffic map) all do the same: get an audio
 * connection from the audio manager (HMIAudioService of their audio client), wait for fadedIn, play
 * a system tone (WavePlayer), release the connection when the tone ends. A bare playTone without a
 * connection (tele10) ends in a few ms without a sound. Routes tried here:
 *   own CLIENT CONN TONE    our own connection (requestAndFadeToConnection), then the tone, release
 *   own2 CLIENT CONN TONE   the same with requestConnection, fadeToConnection on startConnection
 *                           (exactly the preset-store BeepHandler: touchpad 120 17)
 *   hold CLIENT CONN        connection only, kept faded in (up to 30 s): tap TONE [ring] plays at once,
 *                           release ends it. The shift tone can hold it near the shift point.
 *   ring CLIENT CONN TONE MS  a ringtone (real sound file) on our connection, stopped after MS
 *   tts TEXT                the head unit's text to speech (TTSService.speak)
 *   clients                 lists the audio clients and TTS services found
 * Our listener is registered as an OSGi HMIAudioServiceListener service with AUDIO_CLIENT_ID, the same
 * way the stock clients do (the audio manager keeps several listeners per client and calls them all;
 * we only act on the connection we asked for). Every request is released again, on the tone's end or
 * a timeout. Native wave player answers come through wp*() (PatchZoom.patchWaveSpy).
 *
 * Java 1.4 class library only (no class literals: the classes are rewritten to version 46).
 */
public final class TeleSound implements HMIAudioServiceListener, WavePlayerListener {
    private static final Object LOCK = new Object();
    /** Integer client -> TeleSound listener registered for it. */
    private static final Hashtable LISTENERS = new Hashtable();
    private static final TeleSound SYS_LISTENER = new TeleSound(-1);
    private static final TeleSound RING_LISTENER = new TeleSound(-2);

    private static final int IDLE = 0;
    private static final int OWN = 1;
    private static final int HOLD = 2;
    private static final int RING = 3;
    /** tele53 lab: ringtone repeating on a started, not faded-in connection; "unmute" fades it in. */
    private static final int PRE = 4;
    /** tele54: the quiet shift sound (PRE's way, owned by the shift logic, no time limit while armed). */
    private static final int QUIET = 5;
    private static boolean preStarted;
    private static long tUnmute;

    private static int mode = IDLE;
    /** 1 requested, 2 faded in (tone requested, or held). */
    private static int phase;
    private static boolean twoStep;
    private static int aClient;
    private static int aConn;
    private static int aTone;
    private static int aMs;
    private static HMIAudioService aSvc;
    private static long t0;
    private static long tFade;
    private static long tTap;
    private static long stopRingAt;
    private static boolean tonePlayed;
    /** tele39: a ringtone repeating on the held connection (the shift sound), until loopStop. */
    private static boolean looping;
    /** tele40: keep the held connection past the 30 s limit (armed: Tiptronic + Dynamic). */
    private static boolean keep;

    static void keep(boolean k) {
        synchronized (LOCK) {
            keep = k;
        }
    }
    private static String what = "-";
    private static RingTonePlayer sys;
    private static RingTonePlayer ring;
    private static WavePlayerImpl impl;

    private final int client;

    private TeleSound(int client) {
        this.client = client;
    }

    // ---- commands (from TeleView.beepCmd, file /tmp/tt-tele-beep) ----

    static String cmd(String verb, java.util.StringTokenizer t) {
        try {
            if (verb.equals("clients")) {
                return clients();
            }
            if (verb.equals("release")) {
                return release("released");
            }
            if (verb.equals("tap")) {
                int tone = num(t, 17);
                boolean r = t.hasMoreTokens() && t.nextToken().equals("ring");
                return tap(tone, r);
            }
            if (verb.equals("pre")) {
                // tele53: pre [CLIENT [CONN [TONE]]], default the shift sound's 5 87 8
                int pc = client(t.hasMoreTokens() ? t.nextToken() : "5");
                int pn = num(t, 87);
                return start(PRE, true, pc, pn, num(t, 8), 0);
            }
            if (verb.equals("unmute")) {
                return unmute();
            }
            if (verb.equals("tts")) {
                StringBuffer s = new StringBuffer();
                while (t.hasMoreTokens()) {
                    if (s.length() > 0) {
                        s.append(' ');
                    }
                    s.append(t.nextToken());
                }
                return tts(s.length() > 0 ? s.toString() : "Shift");
            }
            int cl = client(t.hasMoreTokens() ? t.nextToken() : "touchpad");
            int conn = num(t, 120);
            if (verb.equals("hold")) {
                return start(HOLD, false, cl, conn, 0, 0);
            }
            int tone = num(t, verb.equals("ring") ? 0 : 17);
            if (verb.equals("ring")) {
                return start(RING, false, cl, conn, tone, num(t, 300));
            }
            return start(OWN, verb.equals("own2"), cl, conn, tone, 0);
        } catch (Throwable e) {
            return new StringBuffer("tele sound ").append(verb).append(" failed ").append(String.valueOf(e)).toString();
        }
    }

    /** The shift tone's hold mode: fade the connection in ahead of the shift point. */
    static boolean held(int cl, int conn) {
        synchronized (LOCK) {
            return mode == HOLD && aClient == cl && aConn == conn;
        }
    }

    static String hold(int cl, int conn) {
        return start(HOLD, false, cl, conn, 0, 0);
    }

    static String tap(int tone, boolean useRing) {
        RingTonePlayer p;
        synchronized (LOCK) {
            if (mode != HOLD) {
                return "tele sound tap: nothing held (sh tt.sh tele beep hold CLIENT CONN first)";
            }
            if (phase != 2) {
                return new StringBuffer("tele sound tap: ").append(what).append(" not faded in yet (")
                    .append(System.currentTimeMillis() - t0).append(" ms)").toString();
            }
            tTap = System.currentTimeMillis();
            aTone = tone;
        }
        p = player(useRing);
        if (p == null) {
            return "tele sound tap: no wave player";
        }
        p.playTone(RingTonePlayer.PLAY_ONCE, tone);
        if (useRing) {
            synchronized (LOCK) {
                stopRingAt = tTap + 300L;
            }
        }
        return new StringBuffer("tele sound tap ").append(useRing ? "ring " : "").append(tone).append(" on held ")
            .append(what).toString();
    }

    /**
     * tele39 shift sound: the ringtone TONE (a WAV in /mnt/app/hb/ringtones, see tt.sh tele shiftsound)
     * repeating on the held connection. Null while the connection is not faded in yet (try again next
     * frame), else a line for the log.
     */
    /** tele53 lab: fade the pre connection in (the ringtone is already repeating on it). */
    static String unmute() {
        HMIAudioService s;
        int conn;
        synchronized (LOCK) {
            if (mode != PRE && mode != QUIET) {
                return "tele sound unmute: no pre test running (sh tt.sh tele beep pre first)";
            }
            if (!preStarted) {
                return "tele sound unmute: the connection has not started yet";
            }
            if (phase == 2 || tUnmute != 0) {
                return "tele sound unmute: already faded in or requested";
            }
            tUnmute = System.currentTimeMillis();
            s = aSvc;
            conn = aConn;
        }
        s.fadeToConnection(conn);
        return new StringBuffer("tele sound unmute: fade requested on ").append(what).toString();
    }

    static String loopStart(int tone) {
        synchronized (LOCK) {
            if (mode != HOLD || phase != 2 || looping) {
                return null;
            }
            looping = true;
            tTap = System.currentTimeMillis();
            aTone = tone;
            stopRingAt = 0;
        }
        RingTonePlayer p = player(true);
        if (p == null) {
            synchronized (LOCK) {
                looping = false;
            }
            return "tele sound loop: no wave player";
        }
        p.playTone(RingTonePlayer.PLAY_REPEATEDLY, tone);
        return new StringBuffer("tele sound loop: ringtone ").append(tone).append(" repeating on ").append(what).toString();
    }

    /** tele54 quiet shift sound: request only; the ringtone repeats silently once the connection starts. */
    static String quietArm(int cl, int conn, int tone) {
        return start(QUIET, true, cl, conn, tone, 0);
    }

    static boolean quietArmed(int cl, int conn) {
        synchronized (LOCK) {
            return mode == QUIET && aClient == cl && aConn == conn;
        }
    }

    /** True once the quiet sound has been faded in (it is loud). */
    static boolean quietLoud() {
        synchronized (LOCK) {
            return mode == QUIET && tUnmute != 0;
        }
    }

    /** At the shift point: fade the quiet sound in. Null while not ready (tried again on the next frame). */
    static String quietUp() {
        synchronized (LOCK) {
            if (mode != QUIET || !preStarted || tUnmute != 0) {
                return null;
            }
        }
        return unmute();
    }

    /** Below the shift point: stop and release; the shift logic arms it again (silent) on the next frame. */
    static String quietDown() {
        synchronized (LOCK) {
            if (mode != QUIET) {
                return null;
            }
        }
        return release("quiet shift sound stopped");
    }

    /** tele54: the shift sound's own ringtone loop (on its held connection), not a lab test's. */
    static boolean shiftLooping() {
        synchronized (LOCK) {
            return looping && mode == HOLD;
        }
    }

    static String shiftLoopStop() {
        synchronized (LOCK) {
            if (mode != HOLD) {
                return null;
            }
        }
        return loopStop();
    }

    static boolean looping() {
        synchronized (LOCK) {
            return looping;
        }
    }

    static String loopStop() {
        RingTonePlayer p;
        long dt;
        synchronized (LOCK) {
            if (!looping) {
                return null;
            }
            looping = false;
            p = ring;
            dt = System.currentTimeMillis() - tTap;
        }
        try {
            if (p != null) {
                p.abort();
            }
        } catch (Throwable e) {
            return new StringBuffer("tele sound loop: stop failed ").append(String.valueOf(e)).toString();
        }
        return new StringBuffer("tele sound loop: stopped after ").append(dt).append(" ms").toString();
    }

    static String release(String why) {
        String ls = loopStop();
        if (ls != null) {
            TeleLog.note(ls);
        }
        HMIAudioService s;
        int conn;
        String w;
        long dt;
        synchronized (LOCK) {
            if (mode == IDLE) {
                return "tele sound: nothing to release";
            }
            s = aSvc;
            conn = aConn;
            w = what;
            dt = System.currentTimeMillis() - t0;
            mode = IDLE;
            phase = 0;
            aSvc = null;
        }
        try {
            if (s != null) {
                s.releaseConnection(conn);
            }
        } catch (Throwable e) {
            return new StringBuffer("tele sound ").append(w).append(": release failed ").append(String.valueOf(e)).toString();
        }
        return new StringBuffer("tele sound ").append(w).append(": ").append(why).append(", connection released after ")
            .append(dt).append(" ms").toString();
    }

    private static String start(int m, boolean two, int cl, int conn, int tone, int ms) {
        if (mode != IDLE) {
            TeleLog.note(release("replaced by the next test"));
        }
        HMIAudioService s = service(cl);
        if (s == null) {
            return new StringBuffer("tele sound: no audio service for client ").append(cl).append(" yet (").append(clients())
                .append(")").toString();
        }
        StringBuffer w = new StringBuffer(m == OWN ? (two ? "own2 " : "own ") : m == HOLD ? "hold " : m == PRE ? "pre "
            : m == QUIET ? "quiet " : "ring ");
        w.append(cl).append(' ').append(conn);
        if (m != HOLD) {
            w.append(' ').append(tone);
        }
        if (m == RING) {
            w.append(' ').append(ms).append("ms");
        }
        if (m != HOLD) {
            player(m == RING || m == PRE || m == QUIET); // listener in place before the tone
        }
        synchronized (LOCK) {
            mode = m;
            twoStep = two;
            phase = 1;
            aClient = cl;
            aConn = conn;
            aTone = tone;
            aMs = ms;
            aSvc = s;
            t0 = System.currentTimeMillis();
            tFade = 0;
            tTap = 0;
            stopRingAt = 0;
            tonePlayed = false;
            preStarted = false;
            tUnmute = 0;
            what = w.toString();
        }
        if (two) {
            s.requestConnection(conn);
        } else {
            s.requestAndFadeToConnection(conn);
        }
        return new StringBuffer("tele sound: requested ").append(what).append(two ? " (request, fade on start)" : "")
            .toString();
    }

    /** Every frame (TeleView): timeouts, the ringtone stop. */
    static void poll(long now) {
        String msg = null;
        RingTonePlayer stopRing = null;
        synchronized (LOCK) {
            if (stopRingAt != 0 && now >= stopRingAt) {
                stopRingAt = 0;
                stopRing = ring;
            }
            if (mode != IDLE) {
                long dt = now - t0;
                boolean pq = mode == PRE || mode == QUIET;
                if (mode == PRE && dt > 60000L) {
                    msg = "pre test 60 s limit";
                } else if (pq && tUnmute != 0 && phase == 1 && now - tUnmute > 5000L) {
                    msg = "no fade-in within 5 s of unmute"; // tele54: timed from the unmute, not the start
                } else if (phase == 1 && dt > 5000L && !(pq && preStarted)) {
                    msg = pq && !preStarted ? "no start within 5 s" : "no fade-in within 5 s";
                } else if (mode == QUIET && tUnmute == 0 && dt > 60000L && !keep) {
                    msg = "quiet 60 s (limit, armed again when needed)";
                } else if (mode == HOLD && dt > 30000L && !looping && !keep) {
                    msg = "held 30 s (limit)";
                } else if (mode != HOLD && !pq && phase == 2 && now - tFade > 6000L) {
                    msg = tonePlayed ? "tone did not end within 6 s" : "tone never started within 6 s";
                }
            }
        }
        if (stopRing != null) {
            try {
                stopRing.abort();
                TeleLog.note("tele sound: ringtone stopped");
            } catch (Throwable ignored) {
                // logged by the player state
            }
        }
        if (msg != null) {
            TeleLog.note(release(msg));
        }
    }

    // ---- audio manager callbacks (our client listeners) ----

    public void updateAMAvailable(boolean available) {
        TeleLog.note(new StringBuffer("tele sound client ").append(client).append(": audio manager ")
            .append(available ? "available" : "not available").toString());
    }

    public void startConnection(int conn, int arg) {
        HMIAudioService fade = null;
        String line;
        int preTone = -1;
        synchronized (LOCK) {
            if (!mine(conn)) {
                return;
            }
            line = event("started", arg);
            if (mode == PRE || mode == QUIET) {
                // tele53 lab / tele54 quiet shift sound: play now, fade in only on "unmute"
                if (phase == 1 && !preStarted) {
                    preStarted = true;
                    looping = true;
                    tTap = System.currentTimeMillis();
                    preTone = aTone;
                }
            } else if (twoStep && phase == 1) {
                fade = aSvc;
            }
        }
        TeleLog.note(line);
        if (fade != null) {
            fade.fadeToConnection(conn);
        }
        if (preTone >= 0) {
            RingTonePlayer p = player(true);
            if (p == null) {
                TeleLog.note(release("no wave player"));
                return;
            }
            p.playTone(RingTonePlayer.PLAY_REPEATEDLY, preTone);
            TeleLog.note(new StringBuffer("tele sound ").append(what).append(": ringtone ").append(preTone)
                .append(" repeating on the started, not faded-in connection (silent until faded in)").toString());
        }
    }

    public void fadedIn(int conn, int arg) {
        int m;
        int tone;
        String line;
        synchronized (LOCK) {
            if (!mine(conn) || phase != 1) {
                return;
            }
            phase = 2;
            tFade = System.currentTimeMillis();
            line = event("faded in", arg);
            if ((mode == PRE || mode == QUIET) && tUnmute != 0) {
                line = new StringBuffer(line).append(", ").append(tFade - tUnmute).append(" ms after unmute").toString();
            }
            m = mode;
            tone = aTone;
        }
        TeleLog.note(line);
        if (m == OWN || m == RING) {
            RingTonePlayer p = player(m == RING);
            if (p == null) {
                TeleLog.note(release("no wave player"));
                return;
            }
            p.playTone(RingTonePlayer.PLAY_ONCE, tone);
            if (m == RING) {
                synchronized (LOCK) {
                    stopRingAt = System.currentTimeMillis() + aMs;
                }
            }
        }
    }

    public void stopConnection(int conn, int arg) {
        report(conn, "stopped", arg);
    }

    public void pauseConnection(int conn, int arg) {
        report(conn, "paused", arg);
    }

    public void errorConnection(int conn, int arg, int err) {
        boolean m;
        synchronized (LOCK) {
            m = mine(conn);
        }
        if (m) {
            TeleLog.note(new StringBuffer("tele sound ").append(what).append(": ERROR ").append(err).append(" (arg ")
                .append(arg).append(") after ").append(System.currentTimeMillis() - t0).append(" ms").toString());
            TeleLog.note(release("error"));
        }
    }

    public void updateVolumeLock(int a, int b, boolean c) {
    }

    private boolean mine(int conn) {
        return mode != IDLE && client == aClient && conn == aConn;
    }

    private void report(int conn, String ev, int arg) {
        String line = null;
        synchronized (LOCK) {
            if (mine(conn)) {
                line = event(ev, arg);
            }
        }
        if (line != null) {
            TeleLog.note(line);
        }
    }

    private static String event(String ev, int arg) {
        return new StringBuffer("tele sound ").append(what).append(": ").append(ev).append(" (arg ").append(arg)
            .append(") after ").append(System.currentTimeMillis() - t0).append(" ms").toString();
    }

    // ---- tone player callbacks (SYS_LISTENER / RING_LISTENER) ----

    public void state(int s) {
        long now = System.currentTimeMillis();
        String line;
        boolean done;
        synchronized (LOCK) {
            StringBuffer b = new StringBuffer("tele sound ").append(client == -1 ? "system" : "ring").append(" tone ")
                .append(aTone).append(": ").append(name(s)).append(" after ").append(now - t0).append(" ms");
            if (tFade != 0) {
                b.append(" (").append(now - tFade).append(" ms after fade-in");
                if (tTap != 0) {
                    b.append(", ").append(now - tTap).append(" ms after tap");
                }
                b.append(')');
            }
            line = b.toString();
            if (s == STATE_PLAYING) {
                tonePlayed = true;
            }
            done = s != STATE_PLAYING && (mode == OWN || mode == RING) && phase == 2;
        }
        TeleLog.note(line);
        if (done) {
            TeleLog.note(release("tone ended"));
        }
    }

    public void playToneInfo(int info) {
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

    // ---- native wave player answers (PatchZoom.patchWaveSpy), never throw ----

    public static void wpTrigger(Object self, int m) {
        String[] l = { "START", "REPEAT", "ABORT", "STARTED", "STOPPED", "ABORTED", "ERROR_BUSY", "ERROR_NOT_POSSIBLE",
            "ERROR_REGISTRATION_MISSING", "ERROR_INTERNAL" };
        wp(self, new StringBuffer("audioTriggerResponse ").append(m >= 0 && m < l.length ? l[m] : String.valueOf(m)).toString());
    }

    public static void wpSetPlayTone(Object self, int r) {
        wp(self, new StringBuffer("setPlayTone ").append(r == 0 ? "ok" : r == 1 ? "INVALID TONE ID" : String.valueOf(r))
            .toString());
    }

    public static void wpAudioRequest(Object self, int st, int valid) {
        wp(self, new StringBuffer("audio state ").append(st == 0 ? "ACTIVE" : st == 1 ? "IDLE" : String.valueOf(st))
            .append(valid == 1 ? "" : " (invalid)").toString());
    }

    public static void wpAsync(Object self, int code, String msg, int req) {
        wp(self, new StringBuffer("asyncException ").append(code).append(" request ").append(req).append(' ')
            .append(String.valueOf(msg)).toString());
    }

    private static void wp(Object self, String s) {
        try {
            String w = "?";
            WavePlayerImpl i = wavePlayer();
            if (i != null) {
                w = self == i.getSystemToneListener() ? "system" : self == i.getRingToneListener() ? "ring" : "?";
            }
            long dt;
            synchronized (LOCK) {
                dt = System.currentTimeMillis() - t0;
            }
            TeleLog.note(new StringBuffer("tele sound wave ").append(w).append(": ").append(s).append(" (")
                .append(dt).append(" ms after the last request)").toString());
        } catch (Throwable ignored) {
            // logging only
        }
    }

    // ---- services ----

    private static BundleContext context() {
        EALManager m = TeleBoot.ealManager();
        return m == null ? null : m.getTerminal().getFramework().getBundleCxt();
    }

    private static WavePlayerImpl wavePlayer() {
        synchronized (LOCK) {
            if (impl != null) {
                return impl;
            }
        }
        BundleContext bc = context();
        ServiceReference r = bc == null ? null : bc.getServiceReference("de.audi.tghu.waveplayer.WavePlayer");
        Object o = r == null ? null : bc.getService(r);
        WavePlayerImpl i = o instanceof WavePlayerImpl ? (WavePlayerImpl) o : null;
        synchronized (LOCK) {
            impl = i;
        }
        return i;
    }

    private static RingTonePlayer player(boolean wantRing) {
        synchronized (LOCK) {
            RingTonePlayer p = wantRing ? ring : sys;
            if (p != null) {
                return p;
            }
        }
        BundleContext bc = context();
        ServiceReference r = bc == null ? null : bc.getServiceReference("de.audi.tghu.waveplayer.WavePlayer");
        WavePlayer wp = r == null ? null : (WavePlayer) bc.getService(r);
        if (wp == null) {
            return null;
        }
        RingTonePlayer p = wantRing ? wp.getRingTonePlayer() : (RingTonePlayer) wp.getSystemTonePlayer();
        p.setListener(wantRing ? RING_LISTENER : SYS_LISTENER);
        synchronized (LOCK) {
            if (wantRing) {
                ring = p;
            } else {
                sys = p;
            }
        }
        return p;
    }

    /** Our listener for that client (registered once), then the client's HMIAudioService. */
    private static HMIAudioService service(int cl) {
        BundleContext bc = context();
        if (bc == null) {
            return null;
        }
        Integer id = new Integer(cl);
        boolean reg;
        synchronized (LOCK) {
            reg = LISTENERS.get(id) == null;
            if (reg) {
                LISTENERS.put(id, new TeleSound(cl));
            }
        }
        if (reg) {
            Hashtable p = new Hashtable();
            p.put(HMIAudioService.AUDIO_CLIENT_ID, id);
            bc.registerService("de.audi.atip.audio.HMIAudioServiceListener", LISTENERS.get(id), p);
            TeleLog.note(new StringBuffer("tele sound: listener registered for audio client ").append(cl).toString());
        }
        try {
            ServiceReference[] rs = bc.getServiceReferences("de.audi.atip.audio.HMIAudioService", null);
            for (int i = 0; rs != null && i < rs.length; i++) {
                if (id.equals(rs[i].getProperty(HMIAudioService.AUDIO_CLIENT_ID))) {
                    return (HMIAudioService) bc.getService(rs[i]);
                }
            }
        } catch (Throwable e) {
            TeleLog.note(new StringBuffer("tele sound: service lookup failed ").append(String.valueOf(e)).toString());
        }
        return null;
    }

    private static String clients() {
        BundleContext bc = context();
        if (bc == null) {
            return "HMI not up yet";
        }
        StringBuffer b = new StringBuffer("audio clients:");
        try {
            ServiceReference[] rs = bc.getServiceReferences("de.audi.atip.audio.HMIAudioService", null);
            for (int i = 0; rs != null && i < rs.length; i++) {
                b.append(' ').append(String.valueOf(rs[i].getProperty(HMIAudioService.AUDIO_CLIENT_ID)));
            }
            b.append("; tts:");
            rs = bc.getServiceReferences("de.audi.atip.interapp.tts.TTSService", null);
            for (int i = 0; rs != null && i < rs.length; i++) {
                b.append(' ').append(String.valueOf(rs[i].getProperty(TTSService.TTS_CLIENT_ID)));
            }
            b.append("; names touchpad=").append(HMIAudioService.CLIENT_TTS_TOUCHPAD).append(" tone=")
                .append(HMIAudioService.CLIENT_TONE).append(" ringtone=").append(HMIAudioService.CLIENT_PHONE_RINGTONE)
                .append(" navi=").append(HMIAudioService.CLIENT_NAVI).append(" car=").append(HMIAudioService.CLIENT_CAR)
                .append(" info=").append(HMIAudioService.CLIENT_INFO).append(" sds=").append(HMIAudioService.CLIENT_SDS);
        } catch (Throwable e) {
            b.append(" failed ").append(String.valueOf(e));
        }
        return b.toString();
    }

    private static String tts(String text) {
        BundleContext bc = context();
        if (bc == null) {
            return "tele sound tts: HMI not up yet";
        }
        try {
            ServiceReference[] rs = bc.getServiceReferences("de.audi.atip.interapp.tts.TTSService", null);
            ServiceReference pick = null;
            for (int i = 0; rs != null && i < rs.length; i++) {
                if (TTSService.CLIENT_ID_TOUCHPAD.equals(rs[i].getProperty(TTSService.TTS_CLIENT_ID))) {
                    pick = rs[i];
                }
            }
            if (pick == null && rs != null && rs.length > 0) {
                pick = rs[0];
            }
            if (pick == null) {
                return "tele sound tts: no TTS service";
            }
            TTSService s = (TTSService) bc.getService(pick);
            synchronized (LOCK) {
                t0 = System.currentTimeMillis();
            }
            s.speak(text);
            return new StringBuffer("tele sound tts: speaking \"").append(text).append("\" (client ")
                .append(String.valueOf(pick.getProperty(TTSService.TTS_CLIENT_ID))).append(")").toString();
        } catch (Throwable e) {
            return new StringBuffer("tele sound tts failed ").append(String.valueOf(e)).toString();
        }
    }

    static int client(String s) {
        if (s.equals("touchpad")) {
            return HMIAudioService.CLIENT_TTS_TOUCHPAD.intValue();
        }
        if (s.equals("tone")) {
            return HMIAudioService.CLIENT_TONE.intValue();
        }
        if (s.equals("ringtone")) {
            return HMIAudioService.CLIENT_PHONE_RINGTONE.intValue();
        }
        if (s.equals("navi")) {
            return HMIAudioService.CLIENT_NAVI.intValue();
        }
        if (s.equals("car")) {
            return HMIAudioService.CLIENT_CAR.intValue();
        }
        if (s.equals("info")) {
            return HMIAudioService.CLIENT_INFO.intValue();
        }
        if (s.equals("sds")) {
            return HMIAudioService.CLIENT_SDS.intValue();
        }
        return Integer.parseInt(s);
    }

    private static int num(java.util.StringTokenizer t, int def) {
        if (!t.hasMoreTokens()) {
            return def;
        }
        try {
            return Integer.parseInt(t.nextToken());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
