package local.tt;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.Hashtable;

import de.audi.atip.hmi.event.RunnableEvent;
import de.esolutions.hmi.widgets.audi.base.HMITerminalImpl;
import de.esolutions.hmi.widgets.audi.base.eal.EALManager;
import de.esolutions.hmi.widgets.audi.base.eal.IWrappedFont;
import de.esolutions.hmi.widgets.audi.base.eal.IWrappedLayer;
import de.esolutions.hmi.widgets.audi.base.eal.IWrappedNode3D;
import de.esolutions.hmi.widgets.audi.base.eal.IWrappedNode3DImage;
import de.esolutions.hmi.widgets.audi.base.eal.IWrappedNode3DText;
import de.esolutions.hmi.widgets.audi.base.eal.IWrappedViewport;
import de.esolutions.hmi.widgets.audi.base.eal.TextureDescription;

/**
 * The OpenHaldex autocross view on the cockpit (wiki/Telemetry.md): our own opaque viewport over
 * the map, drawn from TeleLayout's slots.
 *
 * Threads, following the turn panel's rules (Cockpit-drawing.md):
 *  - tt-tele-rx (TeleLink) receives the datagrams.
 *  - tt-tele-tick, up to 30 Hz: copies the values into the layout, builds it, draws every picture the
 *    frame needs that is not cached yet (quads, icons, solid blocks) and posts one TeleJob when the
 *    picture changed. At most one job is in flight.
 *  - The HMI thread (TeleJob) only creates nodes, uploads pictures drawn earlier and changes
 *    visibility, text, colour (by switching to the slot's node for that colour), position and scale.
 *
 * Switches, read every second (kit: sh tt.sh tele ...), RAM unless noted:
 *   /tmp/tt-tele-on      view on (until the scroll-wheel double press is traced)
 *   /tmp/tt-tele-off     view off even when the flash default is on
 *   /mnt/app/root/tt/tele-on   flash: on at every start
 *   /tmp/tt-tele-demo    sweeping fake values, no OpenHaldex needed (the UDP port stays closed)
 *   /tmp/tt-tele-rot     tilted text and icons: -deg (default, right on the car), deg, rad, -rad, off
 *   /tmp/tt-tele-font    text size in percent of the layout's (default 70, see fontPct)
 *   /tmp/tt-tele-beep    tele10: "N [system|ring]" plays the head unit's tone N once (or "default",
 *                        "stop"), then the file is deleted; the log has the delay (TeleBeep)
 *                        tele35: "navi [CONN [TONE]]" = the navigation app's beep (audio connection,
 *                        fade-in, tone; default 120 14), see TeleBeep.navi
 *                        tele36 sound lab: own|own2 CLIENT CONN TONE, hold CLIENT CONN, tap TONE [ring],
 *                        release, ring CLIENT CONN TONE MS, tts TEXT, clients (TeleSound)
 *   /tmp/tt-tele-shiftbeep  tele10: "N [system|ring]" (tele35 also "navi CONN TONE"): play that tone each time rpm rises past
 *                        the shift point (re-armed 300 rpm below it)
 *   /tmp/tt-tele-theme   tele17: the itasha theme (or /mnt/app/root/tt/tele-theme): the background
 *                        pictures /mnt/app/root/tt/theme-classic.rgba and theme-sport.rgba (1440 x
 *                        540, RGBA, made by the simulator's Theme --export) under the view, and a
 *                        see-through gear notch
 *   /tmp/tt-tele-ui      tele17: one control-page action (open, up, down, press, back, close),
 *                        read every tick and deleted (TeleUi)
 *   /tmp/tt-shot         tele18: a screenshot of the cockpit, written by the head unit itself as a
 *                        PNG to the path in the file (HMIService.takeScreenshot, the stock key-combo
 *                        screenshot's call), then the file is deleted
 *   /tmp/tt-tele-shadows-off  2026-11-25: no text, bar and icon shadows (or /mnt/app/root/tt/tele-shadows-off)
 *   /tmp/tt-tele-glide-off  tele41: glide (TeleGlide) is on by default; this file, or
 *                        /mnt/app/root/tt/tele-glide-off, turns it off
 *   /tmp/tt-tele-catch   tele51: catch-up instead of the glide (or /mnt/app/root/tt/tele-catch): "auto"
 *                        (one tick) or ms 5-200; each gauge reaches a new sample within that time
 *   /tmp/tt-tele-probe   tele8 probe instead of the view: the painted rev strip (TeleStrip), the
 *                        lit picture cut by a clip rectangle at the rpm. "grp" (default): the clip
 *                        on a group holding the picture; "img": on the picture itself
 * Shows only while the map tab or the small view's map area is up. Playback "tele ..." lines:
 * apply N | info.
 *
 * Java 1.4 library only (HMI-patching.md): no string +, no generics, no autoboxing.
 */
public final class TeleView implements Runnable {
    private static final File DIR = new File("/mnt/app/root/tt");
    private static final File DEFAULT_ON = new File(DIR, "tele-on");
    private static final File KEY_FILE = new File(DIR, "tele-key");
    private static final File ON_FILE = new File("/tmp/tt-tele-on");
    private static final File OFF_FILE = new File("/tmp/tt-tele-off");
    private static final File DEMO_FILE = new File("/tmp/tt-tele-demo");
    private static final File ROT_FILE = new File("/tmp/tt-tele-rot");
    private static final File FONT_FILE = new File("/tmp/tt-tele-font");
    private static final File PROBE_FILE = new File("/tmp/tt-tele-probe");
    private static final File THEME_RAM = new File("/tmp/tt-tele-theme");
    private static final File THEME_FLASH = new File(DIR, "tele-theme");
    private static final File[] THEME_FILES = {new File(DIR, "theme-classic.rgba"), new File(DIR, "theme-sport.rgba")};
    private static final int TW = TeleLayout.SCREEN_W;
    private static final int TH = TeleLayout.SCREEN_H;
    /** The theme pictures read from flash, by view (kept while the theme is on). */
    private static final byte[][] THEME = new byte[2][];
    private static final boolean[] THEME_BAD = new boolean[2];
    private static volatile boolean themeOn;
    /** tele20: the Haldex page's car pictures (simulator export), read once. */
    // (2026-11-25: the third is the themed notch glow, same loader)
    private static final File[] CAR_FILES = {new File(DIR, "hx-car-up.rgba"), new File(DIR, "hx-car-side.rgba"),
        new File(DIR, "notch-glow.rgba"), new File(DIR, "sp-chibi-white.rgba"), new File(DIR, "sp-chibi-doll.rgba"),
        new File(DIR, "sp-bloom.rgba"), new File(DIR, "sp-emblem.rgba"), new File(DIR, "sp-bloom-hot.rgba")};
    private static final int[][] CAR_SIZE = {{TeleLayout.CAR_UP_W, TeleLayout.CAR_UP_H},
        {TeleLayout.CAR_SIDE_W, TeleLayout.CAR_SIDE_H}, {TeleLayout.NOTCH_GLOW_W, TeleLayout.NOTCH_GLOW_H},
        {TeleLayout.SP_WHITE_W, TeleLayout.SP_WHITE_H}, {TeleLayout.SP_DOLL_W, TeleLayout.SP_DOLL_H},
        {TeleLayout.SP_BLOOM_S, TeleLayout.SP_BLOOM_S}, {TeleLayout.SP_EMBLEM_S, TeleLayout.SP_EMBLEM_S},
        {TeleLayout.SP_BLOOM_S, TeleLayout.SP_BLOOM_S}};
    private static final byte[][] CAR = new byte[8][];
    private static boolean carTried;
    /** tele21: the painted strip's pictures (track, lit, lit red), simulator export, read once. */
    private static final File[] STRIP_FILES = {new File(DIR, "strip-track.rgba"), new File(DIR, "strip-lit.rgba"),
        new File(DIR, "strip-red.rgba")};
    private static final byte[][] STRIP_PX = new byte[3][];
    private static boolean stripTried;
    private static final File SHADOWS_OFF_RAM = new File("/tmp/tt-tele-shadows-off");
    private static final File SHADOWS_OFF_FLASH = new File(DIR, "tele-shadows-off");
    /** Shadows on unless an off file exists (default on). */
    private static volatile boolean shadows = true;
    /** Per-gear shift points, "6000 6300 6500 ..." for gears 1.. (2026-11-29); default in TeleLayout. */
    private static final File SHIFT_RAM = new File("/tmp/tt-tele-shift");
    private static final File SHIFT_FLASH = new File(DIR, "tele-shift");
    private static volatile String shiftLine;
    private static String shiftApplied;
    // tele41 (user 2026-12-03): glide on by default, these turn it off
    private static final File GLIDE_OFF_RAM = new File("/tmp/tt-tele-glide-off");
    private static final File GLIDE_OFF_FLASH = new File(DIR, "tele-glide-off");
    private static volatile boolean glide;
    private static final TeleGlide GLIDE = new TeleGlide();
    /** tele51: catch-up switch: -1 off, 0 auto (one tick), else ms. Wins over the glide. */
    private static final File CATCH_RAM = new File("/tmp/tt-tele-catch");
    private static final File CATCH_FLASH = new File(DIR, "tele-catch");
    private static volatile int catchMs = -1;
    private static final long[] CATCH_AT = new long[TeleGlide.CH.length];
    private static boolean catchLive;
    /** tele49: tick period in ms (10-100) from these files; none = auto (33 ms fast, 50 ms otherwise). */
    private static final File TICK_RAM = new File("/tmp/tt-tele-tick");
    private static final File TICK_FLASH = new File(DIR, "tele-tick");
    private static volatile int tickMs;
    private static long nextTick;
    // tele49 timing, per stats window (tick thread / HMI thread, under ART)
    private static long tBuild;
    private static long tBuildMax;
    private static long tQueue;
    private static long tQueueMax;
    private static long tAge;
    private static long tAgeMax;
    private static long tAgeN;
    private static final File UI_FILE = new File("/tmp/tt-tele-ui");
    private static final File SHOT_FILE = new File("/tmp/tt-shot");
    private static final TeleUi UI = new TeleUi();
    private static boolean overflowNoted;
    private static final File BEEP_FILE = new File("/tmp/tt-tele-beep");
    /** tele53: stock adaptive sleeping off while the view shows (sh tt.sh tele hmisleep off|save|on). */
    private static final File HMISLEEP_RAM = new File("/tmp/tt-tele-hmisleep-off");
    private static final File HMISLEEP_FLASH = new File("/mnt/app/root/tt/tele-hmisleep-off");
    private static volatile boolean hmiSleepWanted;
    private static boolean hmiSleepOff;
    /** tele53: receive trace request, seconds (sh tt.sh tele rxlog S), and its output. */
    private static final File RXLOG_FILE = new File("/tmp/tt-tele-rxlog");
    private static final File RXLOG_OUT = new File("/tmp/tt-tele-rxlog.txt");
    private static long lastHmiq;
    private static final StringBuffer JTRACE = new StringBuffer();
    private static long jtFrom;
    private static long jtStart;
    private static long jtQueue;
    private static long jtAge;
    private static final File SHIFTBEEP_FILE = new File("/tmp/tt-tele-shiftbeep");
    private static volatile String shiftBeep;
    /** tele40: Tiptronic + Dynamic, the shift sound's connection held open. */
    private static boolean shiftArmed;
    private static long shiftHoldAt;
    /** tele39: the shift tone kept on flash (sh tt.sh tele shiftbeep ... save), used when RAM has none. */
    private static final File SHIFTBEEP_FLASH = new File("/mnt/app/root/tt/tele-shiftbeep");
    /**
     * tele42 (user 2026-12-03): the shift sound is on by default ("loop") once it is installed: tt.sh
     * tele shiftsound install keeps the stock Kalimba here, so without it the stock ringtone never
     * plays as a shift sound. "off" in the RAM or flash file turns it off.
     */
    private static final File SHIFTSOUND_BACKUP = new File("/mnt/app/root/tt/ringtone-09-Kalimba.wav");
    private static boolean beepArmed = true;
    /** Above the turn panel's 225, so the autocross view covers it. */
    private static final int VIEWPORT_INDEX = 228;
    private static final int SOLID = 8;
    private static final Hashtable ART = new Hashtable();
    /** Quad coverage masks by geometry (tele11): one per shape, recoloured cheaply for each colour. */
    private static final Hashtable MASKS = new Hashtable();
    /** New pictures uploaded per HMI job at most (tele11): a big first build shows over a few frames. */
    private static final int UPLOADS_PER_JOB = 48;
    private static volatile boolean needMore;

