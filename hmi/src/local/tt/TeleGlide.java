package local.tt;

/**
 * Glide (tele17, wiki/Telemetry.md): the gauges move smoothly between data updates instead of
 * stepping at the link's 20 Hz. For each moving channel it keeps the last two samples and, at every
 * tick, shows the value on the line between them, one sample late (about 50 ms at 20 Hz). A new
 * sample is noticed when any of the channels changes. Shared by the head unit and the simulator.
 * Pure Java 1.4.
 */
public final class TeleGlide {
    /** The channels that move continuously; gear, preset, temperatures are left alone. */
    public static final int[] CH = {TeleLayout.CH_RPM, TeleLayout.CH_SPEED, TeleLayout.CH_PEDAL, TeleLayout.CH_BOOST,
        TeleLayout.CH_BRAKE, TeleLayout.CH_HX_TARGET, TeleLayout.CH_HX_ACTUAL};

    private final int[] last = new int[TeleLayout.CHANNELS];
    private final double[] prev = new double[TeleLayout.CHANNELS];
    private final double[] cur = new double[TeleLayout.CHANNELS];
    private long prevAt;
    private long curAt;
    // tele51 catch-up state, per channel
    private final double[] shown = new double[TeleLayout.CHANNELS];
    private final double[] from = new double[TeleLayout.CHANNELS];
    private final double[] to = new double[TeleLayout.CHANNELS];
    private final long[] segAt = new long[TeleLayout.CHANNELS];
    private final long[] seenAt = new long[TeleLayout.CHANNELS];
    private final boolean[] live = new boolean[TeleLayout.CHANNELS];
    private long lastNow; // tele52: the previous catch-up tick

    /** tele51: forget the catch-up positions (view hidden, or catch-up turned off). */
    public void reset() {
        for (int i = 0; i < live.length; i++) {
            live[i] = false;
        }
    }

    /**
     * tele51 catch-up: when a new sample of a channel arrives, the shown value goes in a straight
     * line from where it is now to the new value within ms, timed from the sample's arrival, then
     * holds. at[k]: arrival time of the sample of CH[k] (0: unknown, e.g. demo; then a changed
     * value counts as a new sample, timed from now). Call once per tick after the layout's values
     * were filled in.
     */
    public void catchUp(TeleLayout t, long now, long[] at, int ms) {
        double span = ms < 1 ? 1.0 : (double) ms;
        long prevTick = lastNow > 0 && lastNow < now ? lastNow : now;
        lastNow = now;
        for (int k = 0; k < CH.length; k++) {
            int ch = CH[k];
            if (!t.has[ch]) {
                live[ch] = false;
                continue;
            }
            int v = t.val[ch];
            long a = at[k];
            if (!live[ch]) {
                live[ch] = true;
                shown[ch] = v;
                from[ch] = v;
                to[ch] = v;
                segAt[ch] = now;
                seenAt[ch] = a;
                continue;
            }
            boolean fresh = a > 0 ? a != seenAt[ch] : v != to[ch];
            if (fresh) {
                from[ch] = shown[ch];
                to[ch] = v;
                // tele52: no arrival time (demo): it came after the previous tick, not now (a new
                // value every tick restarted the move at 0 % and froze the needle)
                segAt[ch] = a > 0 && a <= now ? a : prevTick;
                seenAt[ch] = a;
            }
            double f = (now - segAt[ch]) / span;
            if (f >= 1.0) {
                shown[ch] = to[ch];
            } else if (f > 0.0) {
                shown[ch] = from[ch] + (to[ch] - from[ch]) * f;
            } else {
                shown[ch] = from[ch];
            }
            t.val[ch] = (int) Math.round(shown[ch]);
        }
    }

    /**
     * Call once per tick after the layout's values were filled in. sample: true when the caller
     * knows a new sample arrived (demo); false lets the glide detect it by a changed value.
     */
    public void apply(TeleLayout t, long now, boolean sample) {
        boolean changed = sample;
        if (!changed) {
            for (int k = 0; k < CH.length; k++) {
                if (t.val[CH[k]] != last[CH[k]]) {
                    changed = true;
                }
            }
        }
        if (changed) {
            prevAt = curAt;
            curAt = now;
            for (int k = 0; k < CH.length; k++) {
                int ch = CH[k];
                prev[ch] = cur[ch];
                cur[ch] = t.val[ch];
                last[ch] = t.val[ch];
            }
        }
        if (prevAt <= 0 || curAt <= prevAt || curAt - prevAt > 500) {
            return; // no rhythm yet, or a gap: show the values as they are
        }
        double f = Math.min(1.0, (now - curAt) / (double) (curAt - prevAt));
        for (int k = 0; k < CH.length; k++) {
            int ch = CH[k];
            if (t.has[ch]) {
                t.val[ch] = (int) Math.round(prev[ch] + (cur[ch] - prev[ch]) * f);
            }
        }
    }
}
