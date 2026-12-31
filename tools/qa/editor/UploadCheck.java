import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import static org.objectweb.asm.Opcodes.*;

/** Count completed screen uploads in the test JVM only. All counter reads are on the render thread. */
public final class UploadCheck extends EditorCheck implements ClassFileTransformer {
    private static final String SCREEN = "dev/fourwinds/roads/client/PreviewScreen";
    private static final String COUNT = "qaMapUploads";
    private static final String SAMPLERS = "dev/fourwinds/roads/client/PreviewSamplers";
    private static final String IN_PAINT = "qaSamplersInPaint";

    public static void premain(String options, Instrumentation inst) throws Exception {
        inst.addTransformer(new UploadCheck());
        observer = UploadCheck::idle;
        EditorCheck.premain(options, inst);
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] code) {
        if (!SCREEN.equals(name)) return null;
        var reader = new ClassReader(code);
        var writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override
            public void visitEnd() {
                super.visitField(ACC_PRIVATE, COUNT, "I", null, null).visitEnd();
                super.visitField(ACC_PRIVATE, IN_PAINT, "Z", null, null).visitEnd();
                super.visitEnd();
            }

            @Override
            public MethodVisitor visitMethod(int access, String method, String descriptor, String sig,
                    String[] exceptions) {
                var next = super.visitMethod(access, method, descriptor, sig, exceptions);
                if (method.equals("paint") && descriptor.equals("(Lnet/minecraft/client/gui/GuiGraphics;IIF)V")) {
                    return new MethodVisitor(ASM9, next) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            super.visitVarInsn(ALOAD, 0);
                            super.visitMethodInsn(INVOKESTATIC, SAMPLERS, "active", "()Z", false);
                            super.visitFieldInsn(PUTFIELD, SCREEN, IN_PAINT, "Z");
                        }
                    };
                }
                if (!method.equals("upload") || !descriptor.equals("([III)V")) return next;
                return new MethodVisitor(ASM9, next) {
                    @Override
                    public void visitInsn(int op) {
                        if (op == RETURN) {
                            super.visitVarInsn(ALOAD, 0);
                            super.visitInsn(DUP);
                            super.visitFieldInsn(GETFIELD, SCREEN, COUNT, "I");
                            super.visitInsn(ICONST_1);
                            super.visitInsn(IADD);
                            super.visitFieldInsn(PUTFIELD, SCREEN, COUNT, "I");
                        }
                        super.visitInsn(op);
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }

    private static int uploads(Editor e) throws Exception {
        return render(() -> {
            int count = (int) field(e.map(), COUNT);
            Class<?> samplers;
            try {
                samplers = type(SAMPLERS.replace('/', '.'));
            } catch (ClassNotFoundException beforeOptimisation) {
                return count;
            }
            check((boolean) field(e.map(), IN_PAINT), "map did not enter its sampler scope");
            check(!(boolean) samplers.getMethod("active").invoke(null), "sampler scope leaked into the next frame");
            return count;
        });
    }

    private static long noiseValues(Editor e) throws Exception {
        return render(() -> {
            Object noise;
            try {
                noise = field(e.map(), "noise");
            } catch (NoSuchFieldException olderBuild) {
                return -1L;
            }
            if ((boolean) field(noise, "disabled")) return -1L;
            return (boolean) field(noise, "submitted") ? -2L : (long) field(noise, "computed");
        });
    }

    private static void idle(Editor e) throws Exception {
        var bean = ManagementFactory.getThreadMXBean();
        int before = uploads(e);
        check(before > 0, "no initial upload recorded");
        var known = render(() -> Set.copyOf(((Map<?, ?>) field(e.session(), "groundTiles")).keySet()));
        // The final fence can signal after the CPU publishes the map.
        until("collection of the last noise batch", () -> noiseValues(e) != -2);
        long initialNoise = noiseValues(e);
        var start = System.nanoTime();
        for (int minute = 0; minute <= 5; minute++) {
            if (minute != 0) Thread.sleep(60_000);
            var cpu = new TreeMap<Long, Long>();
            for (var t : Thread.getAllStackTraces().keySet()) {
                if (t.getName().startsWith("Four Winds preview") && bean.isThreadCpuTimeSupported())
                    cpu.put(t.threadId(), bean.getThreadCpuTime(t.threadId()));
            }
            int count = uploads(e);
            long noise = noiseValues(e);
            int queued = e.pool().getQueue().size(), active = e.pool().getActiveCount();
            say("IDLE minute=" + minute + " elapsedMs=" + (System.nanoTime() - start) / 1_000_000 +
                    " uploads=" + count + " queued=" + queued + " active=" + active +
                    " heapBytes=" + ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() +
                    " noiseValues=" + noise + " cpuNs=" + cpu);
            check(noise == initialNoise && noise != -2, "noise computation continued after the map settled");
            check(count == before && queued == 0 && active == 0, "unexpected work on a settled map");
        }
        // A pan must cause a real upload and sample new terrain. Restore the view before testing edits.
        for (int dx : new int[]{-128, 128}) {
            int last = uploads(e);
            render(() -> {
                check((boolean) call(e.map(), "pressed", 320d, 180d, 2), "cannot start pan");
                call(e.map(), "dragged", 320d + dx, 180d, 2);
                call(e.map(), "released", 320d + dx, 180d, 2);
                return null;
            });
            until("upload after pan", () -> uploads(e) > last);
            settle(e);
            if (dx < 0)
                check(render(() -> !known.containsAll(((Map<?, ?>) field(e.session(), "groundTiles")).keySet())),
                        "pan never reached new terrain");
        }
        until("collection after pan", () -> noiseValues(e) != -2);
        say("PASS idle and resume uploads=" + before + "->" + uploads(e) + " noiseValues=" + initialNoise + "->"
                + noiseValues(e));
    }
}