    private static boolean started;
    private static volatile boolean on;
    private static volatile boolean demo;
    /** tele57: /tmp/tt-ovl-strip exists while ttovl draws the lit strip (ttovl.sh makes and removes it). */
    private static final File OVL_FILE = new File("/tmp/tt-ovl-strip");
    private static volatile boolean ovlStrip;
    private static volatile boolean pending;
    private static volatile boolean mapNow;
    private static volatile float rotScale = 1f;
    private static volatile float rotSign = 1f;
    private static volatile boolean rotOff;
    /**
     * The car's font at a given size is about 1.45x the preview's (tele1 photos: cap height about
     * the size itself), so texts are drawn at this fraction of the layout's size, baseline kept.
     * /tmp/tt-tele-font holds a percentage to try others.
     */
    private static volatile int fontPct = 70;
    /** -1 off, 0 clip on a group, 1 clip on the picture (PROBE_FILE). */
    private static volatile int probeMode = -1;
    private static volatile byte[] stripTrack;
    private static volatile byte[] stripLit;
    private static volatile String probeInfo = "-";
    private static volatile int rotGen;
    private static long lastPress;
    private static long lastMute;
    private static long jobs;
    private static long jobMsMax;
    private static long statJobs;
    private static long statMs;
    private static long statMax;
    private static long statAt;
    private static long statSlots;
    private static volatile long postedAt;
    private static long lostJobs;

    // HMI thread only
    private static IWrappedViewport vp;
    private static IWrappedNode3D root;
    private static TeleSlot[] slots;
    private static int builtKey = -1;
    private static int builtRotGen = -1;
    /** tele11: every view built so far keeps its nodes (key -> TeleViewNodes); a switch only swaps them. */
    private static final Hashtable VIEWS = new Hashtable();
    private static int uploadsLeft;
    private static boolean shownVisible;
    private static int pBuiltMode = -1;
    private static IWrappedNode3D pClip;
    private static IWrappedNode3DImage pLitImg;
    private static IWrappedNode3D pMarkA;
    private static IWrappedNode3D pMarkB;
    private static IWrappedNode3DText pTxt;
    private static int pScr0;

    private TeleView() {
    }

