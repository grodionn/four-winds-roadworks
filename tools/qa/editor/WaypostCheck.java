import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;

/** Exercise the motion code on the client thread without placing blocks or changing the save. */
final class WaypostCheck extends EditorCheck {
    private static final int SIGNS=32;

    static void run(Object game) throws Exception {
        Object level=field(game,"level");
        Class<?> motion=type("dev.fourwinds.roads.client.WaypostMotion");
        Class<?> sign=type("net.minecraft.world.level.block.entity.SignBlockEntity");
        Class<?> pos=type("net.minecraft.core.BlockPos");
        Class<?> direction=type("net.minecraft.core.Direction");
        var makePos=pos.getConstructor(int.class,int.class,int.class);
        var makeSign=sign.getConstructor(pos,type("net.minecraft.world.level.block.state.BlockState"));
        Object arms=Array.newInstance(direction,4);
        for (int i=0;i<4;i++) Array.set(arms,i,direction.getField(new String[]{"EAST","WEST","NORTH","SOUTH"}[i]).get(null));
        float[] heights={19.5f,19.5f,12.5f,12.5f};
        Method frame=motion.getDeclaredMethod("frame",sign,arms.getClass(),float[].class,float.class);
        frame.setAccessible(true);
        var moving=motion.getDeclaredField("MOVING");
        moving.setAccessible(true);
        Object[] signs=render(()->{
            Object state=call(type("net.minecraft.world.level.block.Blocks").getField("OAK_SIGN").get(null),"defaultBlockState");
            Object origin=call(field(game,"player"),"blockPosition");
            int x=(int)call(origin,"getX"), y=(int)call(origin,"getY"), z=(int)call(origin,"getZ");
            Object[] group=new Object[SIGNS];
            for (int i=0;i<SIGNS;i++) {
                // Two grids, one inside and one outside the entity lookup radius.
                var at=makePos.newInstance(x+(i<16?0:64)+(i%4)*2,y,z+(i%16/4)*2);
                group[i]=makeSign.newInstance(at,state);
                call(group[i],"setLevel",level);
            }
            return group;
        });
        float[][] buffers=new float[SIGNS][];
        long[] ticks={Long.MIN_VALUE,0};
        until("waypost motion on 20 distinct ticks",()->render(()->{
            long tick=(long)call(level,"getGameTime");
            if (tick==ticks[0]) return false;
            ticks[0]=tick;
            var motions=(Map<?,?>)moving.get(null);
            for (int i=0;i<SIGNS;i++) {
                Object post=signs[i];
                float[] values=(float[])frame.invoke(null,post,arms,heights,0.5f);
                check(values.length==20 && (buffers[i]==null || values==buffers[i]),"lost motion buffer");
                buffers[i]=values;
                for (float v:values) check(Float.isFinite(v),"invalid arm angle");
                var snapshot=values.clone();
                var state=motions.get(post);
                check(state!=null && (long)field(state,"time")==tick,"motion did not reach current tick");
                Object second=frame.invoke(null,post,arms,heights,0.5f);
                check(second==values && Arrays.equals(values,snapshot),"same tick changed arm angles");
            }
            return ++ticks[1]>=20;
        }));
        say("PASS wayposts 16 near 16 distant 20 ticks 1280 frame calls");
    }
}
