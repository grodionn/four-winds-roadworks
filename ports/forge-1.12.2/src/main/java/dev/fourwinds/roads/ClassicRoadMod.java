package dev.fourwinds.roads;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.world.World;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.IWorldGenerator;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.apache.logging.log4j.LogManager;

@Mod(modid=ClassicRoadMod.ID, name="Grodion's Four Winds Roadworks", acceptedMinecraftVersions="[1.12.2]")
public final class ClassicRoadMod implements IWorldGenerator {
    public static final String ID="fourwindsroadworks";
    private final Map<World,ClassicWorld> worlds=new HashMap<>();
    private boolean failed;

    // The rammers (ClassicTools): registered before the registry events, with the server's events below.
    @Mod.EventHandler public void preInit(FMLPreInitializationEvent event) { ClassicTools.init(); }
    @Mod.EventHandler public void aboutToStart(FMLServerAboutToStartEvent event) { ClassicTools.serverAboutToStart(); }
    @Mod.EventHandler public void starting(FMLServerStartingEvent event) { ClassicTools.serverStarting(event); }
    @Mod.EventHandler public void started(FMLServerStartedEvent event) {
        ClassicTools.serverStarted(FMLCommonHandler.instance().getMinecraftServerInstance());
    }
    @Mod.EventHandler public void stopped(FMLServerStoppedEvent event) { ClassicTools.serverStopped(); }
    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        GameRegistry.registerWorldGenerator(this,Integer.MAX_VALUE);
        MinecraftForge.EVENT_BUS.register(this);
    }
    @SubscribeEvent public void unload(WorldEvent.Unload event) { worlds.remove(event.getWorld()); }
    @Override public void generate(Random random,int cx,int cz,World world,IChunkGenerator generator,IChunkProvider provider) {
        if (world.isRemote || world.provider.getDimension()!=0 || !ClassicTools.generate(world)) return;
        if (!worlds.containsKey(world)) {
            ClassicSurface survey=ClassicSurface.forWorld(world,generator);
            worlds.put(world,survey==null?null:new ClassicWorld(world,survey));
        }
        ClassicWorld work=worlds.get(world);
        // An error here would crash the game, so a road that cannot be built is left out instead.
        try { if (work!=null) work.generate(cx,cz); }
        catch (RuntimeException | LinkageError e) {
            if (!failed) LogManager.getLogger(ID)
                    .error("A road failed and was left out. The game carries on; later failures are not logged.", e);
            failed=true;
        }
    }
}
