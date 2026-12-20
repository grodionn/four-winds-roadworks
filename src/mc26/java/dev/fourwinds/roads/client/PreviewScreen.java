package dev.fourwinds.roads.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.fourwinds.roads.WorldPreview;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;

/** The preview of a new world on 26.x: {@link PreviewCore} with this version's buttons, map and text. */
public final class PreviewScreen extends PreviewCore {
    private static final Identifier MAP=Identifier.fromNamespaceAndPath("fourwindsroadworks","preview_map");
    private static final Identifier[] TEXTURES=new Identifier[ICONS.length];
    static {
        for (Icon i:ICONS) if (i.path!=null) TEXTURES[i.ordinal()]=Identifier.fromNamespaceAndPath(i.namespace,i.path);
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
            texture=new DynamicTexture(() -> "Four Winds preview map",new NativeImage(size,rows,false));
            minecraft.getTextureManager().register(MAP,texture);
        }
        NativeImage image=texture.getPixels();
        for (int z=0;z<rows;z++) for (int x=0;x<size;x++) image.setPixel(x,z,pixels[x+z*size]);
        texture.upload();
    }

    @Override
    protected void release() {
        if (texture==null) return;
        minecraft.getTextureManager().release(MAP);
        texture=null;
    }

    @Override protected void leave() { minecraft.disconnect(new TitleScreen(),false); }
    @Override protected void shot(String name) { SettingsScreen.grab(name); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g,int mouseX,int mouseY,float partialTick) {
        frame(mouseX,mouseY);
        if (map!=null && texture!=null) g.blit(MAP,map.x(),map.y(),map.x()+map.width(),map.y()+map.height(),0f,1f,0f,1f);
        for (Op o:ops) switch (o.kind()) {
            case ICON -> {
                var tex=TEXTURES[o.color()];
                int x=o.x0(),y=o.y0(),size=o.x1();
                g.blit(tex,x,y,x+size,y+size,0f,1f,0f,1f);
            }
            case BUTTON -> {
                var b=widget(o);
                var label=b.getMessage();
                b.setMessage(EMPTY);
                b.extractRenderState(g,mouseX,mouseY,partialTick);
                b.setMessage(label);
            }
            case FILL -> g.fill(o.x0(),o.y0(),o.x1(),o.y1(),o.color());
            case TEXT -> g.text(font,o.text(),o.x0(),o.y0(),o.color());
            case CENTERED -> g.centeredText(font,o.text(),o.x0(),o.y0(),o.color());
        }
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        return key(ClientVersion.editorKey(e.key()),ClientVersion.editorModifiers(e.modifiers())) || super.keyPressed(e);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        return super.mouseClicked(e,twice) || pressed(e.x(),e.y(),ClientVersion.editorButton(e.button()));
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean mine=released(e.x(),e.y(),ClientVersion.editorButton(e.button()));
        return super.mouseReleased(e) || mine;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {
        return dragged(e.x(),e.y(),ClientVersion.editorButton(e.button())) || super.mouseDragged(e,dx,dy);
    }

    @Override
    public boolean mouseScrolled(double x,double y,double across,double amount) {
        return scrolled(x,y,amount) || super.mouseScrolled(x,y,across,amount);
    }
}
