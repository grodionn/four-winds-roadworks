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
    private static final String SCREEN="dev/fourwinds/roads/client/PreviewScreen";
    private static final String COUNT="qaMapUploads";

    public static void premain(String options, Instrumentation inst) throws Exception {
        inst.addTransformer(new UploadCheck());
        observer=UploadCheck::idle;
        EditorCheck.premain(options,inst);
    }

    @Override public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] code) {
        if (!SCREEN.equals(name)) return null;
        var reader=new ClassReader(code);
        var writer=new ClassWriter(reader,ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(ASM9,writer) {
            @Override public void visitEnd() {
                super.visitField(ACC_PRIVATE,COUNT,"I",null,null).visitEnd();
                super.visitEnd();
            }
            @Override public MethodVisitor visitMethod(int access,String method,String descriptor,String sig,String[] exceptions) {
                var next=super.visitMethod(access,method,descriptor,sig,exceptions);
                if (!method.equals("upload") || !descriptor.equals("([III)V")) return next;
                return new MethodVisitor(ASM9,next) {
                    @Override public void visitInsn(int op) {
                        if (op==RETURN) {
                            super.visitVarInsn(ALOAD,0);
                            super.visitInsn(DUP);
                            super.visitFieldInsn(GETFIELD,SCREEN,COUNT,"I");
                            super.visitInsn(ICONST_1);
                            super.visitInsn(IADD);
                            super.visitFieldInsn(PUTFIELD,SCREEN,COUNT,"I");
                        }
                        super.visitInsn(op);
                    }
                };
            }
        },0);
        return writer.toByteArray();
    }

    private static int uploads(Editor e) throws Exception {
        return render(()->(int)field(e.map(),COUNT));
    }

    private static void idle(Editor e) throws Exception {
        var bean=ManagementFactory.getThreadMXBean();
        int before=uploads(e);
        check(before>0,"no initial upload recorded");
        var known=render(()->Set.copyOf(((Map<?,?>)field(e.session(),"groundTiles")).keySet()));
        var start=System.nanoTime();
        for (int minute=0;minute<=5;minute++) {
            if (minute!=0) Thread.sleep(60_000);
            var cpu=new TreeMap<Long,Long>();
            for (var t:Thread.getAllStackTraces().keySet()) {
                if (t.getName().startsWith("Four Winds preview") && bean.isThreadCpuTimeSupported())
                    cpu.put(t.threadId(),bean.getThreadCpuTime(t.threadId()));
            }
            int count=uploads(e);
            int queued=e.pool().getQueue().size(), active=e.pool().getActiveCount();
            say("IDLE minute="+minute+" elapsedMs="+(System.nanoTime()-start)/1_000_000+
                    " uploads="+count+" queued="+queued+" active="+active+
                    " heapBytes="+ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()+
                    " cpuNs="+cpu);
            check(count==before && queued==0 && active==0,"unexpected work on a settled map");
        }
        // A pan must cause a real upload and sample new terrain. Restore the view before testing edits.
        for (int dx:new int[]{-128,128}) {
            int last=uploads(e);
            render(()->{
                check((boolean)call(e.map(),"pressed",320d,180d,2),"cannot start pan");
                call(e.map(),"dragged",320d+dx,180d,2);
                call(e.map(),"released",320d+dx,180d,2);
                return null;
            });
            until("upload after pan",()->uploads(e)>last);
            settle(e);
            if (dx<0) check(render(()->!known.containsAll(((Map<?,?>)field(e.session(),"groundTiles")).keySet())),
                    "pan never reached new terrain");
        }
        say("PASS idle and resume uploads="+before+"->"+uploads(e));
    }
}
