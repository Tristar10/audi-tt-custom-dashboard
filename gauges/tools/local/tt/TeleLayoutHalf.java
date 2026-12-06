package local.tt;

/** PC-only bridge (not in the jar): TeleLayout's package-private strip geometry for OvlStrip. */
public final class TeleLayoutHalf {
    private TeleLayoutHalf() {
    }

    public static double half(double s) {
        return TeleLayout.half(s);
    }

    public static void tp(double s, double[] o) {
        TeleLayout.tp(s, o);
    }

    public static double tpLen() {
        return TeleLayout.tpLen();
    }

    public static int mix(int a, int b, float t) {
        return TeleLayout.mix(a, b, t);
    }

    public static double rpmToS(TeleLayout t, int rpm) {
        return t.rpmToS(rpm);
    }
}