    /** Once per HMI lifetime (TeleBoot.skin). */
    public static void start() {
        synchronized (ART) {
            if (started) {
                return;
            }
            started = true;
        }
        try {
            readSwitches();
            TeleLink.start(readKey());
            Thread t = new Thread(new TeleView(), "tt-tele-tick");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("tele start failed ").append(String.valueOf(t)).toString());
        }
    }

    // ---------------------------------------------------------------- tick thread

    public void run() {
        TeleLayout layout = new TeleLayout();
        TeleFrame last = null;
        long lastFiles = 0;
        long lastMap = 0;
        for (;;) {
            // tele44 (user 2026-12-03): 30 frames/s when revs are high or climbing, the menu is open or
            // the flash runs; 20 frames/s otherwise. One job in flight at a time.
            // tele49: ticks paced start to start (tickMs, or auto 33/50 ms); a job still in flight is
            // waited for in 2 ms steps (up to the 2 s loss limit below), not a whole extra tick
            // tele60: the native view waits for no HMI job: up to 60 frames/s, and at once on a new rpm
            boolean nat = TeleNat.shows();
            long period = nat ? (fastTick || TeleNat.moving() ? 16L : 33L) : tickMs > 0 ? tickMs : fastTick ? 33L : 50L;
            if (nat) {
                TeleNat.pause(nextTick - System.currentTimeMillis());
            } else {
                sleep(Math.max(1L, nextTick - System.currentTimeMillis()));
            }
            while (pending && System.currentTimeMillis() - postedAt < 2000L) {
                sleep(2L);
            }
            long now = System.currentTimeMillis();
            nextTick = now + period;
            if (flashNow && !nat) {
                long lead = qEma + bEma + 2L;
                lead = lead > 60L ? 60L : lead;
                long t = (now + lead + 25L) / 50L * 50L;
                flashAt = t;
                flashLead = lead;
                long nt = t + 50L - lead;
                nextTick = nt > now + 5L ? nt : now + 5L;
            } else {
                flashAt = 0L;
            }
            try {
                if (now - lastFiles >= 1000L) {
                    lastFiles = now;
                    readSwitches();
                }
                if (now - lastMap >= 200L) {
                    lastMap = now;
                    try {
                        mapNow = TeleBoot.mapShowing();
                    } catch (Throwable t) {
                        mapNow = false;
                    }
                }
                if (TeleStart.closed(now)) { // tele66
                    setOn(false);
                }
                TeleIgn.poll(now);
                TeleLink.want(on && !demo);
                TeleBeep.poll(now);
                TeleSound.poll(now);
                TeleDrive.poll(now);
                TeleVehicle.poll(now); // tele45 probe: log only
                if (on) {
                    stats(now);
                }
                if (pending) {
                    // A job posted while the HMI was still starting can be dropped: then nothing would
                    // ever be drawn again (tele3 "tele on does not draw"). Give up on it after 2 s.
                    if (now - postedAt < 2000L) {
                        continue;
                    }
                    synchronized (ART) {
                        lostJobs++;
                    }
                    TeleLog.note("tele job lost (no answer in 2 s), sending again");
                    pending = false;
                    last = null;
                }
                boolean show = on && mapNow;
                // tele53: stock adaptive sleeping off while the view shows (switch), back on otherwise
                boolean so = show && hmiSleepWanted;
                if (so != hmiSleepOff && TeleHmi.post(so ? TeleHmi.SLEEP_OFF : TeleHmi.SLEEP_ON)) {
                    hmiSleepOff = so;
                }
                if (TeleLink.tracing(now)) {
                    if (now - lastHmiq >= 1000L) {
                        lastHmiq = now;
                        TeleHmi.post(TeleHmi.QUEUE);
                    }
                } else {
                    String rx = TeleLink.traceDone(now);
                    if (rx != null) {
                        writeTrace(rx);
                    }
                }
                if (!show) {
                    TeleStart.off();
                    TeleShift.live = false; // tele53
                    if (catchLive) {
                        GLIDE.reset(); // tele51: start fresh when the view comes back
                        catchLive = false;
                    }
                    String ls = TeleSound.shiftLoopStop(); // no shift sound while the view is off (tele54: only its own)
                    if (ls == null && shiftOwn) {
                        ls = TeleSound.quietDown();
                    }
                    if (ls != null) {
                        TeleLog.note(ls);
                    }
                    ls = TeleDirect.stop("view off"); // tele55
                    if (ls != null) {
                        TeleLog.note(ls);
                    }
                }
                TeleFrame f;
                boolean away = false; // tele65: waiting for the start animation
                boolean sent = false; // tele60: this tick's layout went to ttvlive
                if (show) {
                    for (int i = 0; i < TeleLayout.CHANNELS; i++) {
                        layout.has[i] = false;
                    }
                    layout.now = flashAt != 0L ? flashAt : now; // tele54: the moment it will show while flashing
                    if (demo) {
                        TeleLink.demo(layout, now);
                    } else {
                        TeleLink.snapshot(layout, now);
                    }
                    int cm = catchMs;
                    if (cm >= 0) {
                        // tele51: catch-up, timed from each sample's arrival
                        for (int k = 0; k < CATCH_AT.length; k++) {
                            CATCH_AT[k] = demo ? 0L : TeleLink.rxAt(TeleGlide.CH[k]);
                        }
                        int span = cm > 0 ? cm : tickMs > 0 ? tickMs : fastTick ? 33 : 50;
                        GLIDE.catchUp(layout, now, CATCH_AT, span);
                        catchLive = true;
                    } else {
                        if (catchLive) {
                            GLIDE.reset();
                            catchLive = false;
                        }
                        if (glide) {
                            GLIDE.apply(layout, now, false);
                        }
                    }
                    TeleLink.demoLink = demo;
                    if (UI_FILE.exists()) {
                        String ua = readLine(UI_FILE);
                        UI_FILE.delete();
                        TeleUi.post(TeleUi.action(ua));
                    }
                    UI.tick(layout, now);
                    shiftTone(layout);
                    if (probeMode >= 0) {
                        f = probeFrame(layout, now);
                    } else {
                        boolean small = TeleBoot.small();
                        int view = small ? TeleLayout.VIEW_SMALL : TeleLayout.VIEW_LARGE;
                        int theme = themeOn && themeLoaded(view) ? view : -1;
                        layout.themed = theme >= 0;
                        layout.carArt = carLoaded();
                        layout.glowArt = CAR[TeleLayout.NOTCH_GLOW] != null;
                        layout.chibiArt = CAR[TeleLayout.SP_WHITE] != null && CAR[TeleLayout.SP_DOLL] != null;
                        layout.shadows = shadows;
                        TeleIcons.shadows = shadows;
                        layout.bloomArt = CAR[TeleLayout.SP_BLOOM] != null && CAR[TeleLayout.SP_EMBLEM] != null
                            && CAR[TeleLayout.SP_BLOOM_HOT] != null;
                        layout.paintedStrip = stripLoaded();
                        layout.ovlStrip = ovlStrip; // tele57
                        applyShift(layout);
                        if (TeleRef.on) {
                            // tele59: a reference frame for the native view (ttref.sh); the live layout rests
                            TeleRef.fontPct = fontPct;
                            TeleLayout rl = TeleRef.frame(layout, view);
                            if (TeleRef.takeMetrics()) {
                                EALManager mm = TeleBoot.ealManager();
                                if (mm != null) {
                                    try {
                                        mm.getTerminal().getFramework().getHMIService().getEventDispatcher().postEvent(
                                            new RunnableEvent(new TeleRefJob(mm, fontPct)));
                                    } catch (Throwable t) {
                                        TeleLog.note(new StringBuffer("tele ref: metrics not posted ").append(String.valueOf(t)).toString());
                                    }
                                }
                            }
                            int rkey = (small ? 1 : 0) | ((TeleRef.page & 3) << 2) | (rotGen << 4) | (TeleRef.code() << 16);
                            fastTick = false;
                            flashNow = false;
                            TeleOvl.tick(false, false, false, false, layout.shiftRpm, 0);
                            f = TeleFrame.of(rl, rkey);
                            f.theme = TeleRef.what < 0 ? -1 : theme;
                            prepareArt(f);
                        } else {
                        layout.overflow = false;
                        away = TeleStart.step(layout, view, UI.isOpen(), now);
                        boolean sweep = TeleStart.before(layout, now, layout.shiftRpm - 60);
                        layout.build(view, UI.page());
                        if (sweep) {
                            TeleStart.after(layout);
                        }
                        if (layout.overflow && !overflowNoted) {
                            overflowNoted = true;
                            TeleLog.note("tele layout: more than 400 slots, the extra ones are dropped");
                        }
                        int fkey = (small ? 1 : 0) | (UI.isOpen() ? 2 : 0) | (UI.page() << 2) | (rotGen << 4);
                        gateTexts(layout, fkey, now);
                        int rpmNow = layout.link && layout.has[TeleLayout.CH_RPM] ? (layout.val[TeleLayout.CH_RPM] + 500) / 1000 : 0;
                        fastTick = rpmNow >= 4000 || rpmNow - lastTickRpm >= 60 || UI.isOpen() || TeleStart.busy();
                        flashNow = layout.link && rpmNow > 0 && rpmNow >= layout.shiftRpm;
                        if (rxAutoSec > 0 && layout.link && layout.has[TeleLayout.CH_SPEED]
                            && layout.val[TeleLayout.CH_SPEED] >= 15000) {
                            int sec = rxAutoSec;
                            rxAutoSec = 0;
                            rxStart(sec, "auto, at 15 km/h");
                        }
                        lastTickRpm = rpmNow;
                        // tele58: ttovl's heartbeat (view on, link, demo sweep, shift point)
                        TeleOvl.tick(true, layout.link, demo && TeleLink.demoSweep, !demo, layout.shiftRpm, rpmNow);
                        long rxAt = demo ? 0L : TeleLink.rxAt(TeleLayout.CH_RPM);
                        // tele60: ttvlive draws the view; with the OpenHaldex menu open this view is
                        // drawn as before, on top of it (over the HMI layer ttvlive blanks instead)
                        if (TeleNat.running() && !(UI.isOpen() && TeleNat.over())) {
                            TeleNat.frame(layout, view, theme, fontPct, rxAt, now);
                            sent = true;
                        }
                        if (TeleNat.shows() && !UI.isOpen()) {
                            f = TeleFrame.hidden();
                            f.bare = !TeleNat.over();
                            needMore = false;
                        } else if (away) {
                            f = TeleFrame.hidden();
                            needMore = false;
                        } else {
                        f = TeleFrame.of(layout, fkey);
                        f.rxAt = rxAt;
                        f.theme = theme;
                        prepareArt(f);
                        }
                        }
                    }
                } else {
                    f = TeleFrame.hidden();
                    TeleOvl.tick(false, false, false, false, layout.shiftRpm, 0); // tele58: ttovl blanks
                    fastTick = false;
                    flashNow = false;
                }
                if (!sent) {
                    TeleNat.off(now);
                }
                if (f.sameAs(last) && !needMore) {
                    if (show && f.show && probeMode < 0 && !TeleRef.on) {
                        prewarm(now);
                        if (warmRev(now, layout, last)) {
                            continue; // a warm job is in flight
                        }
                    } else {
                        idleSince = 0;
                    }
                    continue;
                }
                idleSince = 0;
                EALManager m = TeleBoot.ealManager();
                if (m == null) {
                    continue;
                }
                pending = true;
                postedAt = System.currentTimeMillis();
                synchronized (ART) {
                    long b = postedAt - now; // tele49: tick start to post (snapshot, layout, frame, art)
                    tBuild += b;
                    bEma = (3L * bEma + (b > 100L ? 100L : b)) / 4L;
                    if (b > tBuildMax) {
                        tBuildMax = b;
                    }
                }
                try {
                    m.getTerminal().getFramework().getHMIService().getEventDispatcher().postEvent(
                        new RunnableEvent(new TeleJob(m, f)));
                    last = f;
                } catch (Throwable t) {
                    pending = false;
                }
            } catch (Throwable t) {
                TeleLog.note(new StringBuffer("tele tick error ").append(String.valueOf(t)).toString());
                sleep(1000L);
            }
        }
    }

    /** tele8 probe frame; paints the strip pictures the first time (tick thread). */
    private static TeleFrame probeFrame(TeleLayout layout, long now) {
        if (stripLit == null) {
            TeleStrip s = TeleStrip.paint(layout);
            long t0 = System.currentTimeMillis();
            stripTrack = argbToRgba(s.track, 255);
            stripLit = argbToRgba(s.lit, 255);
            TeleLog.note(new StringBuffer("tele probe: strip painted in ").append(s.paintMs).append(" ms, converted in ")
                .append(System.currentTimeMillis() - t0).append(" ms, ").append(TeleStrip.W).append('x')
                .append(TeleStrip.H).toString());
        }
        int rpm = layout.link && layout.has[TeleLayout.CH_RPM] ? (layout.val[TeleLayout.CH_RPM] + 500) / 1000 : 0;
        boolean blink = (now / 100) % 2 == 0;
        boolean lit = layout.link && !(rpm >= layout.limitRpm && !blink);
        return TeleFrame.probe(probeMode, rpm, TeleStrip.cutX(layout, rpm), lit);
    }

    // ---------------------------------------------------------------- rev pre-warm (tele31)
    // User 2026-11-25: the first run to the redline in each gear was laggy: every piece that
    // changes colour on the way up (strip, shift lights, notch, gear, frame flash) had its picture
    // painted and its node made the first time it showed. While the view stands still for 1 s,
    // the frames of a rev to the limiter (both flash phases) are built from the current values,
    // their pictures painted and their nodes made hidden: a few per job, nothing shown, no render.
    // Done once per view / page / rotation; stops as soon as anything changes on screen.
    private static final int[] WARM_RPM = {2000, 3000, 4000, 4500, 5000, 5500, 5800, 6100, 6300, 6400, 6500,
        6600, 6700, 6800, 6900, 7000};
    private static final int WARM_UPLOADS = 8;
    private static final java.util.Hashtable WARM_DONE = new java.util.Hashtable();
    private static TeleLayout warmLayout;
    private static int warmKey = Integer.MIN_VALUE;
    private static int warmStep;
    private static int warmCount;
    private static long idleSince;
    /** tele52: set (HMI thread) when a view's nodes were built anew: warm that set again. */
    private static volatile boolean warmRestart;

    /** tele52: nodes and warm state per view and slot count. */
    private static Long viewKey(int key, int count) {
        return new Long(((long) key << 16) | (count & 0xFFFF));
    }

    /** One warm step if due; true when a warm job was posted. Tick thread. */
    private static boolean warmRev(long now, TeleLayout cur, TeleFrame shown) {
        if (shown == null || !shown.show || shown.probe || pending || (shown.key & 2) != 0) {
            return false; // nothing on screen yet, a job in flight, or the pop-up is open
        }
        if (idleSince == 0) {
            idleSince = now;
            return false;
        }
        if (now - idleSince < 1000L) {
            return false;
        }
        Long k = viewKey(shown.key, shown.count);
        if (warmRestart) {
            warmRestart = false;
            warmKey = Integer.MIN_VALUE; // tele52: a set was built anew
        }
        if (WARM_DONE.containsKey(k)) {
            return false;
        }
        if (warmKey != shown.key || warmCount != shown.count) {
            warmKey = shown.key;
            warmCount = shown.count;
            warmStep = 0;
        }
        if (warmStep >= WARM_RPM.length * 2) {
            WARM_DONE.put(k, k);
            TeleLog.note(new StringBuffer("tele warm: rev frames ready for view ").append(shown.key & 1)
                .append(" page ").append((shown.key >> 2) & 3).toString());
            return false;
        }
        if (warmLayout == null) {
            warmLayout = new TeleLayout();
        }
        TeleLayout w = warmLayout;
        System.arraycopy(cur.val, 0, w.val, 0, cur.val.length);
        System.arraycopy(cur.has, 0, w.has, 0, cur.has.length);
        w.link = true;
        w.rateHz = cur.rateHz;
        w.themed = cur.themed;
        w.carArt = cur.carArt;
        w.glowArt = cur.glowArt;
        w.chibiArt = cur.chibiArt;
        w.bloomArt = cur.bloomArt;
        w.shadows = cur.shadows;
        w.paintedStrip = cur.paintedStrip;
        w.ovlStrip = cur.ovlStrip;
        w.testData = cur.testData;
        int rpm = WARM_RPM[warmStep / 2];
        w.val[TeleLayout.CH_RPM] = rpm * 1000;
        w.has[TeleLayout.CH_RPM] = true;
        w.now = (now / 200) * 200 + (warmStep % 2 == 0 ? 0 : 100); // both flash phases
        w.overflow = false;
        w.build((shown.key & 1) != 0 ? TeleLayout.VIEW_SMALL : TeleLayout.VIEW_LARGE, (shown.key >> 2) & 3);
        warmStep++;
        TeleFrame f = TeleFrame.of(w, shown.key);
        if (f.count != shown.count) {
            return false; // a different set of slots (would rebuild the view): skip this state
        }
        f.theme = shown.theme;
        f.warm = true;
        prepareArt(f);
        EALManager m = TeleBoot.ealManager();
        if (m == null) {
            return false;
        }
        pending = true;
        postedAt = now;
        try {
            m.getTerminal().getFramework().getHMIService().getEventDispatcher().postEvent(
                new RunnableEvent(new TeleJob(m, f)));
        } catch (Throwable t) {
            pending = false;
            return false;
        }
        return true;
    }

    /** HMI thread: makes the nodes of a warm frame's pictures, hidden, a few per job. */
    private static String warmOnHmi(EALManager m, TeleFrame f) {
        if (slots == null || f.key != builtKey || slots.length != f.count || builtRotGen != rotGen) {
            return null;
        }
        int made = 0;
        for (int i = 1; i < f.count && made < WARM_UPLOADS; i++) {
            if (!f.vis[i] || f.kind[i] == TeleLayout.TEXT || (f.kind[i] == TeleLayout.BOX && (f.w[i] <= 0 || f.h[i] <= 0))) {
                continue;
            }
            TeleSlot s = slots[i];
            if (s.group == null || s.nImgs >= TeleSlot.MAX_COLOURS) {
                continue;
            }
            Long kk = artKey(f, i);
            long key = kk == null ? f.rgba[i] : kk.longValue();
            boolean have = false;
            for (int j = 0; j < s.nImgs; j++) {
                if (s.keys[j] == key) {
                    have = true;
                }
            }
            if (have) {
                continue;
            }
            IWrappedNode3DImage img = upload(m, s, f, i);
            if (img == null) {
                continue;
            }
            img.setVisible(false);
            s.keys[s.nImgs] = key;
            s.colours[s.nImgs] = f.rgba[i];
            s.imgs[s.nImgs] = img;
            s.nImgs++;
            made++;
        }
        return null;
    }

    private static TeleLayout other;
    private static int prewarmedGen = -1;

    /**
     * tele11: while nothing changes, paint the other view's pictures in the background (no
     * uploads), so the first switch to it does not have to.
     */
    private static void prewarm(long now) {
        int gen = rotGen;
        if (prewarmedGen == gen) {
            return;
        }
        if (other == null) {
            other = new TeleLayout();
        }
        boolean small = TeleBoot.small();
        other.now = now;
        other.link = true;
        for (int i = 0; i < TeleLayout.CHANNELS; i++) {
            other.has[i] = false;
        }
        other.build(small ? TeleLayout.VIEW_LARGE : TeleLayout.VIEW_SMALL, TeleLayout.PAGE_LIVE);
        prepareArt(TeleFrame.of(other, -1));
        prewarmedGen = gen;
    }

    /** Reads the three strip pictures once (premultiplied); true when all are there. */
    private static boolean stripLoaded() {
        if (stripTried) {
            return STRIP_PX[0] != null && STRIP_PX[1] != null && STRIP_PX[2] != null;
        }
        stripTried = true;
        long want = (long) TeleStrip.W * TeleStrip.H * 4;
        for (int k = 0; k < 3; k++) {
            byte[] b = readRgba(STRIP_FILES[k], want);
            if (b == null) {
                TeleLog.note(new StringBuffer("tele strip: ").append(STRIP_FILES[k].getPath())
                    .append(" missing or wrong size (strip drawn from pieces)").toString());
                return false;
            }
            STRIP_PX[k] = b;
        }
        TeleLog.note("tele strip: painted strip pictures loaded");
        return true;
    }

    /** A non-premultiplied RGBA file of exactly want bytes, premultiplied for EAL; null if not. */
    private static byte[] readRgba(File f, long want) {
        if (!f.exists() || f.length() != want) {
            return null;
        }
        try {
            byte[] b = new byte[(int) want];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int o = 0;
                while (o < b.length) {
                    int n = in.read(b, o, b.length - o);
                    if (n < 0) {
                        break;
                    }
                    o += n;
                }
            } finally {
                in.close();
            }
            for (int j = 0; j < b.length; j += 4) {
                int a = b[j + 3] & 0xFF;
                b[j] = (byte) ((b[j] & 0xFF) * a / 255);
                b[j + 1] = (byte) ((b[j + 1] & 0xFF) * a / 255);
                b[j + 2] = (byte) ((b[j + 2] & 0xFF) * a / 255);
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Reads the car pictures and the notch glow once (premultiplied for EAL); true when both car
     * pictures are there (the glow: CAR[NOTCH_GLOW] != null). A missing one only skips that one.
     */
    private static boolean carLoaded() {
        if (carTried) {
            return CAR[0] != null && CAR[1] != null;
        }
        carTried = true;
        for (int k = 0; k < CAR_FILES.length; k++) {
            File f = CAR_FILES[k];
            long want = (long) CAR_SIZE[k][0] * CAR_SIZE[k][1] * 4;
            if (!f.exists() || f.length() != want) {
                TeleLog.note(new StringBuffer("tele car: ").append(f.getPath()).append(f.exists() ? " has the wrong size" : " missing")
                    .append(k >= TeleLayout.NOTCH_GLOW ? " (left out)" : " (drawn as outlines)").toString());
                continue;
            }
            try {
                byte[] b = new byte[(int) want];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try {
                    int o = 0;
                    while (o < b.length) {
                        int n = in.read(b, o, b.length - o);
                        if (n < 0) {
                            break;
                        }
                        o += n;
                    }
                } finally {
                    in.close();
                }
                for (int j = 0; j < b.length; j += 4) {
                    int a = b[j + 3] & 0xFF;
                    b[j] = (byte) ((b[j] & 0xFF) * a / 255);
                    b[j + 1] = (byte) ((b[j + 1] & 0xFF) * a / 255);
                    b[j + 2] = (byte) ((b[j + 2] & 0xFF) * a / 255);
                }
                CAR[k] = b;
            } catch (Throwable t) {
                TeleLog.note(new StringBuffer("tele car: read failed ").append(String.valueOf(t)).toString());
            }
        }
        TeleLog.note("tele car: pictures read");
        return CAR[0] != null && CAR[1] != null;
    }

    /** Reads a view's theme picture from flash once (tick thread); false if missing or wrong size. */
    private static boolean themeLoaded(int view) {
        if (THEME[view] != null) {
            return true;
        }
        if (THEME_BAD[view]) {
            return false;
        }
        File f = THEME_FILES[view];
        long len = f.length();
        if (!f.exists() || len != (long) TW * TH * 4) {
            THEME_BAD[view] = true;
            TeleLog.note(new StringBuffer("tele theme: ").append(f.getPath()).append(f.exists() ? " has the wrong size " : " missing ")
                .append(len).toString());
            return false;
        }
        try {
            byte[] b = new byte[(int) len];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int o = 0;
                while (o < b.length) {
                    int n = in.read(b, o, b.length - o);
                    if (n < 0) {
                        break;
                    }
                    o += n;
                }
            } finally {
                in.close();
            }
            THEME[view] = b;
            Runtime rt = Runtime.getRuntime();
            TeleLog.note(new StringBuffer("tele theme: loaded ").append(f.getPath()).append(", heap free ")
                .append(rt.freeMemory() / 1024).append(" KB of ").append(rt.totalMemory() / 1024).append(" KB").toString());
            return true;
        } catch (Throwable t) {
            THEME_BAD[view] = true;
            TeleLog.note(new StringBuffer("tele theme: read failed ").append(String.valueOf(t)).toString());
            return false;
        }
    }

    // tele44: text limit (tick thread). A slot's text changes at most every 100 ms, except the rpm
    // readout; a held change goes out on the first frame after that. A shadow and its text change in
    // the same frame, so they stay in step. Reset when the view or the slot list changes.
    private static final String[] GATE_TXT = new String[TeleLayout.MAX];
    private static final long[] GATE_AT = new long[TeleLayout.MAX];
    private static final int[] GATE_X = new int[TeleLayout.MAX];
    private static final int[] GATE_Y = new int[TeleLayout.MAX];
    private static int gateKey = -1;
    private static int gateCount = -1;
    private static boolean fastTick = true;
    /**
     * tele54: while the shift lights flash (100 ms on, 100 ms off) frames are aimed at a 50 ms grid
     * (each switch moment and one frame between): built for the moment they will be on screen, the
     * recent HMI queue wait plus build time ahead. Before, frames came every 50-65 ms and waited 0-60 ms,
     * so a single on or off lasted 50-150 ms (user: "an old phone overwhelmed by a game").
     */
    private static boolean flashNow;
    private static long flashAt;
    private static long flashLead;
    private static volatile long qEma = 20L;
    private static long bEma = 3L;
    /** tele54: sh tt.sh tele rxlog auto S: trace S seconds once the car passes 15 km/h. */
    private static int rxAutoSec;
    /** tele54: the shift logic holds the connection (a manual tele beep hold is never released by it). */
    private static boolean shiftOwn;
    private static int lastTickRpm;

    private static void gateTexts(TeleLayout t, int key, long now) {
        int n = t.count;
        boolean reset = key != gateKey || n != gateCount;
        gateKey = key;
        gateCount = n;
        for (int i = 0; i < n; i++) {
            if (t.kind[i] != TeleLayout.TEXT) {
                continue;
            }
            String s = t.text[i];
            String o = GATE_TXT[i];
            if (s == null ? o == null : s.equals(o)) {
                continue;
            }
            if (reset || t.rpmText[i] || s == null || o == null || t.x[i] != GATE_X[i] || t.y[i] != GATE_Y[i]
                || now - GATE_AT[i] >= 100L) {
                GATE_TXT[i] = s;
                GATE_AT[i] = now;
                GATE_X[i] = t.x[i];
                GATE_Y[i] = t.y[i];
            } else {
                t.text[i] = o; // hold the shown value a little longer
            }
        }
    }

    // tele44: calls made by the current job (HMI thread), printed with a slow job
    static int cText;
    static int cColour;
    static int cVis;
    static int cUpload;
    static int cClip;

    static String jobCounts() {
        return new StringBuffer("(text ").append(cText).append(", colour ").append(cColour).append(", visible ")
            .append(cVis).append(", uploads ").append(cUpload).append(", clip ").append(cClip).append(")").toString();
    }

    /** tele53: the trace file: receive frames, drawn frames, stock HMI queue samples. */
    private static void writeTrace(String rx) {
        String jt;
        synchronized (ART) {
            jt = JTRACE.toString();
            JTRACE.setLength(0);
            jtFrom = 0;
        }
        String hq = TeleHmi.takeTrace();
        int nl = rx.indexOf('\n');
        TeleLog.note(nl > 0 ? rx.substring(0, nl) : rx);
        try {
            FileOutputStream o = new FileOutputStream(RXLOG_OUT);
            try {
                o.write(rx.getBytes());
                o.write("\n== drawn frames: t_ms (job start) queue_ms (post to start) job_ms rpm_age_ms (sample arrival to job start)\n".getBytes());
                o.write(jt.getBytes());
                o.write("\n== stock HMI queue samples (once a second) and dispatcher statistics\n".getBytes());
                o.write(hq.getBytes());
            } finally {
                o.close();
            }
            TeleLog.note(new StringBuffer("tele rxlog: written ").append(RXLOG_OUT.getPath()).toString());
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("tele rxlog: write failed ").append(String.valueOf(t)).toString());
        }
    }

    /** tele49: HMI thread, a job starts: its wait in the HMI queue and the shown rpm sample's age. */
    static void jobStart(TeleFrame f, long t0) {
        synchronized (ART) {
            if (jtFrom != 0) { // tele53 trace
                jtStart = t0;
                jtQueue = t0 - postedAt;
                jtAge = f != null && f.rxAt > 0 ? t0 - f.rxAt : -1;
            }
            long q = t0 - postedAt;
            qEma = (3L * qEma + (q > 200L ? 200L : q < 0L ? 0L : q)) / 4L; // tele54 flash lead
            tQueue += q;
            if (q > tQueueMax) {
                tQueueMax = q;
            }
            if (f != null && f.rxAt > 0) {
                long a = t0 - f.rxAt;
                tAge += a;
                tAgeN++;
                if (a > tAgeMax) {
                    tAgeMax = a;
                }
            }
        }
    }

    static void jobDone(long ms) {
        String line = null;
        synchronized (ART) {
            if (jtFrom != 0 && jtStart != 0 && JTRACE.length() < 60000) { // tele53 trace
                JTRACE.append(jtStart - jtFrom).append(' ').append(jtQueue).append(' ').append(ms).append(' ')
                    .append(jtAge).append('\n');
                jtStart = 0;
            }
            jobs++;
            if (ms > jobMsMax) {
                jobMsMax = ms;
            }
            statJobs++;
            statMs += ms;
            if (ms > statMax) {
                statMax = ms;
            }
            long now = System.currentTimeMillis();
            if (statAt == 0) {
                statAt = now;
            }
        }
        pending = false;
    }

    /** Every 10 s while the view or its receiver is wanted (tick thread, so a stuck job shows too). */
    private static void stats(long now) {
        String line;
        synchronized (ART) {
            if (statAt == 0) {
                statAt = now;
                return;
            }
            if (now - statAt < 10000L) {
                return;
            }
            line = new StringBuffer("tele stats: on=").append(on).append(" demo=").append(demo).append(" map=")
                .append(mapNow).append(", ").append(statJobs * 1000L / (now - statAt)).append(" frames/s, job avg ")
                .append(statMs / Math.max(1L, statJobs)).append(" ms max ").append(statMax)
                .append(" ms, changed slots avg ").append(statSlots / Math.max(1L, statJobs)).append(", pending ")
                .append(pending ? (now - postedAt) / 1000 : 0).append(" s, lost jobs ").append(lostJobs).append(", art ")
                .append(ART.size()).append(probeMode >= 0 ? ", probe " : "").append(probeMode >= 0 ? probeInfo : "")
                .append(", tick ").append(tickMs > 0 ? Integer.toString(tickMs) : "auto").append(" build avg ")
                .append(tBuild / Math.max(1L, statJobs)).append(" max ").append(tBuildMax).append(", queue avg ")
                .append(tQueue / Math.max(1L, statJobs)).append(" max ").append(tQueueMax).append(", rpm age avg ")
                .append(tAgeN > 0 ? Long.toString(tAge / tAgeN) : "-").append(" max ").append(tAgeMax)
                .append(", motion ").append(catchMs > 0 ? "catch ".concat(Integer.toString(catchMs)) : catchMs == 0
                    ? "catch auto" : glide ? "glide" : "off")
                .append(", hmi sleep ").append(hmiSleepOff ? "off" : "stock")
                .append(", flash lead ").append(flashLead).append(" ms").append(TeleLink.demoSweep ? ", demo sweep" : "")
                .append(" | ").append(TeleLink.rxStats()).toString();
            tBuild = 0;
            tBuildMax = 0;
            tQueue = 0;
            tQueueMax = 0;
            tAge = 0;
            tAgeMax = 0;
            tAgeN = 0;
            statJobs = 0;
            statMs = 0;
            statMax = 0;
            statSlots = 0;
            statAt = now;
        }
        TeleLog.note(line);
    }

    /** Off the HMI thread: draws every picture this frame shows that is not cached yet. */
    private static void prepareArt(TeleFrame f) {
        // tele11: pictures are keyed by shape and colour, not by view, so both views keep theirs
        // (clearing on every switch made Classic repaint everything each time). Cap the memory.
        if (ART.size() > 1500) {
            ART.clear();
            MASKS.clear();
        }
        for (int i = 0; i < f.count; i++) {
            if (!f.vis[i]) {
                continue;
            }
            Long k = artKey(f, i);
            if (k == null || ART.containsKey(k)) {
                continue;
            }
            byte[] px;
            if (f.kind[i] == TeleLayout.IMAGE) {
                px = CAR[f.size[i]];
                if (px == null) {
                    continue;
                }
            } else if (f.kind[i] == TeleLayout.STRIP) {
                px = STRIP_PX[Math.min(2, f.size[i])];
                if (px == null) {
                    continue;
                }
            } else if (f.kind[i] == TeleLayout.BOX) {
                px = solid(f.rgba[i]);
            } else if (f.kind[i] == TeleLayout.ICON) {
                px = argbToRgba(TeleIcons.argb(f.size[i], f.w[i], f.h[i], f.rgba[i] >>> 8), f.rgba[i] & 0xFF);
            } else {
                px = quad(f, i, quadScale(f, i));
            }
            ART.put(k, px);
        }
    }

    private static Long artKey(TeleFrame f, int i) {
        int c = f.rgba[i];
        if (f.kind[i] == TeleLayout.BOX) {
            return new Long(0x100000000L | (c & 0xFFFFFFFFL));
        }
        if (f.kind[i] == TeleLayout.ICON) {
            // with or without the baked shadow are different pictures
            return new Long(((long) (2 + f.size[i] * 1000000 + f.w[i] * 1000 + f.h[i]) << 32) | (c & 0xFFFFFFFFL)
                | (shadows ? 0L : 1L << 62));
        }
        if (f.kind[i] == TeleLayout.QUAD) {
            return new Long(((long) (shapeKey(f, i) | 0x40000000) << 32) | (c & 0xFFFFFFFFL));
        }
        if (f.kind[i] == TeleLayout.IMAGE) {
            return new Long(0x7700000000L | f.size[i]);
        }
        if (f.kind[i] == TeleLayout.STRIP) {
            return new Long(0x7800000000L | f.size[i]);
        }
        return null;
    }

    /** Big soft shapes (the glow) are drawn at half size and stretched. */
    private static int quadScale(TeleFrame f, int i) {
        return f.w[i] * f.h[i] > 40000 ? 2 : 1;
    }

    /**
     * EAL blends pictures as premultiplied alpha (tele1 on the car: a 10 % red glow came out as a
     * bright red block), so every picture's colour is multiplied by its alpha here.
     */
    private static void put(byte[] b, int j, int rgb, int a) {
        b[j] = (byte) (((rgb >> 16) & 0xFF) * a / 255);
        b[j + 1] = (byte) (((rgb >> 8) & 0xFF) * a / 255);
        b[j + 2] = (byte) ((rgb & 0xFF) * a / 255);
        b[j + 3] = (byte) a;
    }

    private static byte[] solid(int rgba) {
        byte[] b = new byte[SOLID * SOLID * 4];
        for (int j = 0; j < b.length; j += 4) {
            put(b, j, rgba >>> 8, rgba & 0xFF);
        }
        return b;
    }

    private static byte[] argbToRgba(int[] px, int alpha) {
        byte[] b = new byte[px.length * 4];
        for (int i = 0, j = 0; i < px.length; i++, j += 4) {
            int c = px[i];
            put(b, j, c, ((c >>> 24) * alpha) / 255);
        }
        return b;
    }

    /** The shape of a quad (corners relative to its box, and the box size) as an int. */
    private static int shapeKey(TeleFrame f, int i) {
        int h = f.w[i] * 31 + f.h[i];
        for (int k = 0; k < 4; k++) {
            h = h * 131 + (f.qx[4 * i + k] - f.x[i]);
            h = h * 131 + (f.qy[4 * i + k] - f.y[i]);
        }
        return h & 0x3FFFFFFF;
    }

    /**
     * A quad filled into its bounding box with soft edges. tele11: coverage from the distance to
     * the edges (one value per pixel; the shapes are convex), computed once per shape and kept, so a
     * colour change only recolours (tele10 tested 16 samples per pixel for every colour: Classic
     * took seconds to build on the head unit).
     */
    private static byte[] quad(TeleFrame f, int i, int sc) {
        int tw = (f.w[i] + sc - 1) / sc;
        int th = (f.h[i] + sc - 1) / sc;
        Integer mk = new Integer(shapeKey(f, i) * 3 + sc);
        byte[] mask = (byte[]) MASKS.get(mk);
        if (mask == null) {
            float[] xs = new float[4];
            float[] ys = new float[4];
            for (int k = 0; k < 4; k++) {
                xs[k] = (f.qx[4 * i + k] - f.x[i]) / (float) sc;
                ys[k] = (f.qy[4 * i + k] - f.y[i]) / (float) sc;
            }
            mask = coverage(xs, ys, tw, th);
            MASKS.put(mk, mask);
        }
        int c = f.rgba[i];
        int a = c & 0xFF;
        byte[] b = new byte[tw * th * 4];
        for (int j = 0; j < mask.length; j++) {
            put(b, j * 4, c >>> 8, a * (mask[j] & 0xFF) / 255);
        }
        return b;
    }

    /** Coverage 0..255 of a convex quad (two corners may coincide) per pixel of a tw x th box. */
    private static byte[] coverage(float[] xs, float[] ys, int tw, int th) {
        // inward unit normals of the edges, from the winding
        float area = 0;
        for (int k = 0, j = 3; k < 4; j = k++) {
            area += xs[j] * ys[k] - xs[k] * ys[j];
        }
        float sgn = area >= 0 ? 1f : -1f;
        float[] nx = new float[4];
        float[] ny = new float[4];
        float[] nc = new float[4];
        int ne = 0;
        for (int k = 0; k < 4; k++) {
            int j = (k + 1) & 3;
            float ex = xs[j] - xs[k];
            float ey = ys[j] - ys[k];
            float len = (float) Math.sqrt(ex * ex + ey * ey);
            if (len < 0.01f) {
                continue; // two corners in one place (a triangle)
            }
            nx[ne] = -ey / len * sgn;
            ny[ne] = ex / len * sgn;
            nc[ne] = -(nx[ne] * xs[k] + ny[ne] * ys[k]);
            ne++;
        }
        byte[] m = new byte[tw * th];
        for (int py = 0; py < th; py++) {
            float v = py + 0.5f;
            for (int px = 0; px < tw; px++) {
                float u = px + 0.5f;
                float d = 1e9f;
                for (int k = 0; k < ne; k++) {
                    float dk = nx[k] * u + ny[k] * v + nc[k];
                    if (dk < d) {
                        d = dk;
                    }
                }
                float cov = d + 0.5f;
                m[py * tw + px] = (byte) (cov <= 0 ? 0 : cov >= 1 ? 255 : (int) (cov * 255));
            }
        }
        return m;
    }

    // ---------------------------------------------------------------- HMI thread

    /** tele61: the stock parts are hidden now. */
    private static boolean bareNow;

    /**
     * tele61: the stock map screen's info bar (altitude, street, scale) and the two side tabs lie in
     * the HMI layer, above ttvlive; this view used to cover them. Their nodes are switched off while
     * ttvlive shows on the map. Pop-ups and opened drawers have layers of their own: not touched.
     */
    private static void stockParts(EALManager m, boolean bare) {
        if (bare == bareNow) {
            return;
        }
        bareNow = bare;
        int n = stockPart(m.getScreensLayer(), !bare) + stockPart(m.getOptionDrawerClosedLayer(), !bare)
            + stockPart(m.getSelectionDrawerClosedLayer(), !bare);
        m.fireRenderEvent();
        TeleLog.note(new StringBuffer("tele nat: stock map bar and tabs ").append(bare ? "hidden" : "back").append(" (")
            .append(n).append(" of 3 layers)").toString());
    }

    private static int stockPart(IWrappedLayer l, boolean on) {
        try {
            if (l != null && l.getMainNode() != null) {
                l.getMainNode().setVisible(on);
                return 1;
            }
        } catch (Throwable t) {
            TeleLog.note(new StringBuffer("tele nat: stock part ").append(String.valueOf(t)).toString());
        }
        return 0;
    }

    static String onHmiThread(EALManager m, TeleFrame f) {
        if (!f.warm) {
            stockParts(m, f.bare);
        }
        if (!f.show) {
            if (root != null && shownVisible) {
                root.setVisible(false);
                m.fireRenderEvent();
            }
            shownVisible = false;
            return null;
        }
        String note = null;
        if (root == null) {
            vp = m.createViewport("ttTele", VIEWPORT_INDEX, m.getScreenWidth(), m.getScreenHeight());
            IWrappedLayer layer = m.createLayer(vp, "ttTele", 0, m.getScreenWidth(), m.getScreenHeight(), 0);
            root = layer == null ? null : layer.getMainNode();
            if (root == null) {
                return "no layer";
            }
            note = new StringBuffer("viewport ").append(m.getScreenWidth()).append('x').append(m.getScreenHeight())
                .toString();
        }
        if (f.warm) {
            return warmOnHmi(m, f);
        }
        if (f.probe) {
            String r = probeOnHmi(m, f);
            return note == null ? r : r == null ? note : new StringBuffer(note).append(' ').append(r).toString();
        }
        if (pBuiltMode >= 0) {
            // back from the probe: it cleared the tree
            root.removeAllChildren();
            VIEWS.clear();
            pBuiltMode = -1;
        }
        if (slots == null || f.key != builtKey || slots.length != f.count || builtRotGen != rotGen) {
            // tele11: each view keeps its own group of nodes; a switch hides one and shows the other
            if (builtRotGen != rotGen) {
                root.removeAllChildren(); // rotation or font changed: every node is placed anew
                VIEWS.clear();
            }
            Long vk = viewKey(f.key, f.count); // tele52: per slot count too
            TeleViewNodes vn = (TeleViewNodes) VIEWS.get(vk);
            if (vn == null || vn.slots.length != f.count) {
                if (vn != null) {
                    root.remove(vn.group);
                }
                vn = new TeleViewNodes();
                vn.group = m.createNode3D(root, "ttTeleV", 0f, 0f);
                vn.slots = new TeleSlot[f.count];
                for (int i = 0; i < f.count; i++) {
                    TeleSlot s = new TeleSlot();
                    s.group = m.createNode3D(vn.group, "ttTeleS", 0f, 0f);
                    vn.slots[i] = s;
                }
                VIEWS.put(vk, vn);
                WARM_DONE.remove(vk); // tele52: new nodes have no pictures yet
                warmRestart = true;
                if (VIEWS.size() > 8) {
                    // cap: keep only this set (as before tele52, once in a while)
                    java.util.Enumeration en = VIEWS.elements();
                    while (en.hasMoreElements()) {
                        TeleViewNodes o = (TeleViewNodes) en.nextElement();
                        if (o != vn) {
                            root.remove(o.group);
                        }
                    }
                    VIEWS.clear();
                    VIEWS.put(vk, vn);
                    WARM_DONE.clear();
                    note = new StringBuffer(note == null ? "" : note).append(" (node sets capped)").toString();
                }
                note = new StringBuffer(note == null ? "" : note).append(" built ").append(f.count).append(" slots")
                    .toString();
            }
            java.util.Enumeration e = VIEWS.elements();
            while (e.hasMoreElements()) {
                TeleViewNodes o = (TeleViewNodes) e.nextElement();
                o.group.setVisible(o == vn);
            }
            slots = vn.slots;
            builtKey = f.key;
            builtRotGen = rotGen;
        }
        uploadsLeft = UPLOADS_PER_JOB;
        needMore = false;
        cText = 0;
        cColour = 0;
        cVis = 0;
        cUpload = 0;
        cClip = 0;
        int changed = 0;
        for (int i = 0; i < f.count; i++) {
            TeleSlot s = slots[i];
            if (s.group == null) {
                continue;
            }
            boolean vis = f.vis[i] && (f.kind[i] != TeleLayout.BOX || (f.w[i] > 0 && f.h[i] > 0));
            if (vis != s.shownVis) {
                cVis++;
                s.group.setVisible(vis);
                s.shownVis = vis;
            }
            if (!vis) {
                continue;
            }
            int c0 = s.shownColour;
            int x0 = s.sx;
            String t0 = s.shownText;
            if (f.kind[i] == TeleLayout.TEXT) {
                text(m, s, f, i);
            } else {
                image(m, s, f, i);
            }
            if (c0 != s.shownColour || x0 != s.sx || t0 != s.shownText) {
                changed++;
            }
        }
        synchronized (ART) {
            statSlots += changed;
        }
        root.setVisible(true);
        vp.setForceInvisible(false);
        vp.setVisible(true); // a new viewport starts hidden (Cockpit-drawing trap v25)
        m.fireRenderEvent();
        shownVisible = true;
        return note;
    }

    /**
     * tele8 probe: background, the painted track, the painted lit strip under a clip rectangle whose
     * right edge is the rpm, white marks where the edge should be, and a readout of what EAL made of
     * the clip (its screen rectangle), so a photo tells whether the clip works and where it lands.
     */
    private static String probeOnHmi(EALManager m, TeleFrame f) {
        String note = null;
        if (pBuiltMode != f.pMode) {
            root.removeAllChildren();
            VIEWS.clear();
            slots = null;
            builtKey = -1;
            IWrappedNode3D g = m.createNode3D(root, "ttTeleP", 0f, 0f);
            IWrappedNode3DImage bg = picture(m, g, solid(TeleLayout.BG), SOLID, SOLID);
            bg.setScale(TeleLayout.SCREEN_W / (float) SOLID, TeleLayout.SCREEN_H / (float) SOLID, 1f);
            bg.setPosition(0f, 0f, 0f);
            IWrappedNode3D gt = m.createNode3D(root, "ttTeleP", 0f, 0f);
            IWrappedNode3DImage ti = picture(m, gt, stripTrack, TeleStrip.W, TeleStrip.H);
            ti.setPosition(TeleStrip.X0, TeleStrip.Y0, 0f);
            pClip = m.createNode3D(root, "ttTeleC", 0f, 0f);
            pLitImg = picture(m, pClip, stripLit, TeleStrip.W, TeleStrip.H);
            pLitImg.setPosition(TeleStrip.X0, TeleStrip.Y0, 0f);
            IWrappedNode3D c = clipNode(f.pMode);
            pScr0 = c.getScreenWidth();
            if (pScr0 <= 0) {
                c.setScreenSize(m.getScreenWidth(), m.getScreenHeight()); // crop() would leave nothing
            }
            // the stock order (ComboBoxRendererHigh, MultilineTextFieldRendererHigh)
            c.setClippingInheritance(IWrappedNode3D.CLIPPING_TYPE_INHERIT_FROM_ANCESTOR
                | IWrappedNode3D.CLIPPING_TYPE_INHERIT_TO_CHILDREN);
            c.useClippingRectangle(true);
            setClip(f);
            c.setClipping(true);
            pMarkA = mark(m);
            pMarkB = mark(m);
            IWrappedNode3D gx = m.createNode3D(root, "ttTeleP", 0f, 0f);
            IWrappedFont font = font(2, 20);
            pTxt = font == null ? null : m.createText3D(gx, "ttTeleT", "probe", font);
            if (pTxt != null) {
                pTxt.setColor(TeleLayout.WHITE);
                pTxt.setPosition(40f, 360f, 0f);
            }
            pBuiltMode = f.pMode;
            note = new StringBuffer("probe built, clip on ").append(f.pMode == 1 ? "picture" : "group")
                .append(", node screen width before ").append(pScr0).toString();
        }
        setClip(f);
        pClip.setVisible(f.pLit && f.pCut > TeleStrip.X0);
        pMarkA.setPosition(f.pCut - 1, TeleStrip.Y0 - 14, 0f);
        pMarkB.setPosition(f.pCut - 1, TeleStrip.Y0 + TeleStrip.H + 2, 0f);
        IWrappedNode3D c = clipNode(f.pMode);
        String info = new StringBuffer(f.pMode == 1 ? "img" : "grp").append(" rpm ").append(f.pRpm).append(" cut ")
            .append(f.pCut).append(" | clip on screen x ").append((int) c.getScreenClippingX()).append(" y ")
            .append((int) c.getScreenClippingY()).append(" w ").append((int) c.getScreenClippingWidth()).append(" h ")
            .append((int) c.getScreenClippingHeight()).append(" | screen ").append(c.getScreenWidth()).append('x')
            .append(c.getScreenHeight()).append(" (was ").append(pScr0).append(')').toString();
        probeInfo = info;
        if (pTxt != null) {
            IWrappedFont font = font(2, 20);
            if (font != null) {
                pTxt.setText(new StringBuffer("PROBE ").append(info).toString(), font);
            }
        }
        root.setVisible(true);
        vp.setForceInvisible(false);
        vp.setVisible(true);
        m.fireRenderEvent();
        shownVisible = true;
        return note;
    }

    private static IWrappedNode3D clipNode(int mode) {
        return mode == 1 ? (IWrappedNode3D) pLitImg : pClip;
    }

    /** The clip's right edge at the cut; the rectangle is in the clip node's own coordinates. */
    private static void setClip(TeleFrame f) {
        float w = Math.max(0, Math.min(TeleStrip.W, f.pCut - TeleStrip.X0));
        if (f.pMode == 1) {
            pLitImg.setClippingRectangle(0f, 0f, w, TeleStrip.H);
        } else {
            pClip.setClippingRectangle(TeleStrip.X0, TeleStrip.Y0, w, TeleStrip.H);
        }
    }

    /** A 2 x 12 white mark in its own group (the group is moved). */
    private static IWrappedNode3D mark(EALManager m) {
        IWrappedNode3D g = m.createNode3D(root, "ttTeleP", 0f, 0f);
        IWrappedNode3DImage img = picture(m, g, solid(TeleLayout.WHITE), SOLID, SOLID);
        img.setScale(2f / SOLID, 12f / SOLID, 1f);
        img.setPosition(0f, 0f, 0f);
        return g;
    }

    private static IWrappedNode3DImage picture(EALManager m, IWrappedNode3D parent, byte[] px, int w, int h) {
        ByteBuffer buf = ByteBuffer.allocateDirect(px.length);
        buf.put(px);
        buf.rewind();
        TextureDescription d = m.createTextureDescription(buf, 6, w, h, null, new Object());
        return m.createImage3D(parent, "ttTele", d, 0, true, "ttTele");
    }

    private static void image(EALManager m, TeleSlot s, TeleFrame f, int i) {
        if (i == 0) {
            // tele17: the theme picture in place of the black background
            boolean want = f.theme >= 0 && THEME[f.theme] != null;
            if (want && s.themeImg == null && uploadsLeft > 0) {
                uploadsLeft--;
                cUpload++;
                ByteBuffer buf = ByteBuffer.allocateDirect(TW * TH * 4);
                buf.put(THEME[f.theme]);
                buf.rewind();
                TextureDescription d = m.createTextureDescription(buf, 6, TW, TH, null, new Object());
                s.themeImg = m.createImage3D(s.group, "ttTele", d, 0, true, "ttTele");
                if (s.themeImg != null) {
                    s.themeImg.setPosition(0f, 0f, 0f);
                }
            }
            if (s.themeImg != null) {
                s.themeImg.setVisible(want);
                if (s.shownImg != null) {
                    s.shownImg.setVisible(!want);
                }
                if (want) {
                    return;
                }
            }
        }
        int c = f.rgba[i];
        Long kk = artKey(f, i);
        long key = kk == null ? c : kk.longValue();
        if (key != s.shownKey) {
            IWrappedNode3DImage img = null;
            for (int k = 0; k < s.nImgs; k++) {
                if (s.keys[k] == key) {
                    img = s.imgs[k];
                }
            }
            if (img == null) {
                if (uploadsLeft <= 0) {
                    needMore = true; // the next job carries on (tele11)
                    return;
                }
                int slot;
                if (s.nImgs < TeleSlot.MAX_COLOURS) {
                    slot = s.nImgs;
                } else {
                    // full: replace the oldest picture that is not on screen
                    slot = s.evict;
                    if (s.imgs[slot] == s.shownImg) {
                        slot = (slot + 1) % TeleSlot.MAX_COLOURS;
                    }
                    s.evict = (slot + 1) % TeleSlot.MAX_COLOURS;
                    IWrappedNode3DImage old = s.imgs[slot];
                    if (old != null) {
                        s.group.remove(old);
                        m.destroy(old);
                    }
                }
                uploadsLeft--;
                cUpload++;
                img = upload(m, s, f, i);
                if (img == null) {
                    return;
                }
                s.keys[slot] = key;
                s.colours[slot] = c;
                s.imgs[slot] = img;
                if (slot == s.nImgs) {
                    s.nImgs++;
                }
                s.sx = Integer.MIN_VALUE; // place the new node
            }
            if (s.shownImg != null && s.shownImg != img) {
                s.shownImg.setVisible(false);
            }
            img.setVisible(true);
            s.shownImg = img;
            s.shownColour = c;
            s.shownKey = key;
            s.sx = Integer.MIN_VALUE;
        }
        IWrappedNode3DImage img = s.shownImg;
        if (img == null) {
            return;
        }
        if (f.kind[i] == TeleLayout.STRIP) {
            if (s.sx == Integer.MIN_VALUE) {
                img.setScale(1f, 1f, 1f);
                img.setPosition(f.x[i], f.y[i], 0f);
                s.sx = f.x[i];
            }
            if (f.size[i] != 0) {
                if (!s.clipped) {
                    if (s.group.getScreenWidth() <= 0) {
                        s.group.setScreenSize(m.getScreenWidth(), m.getScreenHeight());
                    }
                    s.group.setClippingInheritance(IWrappedNode3D.CLIPPING_TYPE_INHERIT_FROM_ANCESTOR
                        | IWrappedNode3D.CLIPPING_TYPE_INHERIT_TO_CHILDREN);
                    s.group.useClippingRectangle(true);
                    s.group.setClippingRectangle(f.x[i], f.y[i], f.w[i], f.h[i]);
                    s.group.setClipping(true);
                    s.clipped = true;
                    s.shownClipW = f.w[i];
                } else if (f.w[i] != s.shownClipW && (Math.abs(f.w[i] - s.shownClipW) >= 2 || f.w[i] <= 1)) {
                    // tele44: in 2 px steps (a 1 px change is not visible); empty is always exact
                    cClip++;
                    s.group.setClippingRectangle(f.x[i], f.y[i], f.w[i], f.h[i]);
                    s.shownClipW = f.w[i];
                }
            }
            return;
        }
        // Icons tilt only when rotation is on; turned boxes (rev strip pieces) always turn.
        boolean box = f.kind[i] == TeleLayout.BOX;
        boolean always = box || (f.kind[i] == TeleLayout.ICON
            && (f.size[i] == TeleIcons.ARCQ || f.size[i] == TeleIcons.TYRE)); // tyres steer
        float rot = always || (f.kind[i] == TeleLayout.ICON && !rotOff) ? f.rot[i] : 0f;
        if (f.x[i] != s.sx || f.y[i] != s.sy || f.w[i] != s.sw || f.h[i] != s.sh || rot != s.shownRot) {
            float uw = img.getUnscaledWidth();
            float uh = img.getUnscaledHeight();
            img.setScale(f.w[i] / (uw > 0 ? uw : 1f), f.h[i] / (uh > 0 ? uh : 1f), 1f);
            if (rot != 0f) {
                // turn a group about the anchor (an icon's top-left corner, a box's start-edge
                // middle), whatever the node's own pivot is
                s.group.setPosition(f.x[i], f.y[i], 0f);
                s.group.setRotationZ(rot * rotSign * rotScale);
                img.setPosition(0f, box ? -f.h[i] / 2f : 0f, 0f);
            } else {
                img.setPosition(f.x[i], f.y[i], 0f);
            }
            s.sx = f.x[i];
            s.sy = f.y[i];
            s.sw = f.w[i];
            s.sh = f.h[i];
            s.shownRot = rot;
        }
    }

    /** Makes the node for this slot's current colour from the picture drawn on the tick thread. */
    private static IWrappedNode3DImage upload(EALManager m, TeleSlot s, TeleFrame f, int i) {
        Long k = artKey(f, i);
        byte[] px = k == null ? null : (byte[]) ART.get(k);
        if (px == null) {
            return null;
        }
        int tw;
        int th;
        if (f.kind[i] == TeleLayout.STRIP) {
            tw = TeleStrip.W;
            th = TeleStrip.H;
        } else if (f.kind[i] == TeleLayout.IMAGE) {
            tw = CAR_SIZE[f.size[i]][0];
            th = CAR_SIZE[f.size[i]][1];
        } else if (f.kind[i] == TeleLayout.BOX) {
            tw = SOLID;
            th = SOLID;
        } else if (f.kind[i] == TeleLayout.ICON) {
            tw = f.w[i];
            th = f.h[i];
        } else {
            int sc = quadScale(f, i);
            tw = (f.w[i] + sc - 1) / sc;
            th = (f.h[i] + sc - 1) / sc;
        }
        ByteBuffer buf = ByteBuffer.allocateDirect(px.length);
        buf.put(px);
        buf.rewind();
        TextureDescription d = m.createTextureDescription(buf, 6, tw, th, null, new Object());
        return m.createImage3D(s.group, "ttTele", d, 0, true, "ttTele");
    }

    private static void text(EALManager m, TeleSlot s, TeleFrame f, int i) {
        String str = f.text[i];
        int size = f.size[i];
        int fs = Math.max(8, size * fontPct / 100);
        IWrappedFont font = font(f.bold[i] ? 2 : 1, fs);
        if (font == null || str == null) {
            return;
        }
        boolean changed = false;
        if (s.txt == null) {
            s.txt = m.createText3D(s.group, "ttTeleT", str, font);
            if (s.txt == null) {
                return;
            }
            s.shownText = str;
            changed = true;
        } else if (!str.equals(s.shownText)) {
            cText++;
            s.txt.setText(str, font);
            s.shownText = str;
            changed = true;
        }
        if (f.rgba[i] != s.shownColour) {
            cColour++;
            s.txt.setColor(f.rgba[i]); // EAL text colours are 0xRRGGBBAA, as the layout's
            s.shownColour = f.rgba[i];
        }
        float rot = rotOff ? 0f : f.rot[i];
        if (changed || f.x[i] != s.sx || f.y[i] != s.sy || rot != s.shownRot) {
            float dx = 0f;
            if (f.align[i] != TeleLayout.LEFT) {
                int tw = textW(m, str, font, fs);
                dx = f.align[i] == TeleLayout.CENTER ? -tw / 2f : -tw;
            }
            if (rot != 0f) {
                s.group.setPosition(f.x[i], f.y[i], 0f);
                s.group.setRotationZ(rot * rotSign * rotScale);
                s.txt.setPosition(dx, 0.82f * size, 0f); // nodes sit on their baseline (trap v26)
            } else {
                s.txt.setPosition(f.x[i] + dx, f.y[i] + 0.82f * size, 0f);
            }
            s.sx = f.x[i];
            s.sy = f.y[i];
            s.shownRot = rot;
        }
    }

    static IWrappedFont font(int style, int size) {
        Object f = HMITerminalImpl.fontLoader == null ? null : HMITerminalImpl.fontLoader.getFont(style, size);
        return f instanceof IWrappedFont ? (IWrappedFont) f : null;
    }

    static int textW(EALManager m, String s, IWrappedFont f, int size) {
        if (s.length() == 0) {
            return 0;
        }
        try {
            return m.getTextWidth(s, f);
        } catch (Throwable t) {
            return (int) (s.length() * size * 0.6f);
        }
    }

    // ---------------------------------------------------------------- wheel, commands

    /**
     * A press of the toggle key (TeleKeys, tele12). Two within 450 ms switch the autocross view on
     * or off.
     */
    static boolean isOn() {
        return on;
    }

    static boolean uiOpen() {
        return UI.isOpen();
    }

    /**
     * Our view or its menu is on screen: on, and on the map tab (the tick draws by the same two).
     * tele70: not shownVisible, that is only this jar's own nodes, hidden while ttvlive draws.
     */
    static boolean showing() {
        return on && mapNow;
    }

    /** tele66: on with the start animation, off with the closing one (the tick then switches off). */
    private static void flip(String how) {
        String s;
        if (TeleStart.cancel()) {
            s = "tele stays on (";
        } else if (on && mapNow && TeleStart.close()) {
            s = "tele off, closing (";
        } else {
            setOn(!on);
            if (on) {
                TeleStart.ask();
            }
            s = on ? "tele on (" : "tele off (";
        }
        TeleLog.note(s.concat(how).concat(")"));
    }

    /** tele65: the mute button; two presses within 600 ms, only with the map tab on the cockpit. */
    static void mute() {
        long now = System.currentTimeMillis();
        long d = now - lastMute;
        boolean dbl = d >= 0L && d < 600L;
        lastMute = dbl ? 0L : now;
        if (dbl && mapNow) {
            if (UI.isOpen()) {
                TeleUi.post(TeleUi.CLOSE); // tele67: also from the OpenHaldex menu
            }
            flip("mute twice");
        }
    }

    public static boolean press() {
        long now = System.currentTimeMillis();
        if (UI.isOpen()) {
            TeleUi.post(TeleUi.PRESS); // inside the pop-up the wheel press is its press
            lastPress = 0;
            return false;
        }
        boolean dbl = now - lastPress < 450L;
        lastPress = dbl ? 0 : now;
        if (dbl) {
            flip("double press");
        }
        return dbl;
    }

    public static String cmd(String arg) {
        java.util.StringTokenizer t = new java.util.StringTokenizer(arg == null ? "" : arg);
        String c = t.hasMoreTokens() ? t.nextToken() : "info";
        String a = t.hasMoreTokens() ? t.nextToken() : "";
        if (c.equals("apply")) {
            try {
                return TeleLink.apply(Integer.parseInt(a));
            } catch (NumberFormatException e) {
                return "tele apply N";
            }
        }
        return info();
    }

    private static void setOn(boolean v) {
        on = v;
        flag(v ? ON_FILE : OFF_FILE, true);
        flag(v ? OFF_FILE : ON_FILE, false);
    }

    private static void readSwitches() {
        on = ON_FILE.exists() || (DEFAULT_ON.exists() && !OFF_FILE.exists());
        demo = DEMO_FILE.exists();
        String dl = demo ? readLine(DEMO_FILE) : null;
        TeleLink.demoSweep = dl != null && dl.startsWith("sweep"); // tele54
        // tele58: ttovl touches the file every second while it draws; a stale file (ttovl gone
        // without cleaning up) gives the strip back to this view within 4-5 s (file times are whole seconds)
        long om = OVL_FILE.lastModified();
        long oa = System.currentTimeMillis() - om;
        boolean ovl = om > 0 && oa > -4000L && oa < 4000L;
        TeleOvl.on = ovl;
        TeleRef.poll(); // tele59
        TeleNat.poll(); // tele60
        TeleStart.readSwitches(); // tele65
        if (ovl != ovlStrip) {
            ovlStrip = ovl;
            TeleLog.note(ovl ? "tele ovl: ttovl draws the lit strip, edge and dark numbers; this view leaves them out, no shadows, no HMI rest pause"
                : "tele ovl: this view draws the whole strip again; shadows and HMI rest pause as set");
        }
        TeleKeys.install();
        TeleKeys.readSwitches();
        String sp = readLine(SHOT_FILE);
        if (sp != null) {
            SHOT_FILE.delete();
            TeleLog.note(shot(sp.length() > 0 ? sp : "/tmp/tt-shot.png"));
        }
        String bl = readLine(BEEP_FILE);
        if (bl != null) {
            BEEP_FILE.delete();
            TeleLog.note(beepCmd(bl));
        }
        // tele57 (user: "default the busy mode on so it has full power"): no HMI rest pause while ttovl runs
        hmiSleepWanted = HMISLEEP_RAM.exists() || HMISLEEP_FLASH.exists() || ovlStrip;
        String rl = readLine(RXLOG_FILE);
        if (rl != null || RXLOG_FILE.exists()) {
            RXLOG_FILE.delete();
            boolean auto = rl != null && rl.startsWith("auto");
            String num = auto ? rl.substring(4).trim() : rl;
            int sec = 10;
            try {
                sec = num == null || num.length() == 0 ? (auto ? 30 : 10) : Integer.parseInt(num.trim());
            } catch (NumberFormatException e) {
                sec = 10;
            }
            sec = sec < 2 ? 2 : sec > 30 ? 30 : sec;
            if (auto) {
                rxAutoSec = sec;
                TeleLog.note(new StringBuffer("tele rxlog: waiting for 15 km/h, then ").append(sec).append(" s").toString());
            } else {
                rxStart(sec, "now");
            }
        }
        String sbl = readLine(SHIFTBEEP_FILE);
        if (sbl == null) {
            sbl = readLine(SHIFTBEEP_FLASH);
        }
        if (sbl == null && SHIFTSOUND_BACKUP.exists()) {
            sbl = "loop";
        }
        shiftBeep = sbl == null || sbl.startsWith("off") ? null : sbl;
        rxSwitchTail();
    }

    /** tele53/54: start a receive trace of SEC seconds. */
    private static void rxStart(int sec, String why) {
        {
            long tn = System.currentTimeMillis();
            synchronized (ART) {
                JTRACE.setLength(0);
                jtFrom = tn;
            }
            TeleHmi.traceStart(tn);
            TeleLink.trace(sec, tn);
            TeleHmi.post(TeleHmi.STATS);
            lastHmiq = tn;
            TeleLog.note(new StringBuffer("tele rxlog: tracing ").append(sec).append(" s (").append(why)
                .append("; receive, drawn frames, HMI queue) to ").append(RXLOG_OUT.getPath()).toString());
        }
    }

    /** The rest of readSwitches after the shift sound (tele54 split; unchanged). */
    private static void rxSwitchTail() {
        String sh = readLine(SHIFT_RAM);
        if (sh == null) {
            sh = readLine(SHIFT_FLASH);
        }
        shiftLine = sh;
        themeOn = THEME_RAM.exists() || THEME_FLASH.exists();
        glide = !(GLIDE_OFF_RAM.exists() || GLIDE_OFF_FLASH.exists());
        String tk = readLine(TICK_RAM);
        if (tk == null) {
            tk = readLine(TICK_FLASH);
        }
        int tv = 0;
        try {
            tv = tk == null ? 0 : Integer.parseInt(tk.trim());
        } catch (NumberFormatException e) {
            tv = 0;
        }
        tickMs = tv < 10 || tv > 100 ? 0 : tv;
        String cl = readLine(CATCH_RAM);
        if (cl == null) {
            cl = readLine(CATCH_FLASH);
        }
        int cv = -1;
        if (cl != null || CATCH_RAM.exists() || CATCH_FLASH.exists()) {
            try {
                cv = cl == null ? 0 : Integer.parseInt(cl.trim());
            } catch (NumberFormatException e) {
                cv = 0;
            }
            cv = cv < 5 || cv > 200 ? 0 : cv;
        }
        catchMs = cv;
        // tele57 (user: "don't do unnecessary stuff like the shadows"): no shadows while ttovl runs
        shadows = !(SHADOWS_OFF_RAM.exists() || SHADOWS_OFF_FLASH.exists() || ovlStrip);
        if (!themeOn) {
            THEME[0] = null;
            THEME[1] = null;
            THEME_BAD[0] = false;
            THEME_BAD[1] = false;
        }
        String pm = readLine(PROBE_FILE);
        probeMode = pm == null ? -1 : pm.equals("img") ? 1 : 0;
        // Default -deg: on the car (tele1) +deg tilted the corner text against the slopes.
        String r = readLine(ROT_FILE);
        float scale = 1f;
        float sign = -1f;
        boolean off = false;
        if (r != null) {
            sign = 1f;
            if (r.startsWith("-")) {
                sign = -1f;
                r = r.substring(1);
            }
            if (r.equals("rad")) {
                scale = (float) (Math.PI / 180.0);
            } else if (r.equals("off")) {
                off = true;
            }
        }
        int fp = 70;
        String fl = readLine(FONT_FILE);
        if (fl != null) {
            try {
                fp = Math.max(30, Math.min(150, Integer.parseInt(fl)));
            } catch (NumberFormatException ignored) {
                // keep 70
            }
        }
        if (fp != fontPct) {
            fontPct = fp;
            rotGen = (rotGen + 1) & 0xFFF; // rebuild: text nodes keep the font they were made with
        }
        if (scale != rotScale || sign != rotSign || off != rotOff) {
            rotScale = scale;
            rotSign = sign;
            rotOff = off;
            rotGen = (rotGen + 1) & 0xFFF; // rebuild, so every node is placed again
        }
    }

    /** A cockpit screenshot through the stock call (the head unit writes the PNG). */
    private static String shot(String path) {
        try {
            EALManager m = TeleBoot.ealManager();
            if (m == null) {
                return "tt shot: HMI not up yet";
            }
            m.getTerminal().getFramework().getHMIService().takeScreenshot(0, path);
            return new StringBuffer("tt shot: requested ").append(path).toString();
        } catch (Throwable t) {
            return new StringBuffer("tt shot failed ").append(String.valueOf(t)).toString();
        }
    }

    /** "N [system|ring]", "default [system|ring]", "navi [CONN [TONE]]" or "stop". */
    private static String beepCmd(String l) {
        java.util.StringTokenizer t = new java.util.StringTokenizer(l);
        String a = t.hasMoreTokens() ? t.nextToken() : "";
        if (a.equals("own") || a.equals("own2") || a.equals("hold") || a.equals("tap") || a.equals("release")
            || a.equals("ring") || a.equals("tts") || a.equals("clients") || a.equals("pre") || a.equals("unmute")) {
            return TeleSound.cmd(a, t); // tele36 sound lab
        }
        if (a.equals("navi")) {
            int conn = 120;
            int tone = 14;
            try {
                conn = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : conn;
                tone = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : tone;
            } catch (NumberFormatException e) {
                // "navi system" from tt.sh: defaults
            }
            return TeleBeep.navi(conn, tone);
        }
        String which = t.hasMoreTokens() ? t.nextToken() : "system";
        if (a.equals("stop")) {
            return TeleBeep.stop();
        }
        if (a.equals("default")) {
            return TeleBeep.play(which, -1);
        }
        try {
            return TeleBeep.play(which, Integer.parseInt(a));
        } catch (NumberFormatException e) {
            return "tele beep: N [system|ring] | default | navi C T | own|own2 CL C T | hold CL C | tap T | release | ring CL C T MS | tts TEXT | clients | stop";
        }
    }

    /**
     * Shift tone test: once per rise past the shift point, re-armed 300 rpm below it.
     * tele36 "hold CLIENT CONN TONE": the audio connection is faded in from 800 rpm below the shift
     * point, the tone then plays without the connection set-up; released again 1100 rpm below.
     */
    private static void shiftTone(TeleLayout layout) {
        String sb = shiftBeep;
        if (sb == null || !sb.startsWith("direct")) {
            TeleShift.direct = null; // tele55
            String ds = TeleDirect.stop("direct mode off");
            if (ds != null) {
                TeleLog.note(ds);
            }
        }
        if (sb == null) {
            TeleShift.live = false;
            return;
        }
        int rpm = layout.link && layout.has[TeleLayout.CH_RPM] ? (layout.val[TeleLayout.CH_RPM] + 500) / 1000 : 0;
        if (sb.startsWith("direct")) {
            // tele55 "direct [CHANNEL] [RPM] [LEAD]": the shift sound straight into an NVIDIA audio
            // channel (run5: heard on ANN2 every time, no audio-manager connection needed). No
            // connection to hold; the shift thread starts and stops the player on each rpm frame.
            java.util.StringTokenizer t = new java.util.StringTokenizer(sb);
            t.nextToken();
            String dev = t.hasMoreTokens() ? t.nextToken() : "ann2";
            int red = 6200;
            int ld = 60;
            try {
                red = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : red;
                ld = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : ld;
            } catch (NumberFormatException e) {
                return;
            }
            if (shiftArmed) {
                shiftArmed = false;
                TeleSound.keep(false);
            }
            if (shiftOwn) {
                shiftOwn = false;
                TeleLog.note(TeleSound.release("direct mode"));
            }
            TeleShift.red = red;
            TeleShift.lead = ld < 0 ? 0 : ld > 500 ? 500 : ld;
            TeleShift.direct = dev;
            boolean rxLive = layout.link && (!demo || TeleLink.demoSweep);
            TeleShift.demoFeed = demo && TeleLink.demoSweep;
            TeleShift.live = rxLive;
            return;
        }
        if (sb.startsWith("loop") || sb.startsWith("quiet")) {
            // tele54: "quiet" = the ringtone repeats silently on a requested (not faded-in) connection
            // while armed and is only faded in at the shift point (user's idea; run4: silent until then)
            boolean quiet = sb.startsWith("quiet");
            TeleShift.quiet = quiet;
            // tele39 (user 2026-12-02): the shift sound (a ringtone slot holding the user's WAV)
            // repeats for as long as the shift lights show red: from the first red light through the
            // flashing and the limiter, until the revs drop 100 rpm below it. The ringtone connection
            // is faded in from 800 rpm below (a ringtone then starts in about 0.3 s instead of ~1 s)
            // and released 1100 rpm below.
            java.util.StringTokenizer t = new java.util.StringTokenizer(sb);
            t.nextToken();
            int cl;
            int conn = 87;
            int tone = 8; // tele40: ringtone slot 9 Kalimba (id 9 Bells never plays)
            try {
                cl = TeleSound.client(t.hasMoreTokens() ? t.nextToken() : "5");
                conn = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : conn;
                tone = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : tone;
            } catch (NumberFormatException e) {
                return;
            }
            // tele40 (user 2026-12-03): the sound starts at a fixed 6200 rpm (5th token overrides) and
            // stops 100 rpm below. In Tiptronic (selector ch 31 = 14) with drive select Dynamic the
            // connection stays held the whole time, so the sound starts without the fade-in.
            int red = 6200;
            int ld = 250; // tele56 (run7, user): 250 ms; tele55 had 150 (run5: heard 120-160 ms after the play call)
            try {
                red = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : red;
                ld = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : ld;
            } catch (NumberFormatException e) {
                return;
            }
            TeleShift.lead = ld < 0 ? 0 : ld > 500 ? 500 : ld;
            // tele53: with live board data the start and stop are decided on each received rpm frame
            // (TeleShift, raw rpm); this tick (smoothed rpm, waits on the HMI thread) only holds the
            // connection. Demo stays here.
            TeleShift.red = red;
            TeleShift.tone = tone;
            // tele54: the demo sweep feeds the same path as the board (TeleShift's demo feeder, 50 Hz)
            boolean rxLive = layout.link && (!demo || TeleLink.demoSweep);
            TeleShift.demoFeed = demo && TeleLink.demoSweep;
            TeleShift.live = rxLive;
            int sel = layout.has[TeleLayout.CH_SELECTOR] ? (layout.val[TeleLayout.CH_SELECTOR] + 500) / 1000 : -1;
            // tele46 (user 2026-12-03): demo mode keeps the connection held too, so the demo sweep's
            // shift sound starts without the fade-in
            boolean armed = demo || layout.link && sel == 14 && TeleDrive.dynamic();
            if (armed != shiftArmed) {
                shiftArmed = armed;
                TeleSound.keep(armed);
                TeleLog.note(new StringBuffer("tele shift sound: ").append(armed ? "armed" : "disarmed").append(" (selector ")
                    .append(sel).append(", ").append(TeleDrive.status()).append(demo ? ", demo" : "").append(")").toString());
            }
            boolean held = quiet ? TeleSound.quietArmed(cl, conn) : TeleSound.held(cl, conn);
            boolean loop = quiet ? TeleSound.quietLoud() : TeleSound.shiftLooping();
            long nowMs = System.currentTimeMillis();
            boolean near = rpm > 0 && rpm >= red - 800;
            if (!held && (near || armed) && nowMs >= shiftHoldAt) {
                shiftHoldAt = nowMs + (armed ? 3000L : 1000L); // retry a failed hold every 1-3 s, not every frame
                shiftOwn = true;
                TeleLog.note(new StringBuffer("tele shift sound: ").append(quiet ? "quiet arm" : "hold").append(" at ").append(rpm)
                    .append(" rpm").append(armed ? " (armed)" : "").append(": ")
                    .append(quiet ? TeleSound.quietArm(cl, conn, tone) : TeleSound.hold(cl, conn)).toString());
            } else if (held && shiftOwn && !loop && !armed && rpm < red - 1100) {
                shiftOwn = false;
                TeleLog.note(TeleSound.release("below the shift lights"));
            }
            if (rxLive) {
                return;
            }
            if (!loop && rpm > 0 && rpm >= red) {
                String r = quiet ? TeleSound.quietUp() : TeleSound.loopStart(tone);
                if (r != null) {
                    TeleLog.note(new StringBuffer("tele shift sound at ").append(rpm).append(" rpm (from ").append(red)
                        .append("): ").append(r).toString());
                }
            } else if (loop && rpm < red - 100) {
                TeleLog.note(new StringBuffer("tele shift sound off at ").append(rpm).append(" rpm: ")
                    .append(quiet ? TeleSound.quietDown() : TeleSound.shiftLoopStop()).toString());
            }
            return;
        }
        TeleShift.live = false;
        if (sb.startsWith("hold")) {
            java.util.StringTokenizer t = new java.util.StringTokenizer(sb);
            t.nextToken();
            int cl;
            int conn = 120;
            int tone = 17;
            try {
                cl = TeleSound.client(t.hasMoreTokens() ? t.nextToken() : "touchpad");
                conn = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : conn;
                tone = t.hasMoreTokens() ? Integer.parseInt(t.nextToken()) : tone;
            } catch (NumberFormatException e) {
                return;
            }
            boolean held = TeleSound.held(cl, conn);
            if (!held && rpm >= layout.shiftRpm - 800 && rpm > 0) {
                TeleLog.note(new StringBuffer("tele shift hold at ").append(rpm).append(" rpm: ")
                    .append(TeleSound.hold(cl, conn)).toString());
            } else if (held && rpm < layout.shiftRpm - 1100) {
                TeleLog.note(TeleSound.release("below the shift point"));
            }
            if (beepArmed && rpm >= layout.shiftRpm) {
                beepArmed = false;
                TeleLog.note(new StringBuffer("tele shift tone at ").append(rpm).append(" rpm: ")
                    .append(TeleSound.tap(tone, false)).toString());
            } else if (!beepArmed && rpm < layout.shiftRpm - 300) {
                beepArmed = true;
            }
            return;
        }
        if (beepArmed && rpm >= layout.shiftRpm) {
            beepArmed = false;
            TeleLog.note(new StringBuffer("tele shift tone at ").append(rpm).append(" rpm: ").append(beepCmd(sb))
                .toString());
        } else if (!beepArmed && rpm < layout.shiftRpm - 300) {
            beepArmed = true;
        }
    }

    private static void flag(File f, boolean v) {
        try {
            if (v) {
                new FileOutputStream(f).close();
            } else {
                f.delete();
            }
        } catch (Throwable ignored) {
            // the field still holds the state until the next restart
        }
    }

    static String info() {
        synchronized (ART) {
            return new StringBuffer("tele on=").append(on).append(" demo=").append(demo).append(" map=").append(mapNow)
                .append(" visible=").append(shownVisible).append(" jobs=").append(jobs).append(" jobMax=")
                .append(jobMsMax).append("ms art=").append(ART.size()).append(" rot=")
                .append(rotOff ? 0f : rotSign * rotScale).append(" probe=").append(probeMode).append(' ').append(probeInfo)
                .append(' ').append(TeleLink.info()).toString();
        }
    }

    private static int readKey() {
        try {
            String l = readLine(KEY_FILE);
            return l == null ? 0 : (int) Long.parseLong(l);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Sets the layout's per-gear shift points from the switch file (tick thread, on change). */
    private static void applyShift(TeleLayout t) {
        String sh = shiftLine;
        if (sh == null ? shiftApplied == null : sh.equals(shiftApplied)) {
            return;
        }
        shiftApplied = sh;
        int[] def = {0, 6000, 6300, 6400, 6400, 6400, 6400, 6400, 0, 0}; // tele43
        System.arraycopy(def, 0, t.gearShift, 0, def.length);
        if (sh != null) {
            java.util.StringTokenizer tk = new java.util.StringTokenizer(sh);
            int g = 1;
            while (tk.hasMoreTokens() && g < t.gearShift.length) {
                try {
                    int v = Integer.parseInt(tk.nextToken());
                    t.gearShift[g] = v >= 3000 && v <= 7500 ? v : 0;
                } catch (NumberFormatException e) {
                    t.gearShift[g] = 0;
                }
                g++;
            }
        }
        TeleLog.note(new StringBuffer("tele shift points: ").append(sh == null ? "default 6000 6300 6400..." : sh).toString());
    }

    private static String readLine(File f) {
        if (!f.exists()) {
            return null;
        }
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
            try {
                String l = r.readLine();
                return l == null ? null : l.trim();
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
