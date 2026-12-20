package dev.fourwinds.roads.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.fourwinds.roads.WorldPreview;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;

/** The preview of a new world on 1.21.1: {@link PreviewCore} with this version's buttons, map and text. */
public final class PreviewScreen extends PreviewCore {
    private static final ResourceLocation MAP=ResourceLocation.fromNamespaceAndPath("fourwindsroadworks","preview_map");
    private static final ResourceLocation[] TEXTURES=new ResourceLocation[ICONS.length];
    static {
        for (Icon i:ICONS) if (i.path!=null) TEXTURES[i.ordinal()]=ResourceLocation.fromNamespaceAndPath(i.namespace,i.path);
    }
    private DynamicTexture texture;

    public PreviewScreen(WorldPreview.Session session) { super(session); }

    @Override
    protected AbstractWidget button(int x,int y,int w,int h,Component text,Runnable press) {
        return Button.builder(text,b -> press.run()).bounds(x,y,w,h).build();
    }

    @Override protected void tooltip(AbstractWidget widget,Component text) { widget.setTooltip(Tooltip.create(text)); }
    @Override protected <W extends AbstractWidget> W add(W widget) { return addRenderableWidget(widget); }
    @Override protected void clear() { clearWidgets(); }

    @Override
    protected void upload(int[] pixels,int size,int rows) {
        // The map is drawn at the screen's size, which changes with the window.
        if (texture!=null && (texture.getPixels().getWidth()!=size || texture.getPixels().getHeight()!=rows)) release();
        if (texture==null) {
            texture=new DynamicTexture(new NativeImage(size,rows,false));
            minecraft.getTextureManager().register(MAP,texture);
        }
        NativeImage image=texture.getPixels();
        // NativeImage keeps ABGR.
        for (int z=0;z<rows;z++) for (int x=0;x<size;x++) {
            int argb=pixels[x+z*size];
            image.setPixelRGBA(x,z,argb&0xff00ff00|(argb>>16&0xff)|(argb&0xff)<<16);
        }
        texture.upload();
    }

    @Override
    protected void release() {
        if (texture==null) return;
        minecraft.getTextureManager().release(MAP);
        texture=null;
    }

    @Override protected void leave() { minecraft.disconnect(new TitleScreen()); }
    @Override protected void shot(String name) { SettingsScreen.grab(name); }

    @Override protected boolean canSlideTexture() { return true; }

    @Override
    public void render(GuiGraphics g,int mouseX,int mouseY,float partialTick) {
        frame(mouseX,mouseY);
        if (map!=null && texture!=null) {
            g.enableScissor(0,map.y(),width,map.y()+map.height());
            g.blit(MAP,map.x()-padX+slideX,map.y()-padY+slideY,map.width()+2*padX,map.height()+2*padY,
                    0,0,map.cols(),map.rows(),map.cols(),map.rows());
            g.disableScissor();
        }
        for (Op o:ops) switch (o.kind()) {
            case ICON -> {
                var tex=TEXTURES[o.color()];
                int x=o.x0(),y=o.y0(),size=o.x1();
                g.blit(tex,x,y,size,size,0,0,16,16,16,16);
            }
            case BUTTON -> {
                var b=widget(o);
                var label=b.getMessage();
                b.setMessage(EMPTY);
                b.render(g,mouseX,mouseY,partialTick);
                b.setMessage(label);
            }
            case FILL -> g.fill(o.x0(),o.y0(),o.x1(),o.y1(),o.color());
            case TEXT -> g.drawString(font,o.text(),o.x0(),o.y0(),o.color());
            case CENTERED -> g.drawCenteredString(font,o.text(),o.x0(),o.y0(),o.color());
        }
    }

    @Override
    public boolean keyPressed(int key,int scan,int modifiers) {
        return key(key,modifiers) || super.keyPressed(key,scan,modifiers);
    }

    @Override
    public boolean mouseClicked(double x,double y,int button) {
        return super.mouseClicked(x,y,button) || pressed(x,y,button);
    }

    @Override
    public boolean mouseReleased(double x,double y,int button) {
        boolean mine=released(x,y,button);
        return super.mouseReleased(x,y,button) || mine;
    }

    @Override
    public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        return dragged(x,y,button) || super.mouseDragged(x,y,button,dx,dy);
    }

    @Override
    public boolean mouseScrolled(double x,double y,double across,double amount) {
        return scrolled(x,y,amount) || super.mouseScrolled(x,y,across,amount);
    }
}
