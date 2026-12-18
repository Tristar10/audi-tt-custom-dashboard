package local.tt;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * tele58: live rpm for ttovl (the native overlay that draws the rev strip on layer 61).
 *
 * While the overlay runs (TeleView.ovlStrip), every rpm the board sends is passed straight on to
 * ttovl from the receive thread, so the strip no longer waits for this view's tick or the HMI's
 * queue. The tick thread adds a heartbeat with what ttovl cannot know itself: is the view on
 * screen, is the link up, demo sweep or live, the shift point for the current gear.
 *
 * Packet, 16 bytes, big-endian, to 127.0.0.1:PORT:
 *   "TOV1", rpm (int, plain rpm; -1 = heartbeat only), shift point (int), flags (int: 1 link,
 *   2 view showing, 4 demo sweep).
 * ttovl blanks itself when the view is off or nothing has come for 500 ms.
 *
 * Java 1.4 class library.
 */
final class TeleOvl {
    static final int PORT = 49171;
    static final int LINK = 1;
    static final int SHOW = 2;
    static final int DEMO = 4;

    /** TeleView: the overlay runs (the switch file is fresh). */
    static volatile boolean on;
    /** Last heartbeat's shift point and flags, reused by the receive thread's packets. */
    private static volatile int shift = 6000;
    private static volatile int flags;

    private static final Object LOCK = new Object();
    private static DatagramSocket sock;
    private static InetAddress local;
    private static final byte[] BUF = new byte[16];
    private static int fails;

    private TeleOvl() {
    }

    /** Receive thread, each frame that carries rpm (value x 1000). Never blocks for long. */
    static void rpm(int milli) {
        if (!on) {
            return;
        }
        send((milli + 500) / 1000, shift, flags | LINK);
    }

    /**
     * Tick thread, every tick. sweep: the demo sweep (ttovl runs the same sweep on the same clock);
     * board: the rpm comes from the board through the receive thread, so the heartbeat carries only
     * the state (-1); otherwise (other demo values, no link) it carries this tick's rpm.
     */
    static void tick(boolean show, boolean link, boolean sweep, boolean board, int shiftRpm, int rpm) {
        shift = shiftRpm;
        flags = (link ? LINK : 0) | (show ? SHOW : 0) | (sweep ? DEMO : 0);
        if (!on) {
            return;
        }
        send(board && link && !sweep ? -1 : link ? rpm : 0, shift, flags);
    }

    private static void send(int rpm, int sh, int fl) {
        synchronized (LOCK) {
            try {
                if (sock == null) {
                    if (fails > 20) {
                        return;
                    }
                    local = InetAddress.getByName("127.0.0.1");
                    sock = new DatagramSocket();
                }
                BUF[0] = 'T';
                BUF[1] = 'O';
                BUF[2] = 'V';
                BUF[3] = '1';
                put(4, rpm);
                put(8, sh);
                put(12, fl);
                sock.send(new DatagramPacket(BUF, 16, local, PORT));
            } catch (Throwable t) {
                // nobody listening is fine (UDP); a broken socket is made again, a few times at most
                if (fails++ < 3) {
                    TeleLog.note(new StringBuffer("tele ovl send: ").append(String.valueOf(t)).toString());
                }
                try {
                    if (sock != null) {
                        sock.close();
                    }
                } catch (Throwable ignored) {
                }
                sock = null;
            }
        }
    }

    private static void put(int o, int v) {
        BUF[o] = (byte) (v >>> 24);
        BUF[o + 1] = (byte) (v >>> 16);
        BUF[o + 2] = (byte) (v >>> 8);
        BUF[o + 3] = (byte) v;
    }
}
