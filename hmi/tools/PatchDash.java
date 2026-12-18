import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Builds the dashboard-only add-on classes from the car's own converted HMI.
 *
 * usage: PatchDash stock.jar classdir(javac output) outdir
 *
 * Two stock classes get one call at the start of one method each; the stock body always runs
 * afterwards. Both are class version 46 (version-49 stock classes are never touched: overriding
 * those stopped navigation from starting on the car).
 *   1. DisplayManagerEvo.setupKDKBackground(IZ)V   -> TeleBoot.skin(skin)       (MMI start)
 *   2. static AnimationMIB2HighSport.setViewSize(eal, layout, small)
 *                                                  -> TeleBoot.stage(eal, small) (view size)
 * Then every class javac produced (all local/tt) is rewritten to the stock class version without
 * stack-map frames, so the unit's J9 loads it like the stock classes.
 */
public final class PatchDash implements Opcodes {
    static final String BOOT = "local/tt/TeleBoot";

    static byte[] read(String jar, String cls) throws Exception {
        try (ZipFile zip = new ZipFile(jar)) {
            ZipEntry e = zip.getEntry(cls + ".class");
            if (e == null) throw new IllegalStateException("stock class missing: " + cls);
            try (InputStream in = zip.getInputStream(e)) { return in.readAllBytes(); }
        }
    }

    /** Inserts loads of the given argument slots and one static call at the start of one method. */
    static int patch(String jar, String outdir, String cls, String method, String desc, boolean isStatic,
                     int[][] loads, String hook, String hookDesc) throws Exception {
        ClassNode cn = new ClassNode();
        new ClassReader(read(jar, cls)).accept(cn, 0);
        if (cn.version != V1_2) throw new IllegalStateException(cls + " version " + cn.version + ", expected 46");
        int n = 0;
        for (MethodNode m : cn.methods) {
            if (!m.name.equals(method) || !m.desc.equals(desc)) continue;
            if (((m.access & ACC_STATIC) != 0) != isStatic)
                throw new IllegalStateException(cls + "." + method + (isStatic ? " is not static" : " is static"));
            InsnList pre = new InsnList();
            for (int[] l : loads) pre.add(new VarInsnNode(l[0], l[1]));
            pre.add(new MethodInsnNode(INVOKESTATIC, BOOT, hook, hookDesc, false));
            m.instructions.insert(pre);
            n++;
        }
        if (n != 1) throw new IllegalStateException("expected one " + cls + "." + method + desc + ", found " + n);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        write(Path.of(outdir, cls + ".class"), cw.toByteArray());
        System.out.println("patched " + cls + "." + method + " -> TeleBoot." + hook + " (class version " + cn.version + ")");
        return cn.version;
    }

    public static void main(String[] args) throws Exception {
        int version = patch(args[0], args[2], "de/audi/tghu/fwhmi/evo/DisplayManagerEvo", "setupKDKBackground", "(IZ)V",
            false, new int[][] { { ILOAD, 1 } }, "skin", "(I)V");
        patch(args[0], args[2], "de/esolutions/hmi/widgets/audi/evo/high/AnimationMIB2HighSport", "setViewSize",
            "(Lde/esolutions/hmi/widgets/audi/base/eal/EALManager;Lde/esolutions/hmi/widgets/audi/base/Layout;Z)V",
            true, new int[][] { { ALOAD, 0 }, { ILOAD, 2 } }, "stage", "(Ljava/lang/Object;Z)V");

        Path root = Path.of(args[1]);
        int rewritten = 0;
        try (var files = Files.walk(root)) {
            for (Path p : (Iterable<Path>) files.sorted()::iterator) {
                if (!p.toString().endsWith(".class") || p.getFileName().toString().startsWith("._")) continue;
                ClassNode c = new ClassNode();
                new ClassReader(Files.readAllBytes(p)).accept(c, ClassReader.SKIP_FRAMES);
                if (!c.name.startsWith("local/tt/Tele")) throw new IllegalStateException("unexpected class " + c.name);
                if (c.signature != null) throw new IllegalStateException(c.name + " uses generics");
                for (MethodNode m : c.methods) {
                    if (m.signature != null || (m.access & (ACC_BRIDGE | ACC_VARARGS | ACC_SYNTHETIC)) != 0)
                        throw new IllegalStateException(c.name + "." + m.name + " uses a newer language feature");
                    for (var insn : m.instructions) {
                        if (insn.getOpcode() == INVOKEDYNAMIC) throw new IllegalStateException(c.name + " uses invokedynamic");
                        if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals("java/lang/StringBuilder"))
                            throw new IllegalStateException(c.name + "." + m.name + " uses StringBuilder");
                    }
                }
                c.version = version;
                ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
                c.accept(w);
                write(Path.of(args[2], c.name + ".class"), w.toByteArray());
                rewritten++;
            }
        }
        if (rewritten < 25) throw new IllegalStateException("expected the Tele* classes, rewrote " + rewritten);
        System.out.println("rewrote " + rewritten + " dashboard classes to class version " + version);
    }

    static void write(Path p, byte[] b) throws Exception {
        Files.createDirectories(p.getParent());
        Files.write(p, b);
    }
}
