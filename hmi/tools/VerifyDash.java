import java.io.PrintWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.util.CheckClassAdapter;

/**
 * Bytecode verification of every class in the built dashboard jar against the stock HMI.
 *
 * usage: VerifyDash stock.jar outdir
 */
public final class VerifyDash {
    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[1]);
        URLClassLoader loader = new URLClassLoader(
            new URL[] { out.toUri().toURL(), Path.of(args[0]).toUri().toURL() }, null);
        java.util.List<String> all = new java.util.ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.walk(out)) {
            s.filter(f -> f.toString().endsWith(".class") && !f.getFileName().toString().startsWith("._"))
                .map(f -> out.relativize(f).toString().replace('\\', '/')).sorted().forEach(all::add);
        }
        if (!all.contains("de/audi/tghu/fwhmi/evo/DisplayManagerEvo.class")
            || !all.contains("de/esolutions/hmi/widgets/audi/evo/high/AnimationMIB2HighSport.class")
            || !all.contains("local/tt/TeleBoot.class")) {
            System.out.println("VERIFY FAILED: a hook class is missing");
            System.exit(1);
        }
        boolean ok = true;
        for (String c : all) {
            byte[] b = Files.readAllBytes(out.resolve(c));
            java.io.StringWriter sw = new java.io.StringWriter();
            CheckClassAdapter.verify(new ClassReader(b), loader, false, new PrintWriter(sw));
            String report = sw.toString().trim();
            int version = ((b[6] & 0xff) << 8) | (b[7] & 0xff);
            if (report.isEmpty()) {
                System.out.println("verified " + c + " (class version " + version + ")");
            } else {
                ok = false;
                System.out.println("VERIFY FAILED " + c + ":\n" + report);
            }
        }
        System.out.println(all.size() + " classes, " + (all.size() - 2) + " of them ours");
        if (!ok) System.exit(1);
    }
}
