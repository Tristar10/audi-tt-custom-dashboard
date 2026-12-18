package local.tt;

import java.io.File;
import java.io.FileOutputStream;

/**
 * The dashboard's log, /tmp/tt-dash.log: one line per note, starting with
 * System.currentTimeMillis() % 100000000 (the head unit's clock may be hours off; only the
 * differences count). At 256 KB the file moves to /tmp/tt-dash.log.1. In the CarPlay jar the
 * same rotation never happened on the car (logs of 560 KB), so if the rename does not work the
 * file is started again from empty instead.
 *
 * Java 1.4 class library.
 */
final class TeleLog {
    private static final File LOG = new File("/tmp/tt-dash.log");
    private static final File OLD = new File("/tmp/tt-dash.log.1");
    private static final long LIMIT = 256L * 1024L;
    private static final Object LOCK = new Object();

    private TeleLog() {
    }

    static void note(String line) {
        synchronized (LOCK) {
            try {
                boolean append = true;
                if (LOG.length() >= LIMIT) {
                    OLD.delete();
                    if (!LOG.renameTo(OLD) || LOG.exists()) {
                        append = false;
                    }
                }
                FileOutputStream out = new FileOutputStream(LOG.getPath(), append);
                try {
                    StringBuffer b = new StringBuffer();
                    b.append(System.currentTimeMillis() % 100000000L).append(' ').append(line).append('\n');
                    out.write(b.toString().getBytes());
                } finally {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
