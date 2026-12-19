package dev.fourwinds.roads.client;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.SettingsLink;
import dev.fourwinds.roads.WorldPreview;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/**
 * The roads of the world being created, shown in place of "Preparing spawn area" while its server waits before the
 * spawn ({@link WorldPreview}). Drag the map to pan. Choose a road to edit it, or draw a new connection.
 * The two tool palettes float over the map. The bottom palette applies to the active connection only.
 *
 * <p>Each family of versions draws it ({@code PreviewScreen}): this class says what goes where in {@link #ops} and the
 * map's rectangle; the version's screen uploads the picture, draws them, and passes the mouse on. The game does not
 * tick screens while a world loads, so the work is done on each frame, in {@link #frame}.
 *
 * <p>{@code -Dfourwinds.preview.autotest=create|back|walk-create|walk-back} drives it for the unattended checks: "walk"
 * changes the density, draws a road from a road to open land and one from a village, takes a road out and undoes
 * that, with a picture after each step.
 */
public abstract class PreviewCore extends Screen {
    static final String T="fourwindsroadworks.preview.";
    private static final String S=SettingsCore.T, C=SettingsCore.C;
    private static final int WHITE=0xFFFFFFFF, GREY=0xFFA0A0A0, RED=0xFFFF5555, YELLOW=0xFFFFFF55, GREEN=0xFF55FF55, FAILED=0xFFFFAA00, LINE=14;
    private static final int GAP=2, DIALOG_PAD=8;
    private static final String AUTOTEST=System.getProperty("fourwinds.preview.autotest","");

    protected final WorldPreview.Session session;
    /** What the version's screen draws after its widgets, in order: boxes and text. */
    protected final List<Op> ops=new ArrayList<>();
    /** Where the map goes, and the picture of it to draw there (the whole texture); null before the first picture. */
    protected MapView map;

    protected enum Kind { FILL, TEXT, CENTERED, ICON, BUTTON }
    protected record Op(Kind kind,int x0,int y0,int x1,int y1,int color,Component text) {}
    /** The visible portion of the map and its resolution in texture pixels. */
    protected record MapView(int x,int y,int width,int height,int cols,int rows) {}

    private enum Tool { NONE, ROAD, REMOVE, SPAWN }
    private static final Tool[] TOOLS={Tool.NONE,Tool.ROAD,Tool.REMOVE,Tool.SPAWN};
    private static final String[] TOOL_KEYS={"V","R","X, Delete","P"};
    private Tool tool=Tool.NONE;
    private WorldPreview.Pick first;
    // A road being looked for: its two ends, and the answer to come.
    private CompletableFuture<Component> pending;
    private boolean exportQueued;
    private AbstractWidget exportButton;
    private WorldPreview.Pick pendingFrom,pendingTo;
    private boolean retryFromStart;
    private Component message;
    // True when the line under the map is good news (the plan exported), not a refusal.
    private boolean messageGood;
    private boolean decided, back;

    // The view: one of ZOOMS (1 shows the 2 km round the spawn the plan starts with, 1 to start with), and the
    // picture's pixel in the middle of the map. The map has no edge: it is planned as the view comes to it.
    private static final double[] ZOOMS={0.25,0.5,1,1.5,2,3,4,6,8,12,16};
    private static final int START_ZOOM=2, WHOLE=2;
    private int zoomAt=START_ZOOM;
    private double zoom=ZOOMS[START_ZOOM];
    // The kind of road the Road tool draws.
    private static final String[] KINDS={"track","lane","trunk"};
    private int kind=1;
    // When the red answer under the map was given: it fades after a few seconds.
    private long messageAt;
    // The first row of the change list shown; -1 keeps the newest in sight.
    private int listFrom=-1;
    private int pressButton;
    private double centerU=Double.NaN, centerV;
    private int mapX, mapY, side, panelX, panelW;
    private boolean pressed, dragging;
    private double pressX, pressY, pressU, pressV;

    // The picture last drawn for the screen: the plan's version, the view and the size it was drawn for.
    private int[] pixels;
    private byte[] coverage;
    private int uploaded=-1, renderedSize,renderedRows;
    private double renderedU=-1, renderedV, renderedSpan;
    // The part of the plan's picture in view, in its pixels: from (viewU, viewV), viewSpan across.
    private double viewU, viewV, viewSpan;
    private SettingsData data;
    private SettingsEdits edits;
    private List<Component> changes=List.of();
    // Why a change laid no road, row by row; null where it did.
    private List<Component> problems=List.of();
    private int changesAt=-1, listY, listRows;

    private int autoStep;
    private long autoAt;

    protected PreviewCore(WorldPreview.Session session) {
        super(RoadGame.translated(T+"title"));
        this.session=session;
    }

    // ---- what each family of versions does -----------------------------------------------------------------

    protected abstract AbstractWidget button(int x,int y,int w,int h,Component text,Runnable press);
    protected abstract void tooltip(AbstractWidget widget,Component text);
    protected abstract <W extends AbstractWidget> W add(W widget);
    /** Removes every widget. */
    protected abstract void clear();
    /** Puts the picture, {@code size} by {@code rows} ARGB pixels, in the map's texture. */
    protected abstract void upload(int[] pixels,int size,int rows);
    /** Lets the map's texture go. */
    protected abstract void release();
    /** Leaves the world that is not made, for the title screen. */
    protected abstract void leave();
    /** Saves a picture of the screen, for the unattended checks. */
    protected abstract void shot(String name);

    // ---- the layout ----------------------------------------------------------------------------------------

    @Override
    protected void init() {
        // Again after the settings screen: it may have changed them.
        loadSettings();
        rebuild();
        SettingsLink.log("Preview screen shown "+width+"x"+height);
    }

    @Override
    public boolean shouldCloseOnEsc() { return false; }

    private enum Sheet { MAP, PLAN, GENERATION, EXIT, RESET }
    private Sheet sheet=Sheet.MAP;
    private WorldPreview.Session.Selection selected,renderedSelection;
    private boolean reshaping,compact,narrow,refresh=true;
    private int bandHeight,edge,bh,inset,trayX,trayWidth,trayY,toolsW,layoutEdits=-1;
    private int dialogX,dialogY,dialogWidth,dialogHeight;
    private int handle=-1;
    private boolean insert;
    private WorldPreview.Pick moving;
    private AbstractWidget undoButton,redoButton,createButton,zoomIn,zoomOut;
    private record Control(AbstractWidget widget,int x,int y,int w,int h,Component label,Icon icon,boolean left,boolean selected) {}
    private final List<Control> controls=new ArrayList<>();

    protected enum Icon {
        MAP("gui/road_map"), FLAG("gui/spawn"), POST("gui/signpost"), BUILD("item/iron_rammer"),
        BED("item/roadbed"), SETTS("item/setts"), BRICKS("item/paving_bricks"),
        PICK("minecraft:item/iron_pickaxe"), SELECT("minecraft:item/feather"), HOME("minecraft:item/compass_16"),
        BOOK("minecraft:item/writable_book"), EXPORT("minecraft:item/paper"), DIRT("minecraft:block/dirt"),
        FOLDER(null), UNDO(null), REDO(null), PLUS(null), MINUS(null), CHECK(null);
        public final String namespace,path;
        Icon(String file) {
            boolean vanilla=file!=null && file.startsWith("minecraft:");
            namespace=vanilla?"minecraft":"fourwindsroadworks";
            path=file==null?null:"textures/"+(vanilla?file.substring(10):file)+".png";
        }
    }

    private Component tr(String name,Object... args) { return RoadGame.translated(T+name,args); }
    protected static final Component EMPTY=RoadGame.literal("");
    private void refreshButtons() { refresh=true; }
    private void open(Sheet next) {
        if (next==Sheet.PLAN && sheet!=next) message=null;
        pressed=dragging=false;
        handle=-1;
        moving=null;
        sheet=next;
        refreshButtons();
    }
    private AbstractWidget control(int x,int y,int w,Component label,Icon icon,Component hint,boolean left,boolean active,Runnable action) {
        var b=add(button(x,y,w,bh,label==null?hint:label,action));
        if (hint!=null) tooltip(b,hint);
        controls.add(new Control(b,x,y,w,bh,label,icon,left,active));
        return b;
    }
    private AbstractWidget action(int x,int y,int w,Component label,Icon icon,Component hint,Runnable action) {
        return control(x,y,w,label,icon,hint,false,false,action);
    }

    private void rebuild() {
        clear();
        controls.clear();
        undoButton=redoButton=createButton=zoomIn=zoomOut=null;
        refresh=false;
        layoutEdits=session.edits();
        compact=width<506 || height<260;
        narrow=width<410;
        edge=5;
        bh=20;
        inset=4;
        bandHeight=bh+6;
        side=Math.max(width,height-2*bandHeight);
        mapX=(width-side)/2;
        mapY=(height-side)/2;
        toolsW=bh+2*inset;
        if (!narrow) {
            int labelWidth=0;
            for (Tool t:TOOLS) {
                var label=tr(t==Tool.ROAD?"build":"tool."+t.name().toLowerCase(Locale.ROOT));
                labelWidth=Math.max(labelWidth,font.width(label.getString()));
            }
            toolsW=2*inset+Math.min(88,Math.max(68,labelWidth+32));
        }
        int top=bandHeight+edge+inset;
        int y=(bandHeight-bh)/2;
        listRows=0;
        trayWidth=0;
        if (sheet!=Sheet.MAP) { dialog(); return; }
        int x=width-edge-bh;
        redoButton=action(x,y,bh,null,Icon.REDO,keyed(tr("redo"),"Ctrl+Y"),this::redo);
        x-=bh+GAP;
        undoButton=action(x,y,bh,null,Icon.UNDO,keyed(tr("button.undo"),"Ctrl+Z"),this::undo);
        x-=6+bh;
        action(x,y,bh,null,Icon.FOLDER,tr("export.folder"),this::openPlanFolder).active=session.exported();
        x-=GAP+(compact?bh:74);
        exportButton=action(x,y,compact?bh:74,compact?null:tr("button.export"),Icon.EXPORT,keyed(tr("button.export.hint"),"Ctrl+S"),this::export);
        var plan=tr("plan",layoutEdits);
        int planWidth=Math.max(narrow?60:78,font.width(plan.getString())+(narrow?10:30));
        if (planWidth>x-110) {
            plan=RoadGame.literal(String.valueOf(layoutEdits));
            planWidth=Math.max(54,font.width(plan.getString())+30);
        }
        x-=GAP+planWidth;
        action(x,y,planWidth,plan,narrow?null:Icon.BOOK,keyed(tr("edits.title",layoutEdits),"J"),()->open(Sheet.PLAN));
        x-=GAP+(narrow?36:70);
        action(x,y,narrow?36:70,tr(narrow?"world":"generation"),null,keyed(tr("button.settings.hint"),"G"),()->open(Sheet.GENERATION));
        titleRoom=x-edge-25;
        var icons=new Icon[]{Icon.SELECT,Icon.BUILD,Icon.PICK,Icon.FLAG};
        for (int i=0;i<TOOLS.length;i++) {
            Tool t=TOOLS[i];
            String id="tool."+t.name().toLowerCase(Locale.ROOT);
            control(edge+inset,top+i*(bh+GAP),toolsW-2*inset,narrow?null:tr(t==Tool.ROAD?"build":id),icons[i],
                    keyed(tr(id+".hint"),TOOL_KEYS[i]),!narrow,tool==t,()->choose(t));
        }
        x=width-edge-inset-bh;
        zoomIn=action(x,top,bh,null,Icon.PLUS,keyed(tr("zoom_in"),"+"),()->key(KEY_EQUAL,0));
        zoomOut=action(x,top+bh+GAP,bh,null,Icon.MINUS,keyed(tr("zoom_out"),"-"),()->key(KEY_MINUS,0));
        action(x,top+2*(bh+GAP),bh,null,Icon.HOME,keyed(tr("home"),"Home"),()->key(KEY_HOME,0));
        y=height-bandHeight+(bandHeight-bh)/2;
        var exit=tr("exit");
        var create=tr("button.create");
        exitWidth=Math.max(narrow?44:54,font.width(exit.getString())+10);
        createWidth=Math.max(narrow?78:98,font.width(create.getString())+(narrow?10:30));
        action(edge,y,exitWidth,exit,null,tr("button.back.hint"),()->open(Sheet.EXIT));
        createButton=action(width-edge-createWidth,y,createWidth,create,narrow?null:Icon.CHECK,tr("button.create.hint"),()->decide(true));
        boolean types=tool==Tool.ROAD || selected!=null;
        if (!types && tool==Tool.NONE) return;
        int[] widths={22,22,22};
        if (types && !narrow) {
            for (int i=0;i<widths.length;i++)
                widths[i]=Math.min(100,Math.max(60,32+font.width(tr("tier."+KINDS[i]).getString())));
        }
        var finishLabel=RoadGame.translated(selected!=null?"gui.done":"gui.cancel");
        int finish=Math.max(selected!=null?64:56,font.width(finishLabel.getString())+(selected!=null?30:10));
        trayWidth=2*inset+finish+(types?widths[0]+widths[1]+widths[2]+3*GAP+2:0);
        trayX=(width-trayWidth)/2;
        trayY=height-bandHeight-edge-bh-2*inset;
        x=trayX+inset;
        y=trayY+inset;
        if (types) {
            Icon[] materials={Icon.BED,Icon.SETTS,Icon.BRICKS};
            for (int i=0;i<3;i++) {
                int n=i;
                Component label=tr("tier."+KINDS[i]);
                control(x,y,widths[i],narrow?null:label,materials[i],keyed(label,String.valueOf(i+1)),false,i==kind,()->setKind(n));
                x+=widths[i]+GAP;
            }
            x+=2;
        }
        action(x,y,finish,finishLabel,
                selected!=null?Icon.CHECK:null,RoadGame.literal("Esc"),()->choose(Tool.NONE));
    }

    private int titleRoom,exitWidth,createWidth;
    private void dialog() {
        dialogWidth=Math.min(sheet==Sheet.PLAN?258:236,width-16);
        if (sheet==Sheet.EXIT || sheet==Sheet.RESET) {
            int question=font.width(tr(sheet==Sheet.EXIT?"confirm_exit":"confirm_clear").getString());
            dialogWidth=Math.min(width-16,Math.max(dialogWidth,question+2*DIALOG_PAD));
        }
        int w=dialogWidth-2*DIALOG_PAD;
        int footer=20;
        if (sheet==Sheet.PLAN) {
            // Reserve a second line only for truncated entries and errors, keeping the list still on hover.
            for (int i=0;i<changes.size();i++)
                if ((i<problems.size() && problems.get(i)!=null)
                        || font.width((i+1)+". "+changes.get(i).getString())>w-22) { footer=30; break; }
            int fixed=25+footer+bh+DIALOG_PAD;
            listRows=Math.max(1,Math.min(Math.max(1,layoutEdits),Math.min(9,(height-16-fixed)/LINE)));
            dialogHeight=fixed+listRows*LINE;
        } else dialogHeight=sheet==Sheet.GENERATION?23+4*bh+3*GAP+3+DIALOG_PAD:bh+40;
        dialogX=(width-dialogWidth)/2;
        dialogY=(height-dialogHeight)/2;
        int x=dialogX+DIALOG_PAD,y=dialogY+23,half=(w-GAP)/2;
        int bottom=dialogY+dialogHeight-bh-DIALOG_PAD;
        Runnable close=()->open(Sheet.MAP);
        if (sheet==Sheet.GENERATION) {
            var preset=action(x,y,w,presetText(),null,RoadGame.translated(S+"preset.hint"),this::nextPreset);
            preset.active=data!=null && !data.presets.isEmpty();
            var density=action(x,y+bh+GAP,w,densityText(),null,RoadGame.translated(C+"density.hint"),this::nextDensity);
            density.active=data!=null && !data.explored && !data.density.isEmpty();
            action(x,y+2*(bh+GAP),w,tr("button.settings"),null,tr("button.settings.hint"),
                    ()->{ selected=null; open(Sheet.MAP); SettingsGui.show(minecraft,new SettingsScreen(this,SettingsCore.Mode.PREVIEW)); });
            action(x,bottom,w,RoadGame.translated("gui.done"),Icon.CHECK,null,close);
        } else if (sheet==Sheet.PLAN) {
            panelX=x;
            panelW=w;
            listY=y+2;
            action(x,bottom,half,tr("button.clear"),null,null,()->open(Sheet.RESET)).active=layoutEdits>0;
            action(x+w-half,bottom,half,RoadGame.translated("gui.done"),Icon.CHECK,null,close);
        } else {
            boolean exit=sheet==Sheet.EXIT;
            action(x,bottom,half,RoadGame.translated("gui.cancel"),null,null,()->open(exit?Sheet.MAP:Sheet.PLAN));
            action(x+w-half,bottom,half,tr(exit?"exit":"button.clear"),null,null,()->{
                if (exit) decide(false);
                else { choose(Tool.NONE); act(session.clearEdits()); }
            });
        }
    }

    private void export() {
        if (pending!=null) { exportQueued=true; return; }
        act(session.export());
        messageGood=message!=null && session.exported();
    }

    private void openPlanFolder() {
        var file=session.exportedFile();
        if (file==null) return;
        var folder=file.getParent();
        try {
            if (java.nio.file.Files.isDirectory(folder)) {
                SettingsGui.openFolder(folder);
                return;
            }
        } catch (RuntimeException e) {
            SettingsLink.log("Preview: could not open "+folder+": "+e);
        }
        act(tr("export.unavailable"));
    }

    // A button's text, with its key under it in grey.
    private static Component keyed(Component hint,String keys) {
        return hint.copy().append("\n").append(RoadGame.literal(keys).withStyle(ChatFormatting.GRAY));
    }

    // ---- keys ----------------------------------------------------------------------------------------------

    // GLFW's key numbers and modifier bits, the same on every version.
    private static final int KEY_ESCAPE=256, KEY_DELETE=261, KEY_RIGHT=262, KEY_LEFT=263, KEY_DOWN=264, KEY_UP=265, KEY_HOME=268,
            KEY_EQUAL=61, KEY_MINUS=45, KEY_KP_ADD=334, KEY_KP_SUBTRACT=333, MOD_SHIFT=1, MOD_CONTROL=2, MOD_SUPER=8;

    /**
     * A key pressed; true when the preview used it. Ctrl+Z takes back the last change and Ctrl+Y (or Ctrl+Shift+Z) puts
     * it back, Ctrl+S exports the plan; R, X (or Delete) and P pick the Road, Remove and Spawn tools, 1, 2 and 3 the kind of road; + and - zoom, the arrows
     * and WASD move the map, Home goes back to the spawn; Escape drops a road's first point.
     */
    protected final boolean key(int key,int modifiers) {
        if (decided) return true;
        boolean control=(modifiers&(MOD_CONTROL|MOD_SUPER))!=0,shift=(modifiers&MOD_SHIFT)!=0;
        if (control && key=='S' && (sheet==Sheet.MAP || sheet==Sheet.PLAN)) { export(); return true; }
        if (pending!=null) return true;
        if (key==KEY_ESCAPE) {
            if (sheet!=Sheet.MAP) open(Sheet.MAP);
            else if (first!=null) undo();
            else choose(Tool.NONE);
            return true;
        }
        if (sheet==Sheet.PLAN && control && (key=='Z' || key=='Y')) {
            selected=null;
            first=null;
            act(key=='Z' && !shift?session.undo():session.redo());
            listFrom=-1;
            return true;
        }
        if (sheet!=Sheet.MAP) return false;
        if (control) {
            if (key=='Z' && !shift) { undo(); return true; }
            if (key=='Y' || key=='Z') { redo(); return true; }
            return false;
        }
        double step=session.size/zoom/4;
        switch (key) {
            case 'J' -> { open(Sheet.PLAN); return true; }
            case 'G' -> { open(Sheet.GENERATION); return true; }
            case 'V' -> { choose(Tool.NONE); return true; }
            case 'R' -> { if (tool!=Tool.ROAD) choose(Tool.ROAD); return true; }
            case 'X', KEY_DELETE -> { choose(Tool.REMOVE); return true; }
            case 'P' -> { choose(Tool.SPAWN); return true; }
            case '1', '2', '3' -> { setKind(key-'1'); return true; }
            case KEY_EQUAL, KEY_KP_ADD -> { zoomTo(zoomAt+1,mapX+side/2.0,mapY+side/2.0); return true; }
            case KEY_MINUS, KEY_KP_SUBTRACT -> { zoomTo(zoomAt-1,mapX+side/2.0,mapY+side/2.0); return true; }
            case KEY_LEFT, 'A' -> { centerU-=step; return true; }
            case KEY_RIGHT, 'D' -> { centerU+=step; return true; }
            case KEY_UP, 'W' -> { centerV-=step; return true; }
            case KEY_DOWN, 'S' -> { centerV+=step; return true; }
            case KEY_HOME, 'H' -> {
                centerU=(session.homeX()-session.minX)/(double)WorldPreview.PIXEL;
                centerV=(session.homeZ()-session.minZ)/(double)WorldPreview.PIXEL;
                return true;
            }
            default -> { return false; }
        }
    }

    private void undo() {
        if (first!=null) { first=null; message=null; refreshButtons(); return; }
        if (pending==null && session.canUndo()) { choose(Tool.NONE); act(session.undo()); }
    }

    private void redo() {
        if (first==null && pending==null && session.canRedo()) { choose(Tool.NONE); act(session.redo()); }
    }

    private void setKind(int next) {
        if (pending!=null) return;
        if (selected!=null) {
            if (kind!=next) reshape(next,-1,null,false);
        } else {
            kind=next;
            if (tool!=Tool.ROAD) choose(Tool.ROAD);
            refreshButtons();
        }
    }

    private void reshape(int next,int index,WorldPreview.Pick target,boolean adding) {
        if (selected==null || pending!=null) return;
        message=null;
        reshaping=true;
        retryFromStart=false;
        pending=session.reshape(selected,next,index,target,adding);
        refreshButtons();
    }

    private void choose(Tool t) {
        retryFromStart=false;
        selected=null;
        tool=t;
        first=null;
        message=null;
        open(Sheet.MAP);
    }

    // ---- the preset and the density ------------------------------------------------------------------------

    private void loadSettings() {
        try {
            data=SettingsData.parse(SettingsLink.sheet(session.server));
            edits=new SettingsEdits(data);
        } catch (RuntimeException e) {
            data=null;
            edits=null;
            SettingsLink.log("Preview: the settings could not be read: "+e);
        }
    }

    private Component presetText() {
        var preset=edits==null?null:edits.preset();
        Component name=preset==null?RoadGame.translated(C+"custom"):presetName(preset);
        return RoadGame.translated("options.generic_value",RoadGame.translated(S+"preset"),name);
    }

    private static Component presetName(SettingsData.Preset preset) {
        String key="fourwindsroadworks.preset."+preset.name().toLowerCase(Locale.ROOT);
        return preset.builtIn() && Language.getInstance().has(key)?RoadGame.translated(key):RoadGame.literal(preset.name());
    }

    private Component densityText() {
        int step=edits==null?0:edits.density();
        return RoadGame.translated("options.generic_value",RoadGame.translated(S+"density"),
                RoadGame.translated(step==0?C+"custom":C+"density."+step));
    }

    private void nextPreset() {
        if (edits==null || data.presets.isEmpty()) return;
        var now=edits.preset();
        int i=now==null?-1:data.presets.indexOf(now);
        edits.apply(data.presets.get((i+1)%data.presets.size()));
        applySettings();
    }

    private void nextDensity() {
        if (edits==null || data.density.isEmpty()) return;
        edits.density(edits.density()%data.density.size()+1);
        applySettings();
    }

    // Makes the changes in the new world's settings, as the settings screen does, and plans again if they move roads.
    private void applySettings() {
        if (edits.any()) {
            selected=null;
            first=null; retryFromStart=false;
            SettingsLink.run(session.server,null,edits.lines());
            session.settingsChanged();
        }
        loadSettings();
        refreshButtons();
    }

    // ---- each frame ----------------------------------------------------------------------------------------

    /** Called by the version's screen first on each frame; fills {@link #map} and {@link #ops}. */
    protected final void frame(int mouseX,int mouseY) {
        if (refresh || layoutEdits!=session.edits()) rebuild();
        int v=session.version.get();
        fit();
        double scale=Math.max(1,minecraft.getWindow().getGuiScale());
        int size=(int)Math.min(1920,Math.round(side*scale));
        int visible=height-2*bandHeight;
        int rows=Math.max(1,(int)Math.round(size*visible/(double)side));
        if (v>0 && (v!=uploaded || rows!=renderedRows || viewU!=renderedU || viewV!=renderedV || viewSpan!=renderedSpan || size!=renderedSize || selected!=renderedSelection)) {
            double top=viewV+(bandHeight-mapY)*viewSpan/side;
            if (pixels==null || pixels.length!=size*rows) {
                pixels=new int[size*rows];
                coverage=new byte[pixels.length];
            }
            session.render(viewU,top,viewSpan,size,size/(double)side,selected,pixels,coverage);
            upload(pixels,size,rows);
            renderedRows=rows;
            uploaded=v;
            renderedSelection=selected;
            renderedU=viewU; renderedV=viewV; renderedSpan=viewSpan; renderedSize=size;
        }
        if (pending!=null && pending.isDone()) {
            Component answer;
            try { answer=pending.join(); }
            catch (RuntimeException e) { answer=tr("why.failed"); SettingsLink.log("Preview: path search failed: "+e); }
            pending=null;
            if (reshaping && answer==null) {
                selected=session.revised();
                kind=selected.tier();
            }
            reshaping=false;
            if (answer!=null && retryFromStart && tool==Tool.ROAD) first=pendingFrom;
            lastAnswer=answer;
            boolean save=exportQueued;
            exportQueued=false;
            if (save && answer==null) export();
            else act(answer);
        }
        if (!AUTOTEST.isEmpty() && !decided) autotest();
        if (v!=changesAt || changes.size()!=session.edits()) {
            changes=session.editLines();
            problems=session.editProblems();
            changesAt=v;
        }
        if (refresh || layoutEdits!=session.edits()) rebuild();
        ops.clear();
        map=uploaded<0?null:new MapView(mapX,bandHeight,side,visible,renderedSize,renderedRows);
        if (map==null) fill(0,0,width,height,0xff262626);
        var hover=!dragging && pending==null && mouseOnMap(mouseX,mouseY)?pickAt(mouseX,mouseY):null;
        boolean pointing=hover!=null;
        Component problem=pointing && tool==Tool.ROAD?session.pathProblem(first,hover):null;
        if (first!=null && pointing) band(first,hover,problem==null?YELLOW:RED);
        boolean cutting=pointing && tool==Tool.REMOVE && session.traceCut(hover,this::highlight);
        if (cutting && hover.place()) mark(hover,RED);
        if (first!=null) mark(first,YELLOW);
        if (pending!=null && !reshaping) { band(pendingFrom,pendingTo,YELLOW); mark(pendingFrom,YELLOW); mark(pendingTo,YELLOW); }
        if (pointing && hover.place() && tool==Tool.ROAD) mark(hover,WHITE);
        if (map!=null) {
            icon(Icon.FLAG,screenX(session.homeX())-4,screenY(session.homeZ())-14,16);
            if (pointing && tool==Tool.SPAWN) {
                if (session.spawnBlocked(hover)) problem=tr("spawn.water");
                else icon(Icon.FLAG,mouseX-4,mouseY-14,16);
            }
            if (selected!=null) {
                handles(hover,mouseX,mouseY);
                if (pointing && session.onRoad(selected,hover) && session.overWater(hover)) problem=tr("edit.water");
            }
        }
        if (message!=null && System.currentTimeMillis()-messageAt>6000) message=null;
        Component status=decided?tr(back?"going_back":"creating")
                :pending!=null?tr("tool.road.planning"):message!=null?message:session.busy()?session.status():null;
        int ink=decided?GREY:pending!=null?YELLOW:message!=null?(messageGood?GREEN:RED):GREY;
        toolbar(mouseX,mouseY,status,ink);
        if (pointing && moving==null) {
            var lines=new ArrayList<Component>();
            if (problem!=null) lines.add(problem.copy().withStyle(ChatFormatting.RED));
            else if (first!=null) {
                long distance=Math.round(Math.hypot((double)hover.x()-first.x(),(double)hover.z()-first.z()));
                lines.add(tr("info.straight",String.valueOf(distance)));
            } else if (tool==Tool.REMOVE)
                lines.add(tr(cutting?(hover.place()?"edit.drop_node":"edit.drop_road"):"edit.not_removable"));
            else if (tool==Tool.NONE && selected==null && !hover.place()) {
                if (mouseX!=lastX || mouseY!=lastY) { lastX=mouseX; lastY=mouseY; hoverAt=System.currentTimeMillis(); }
                if (System.currentTimeMillis()-hoverAt>650) {
                    double u=viewU+(mouseX-mapX+0.5)*viewSpan/side;
                    double vAt=viewV+(mouseY-mapY+0.5)*viewSpan/side;
                    if (!hover.road() && session.villagePath(u,vAt,viewSpan)) lines.add(tr("info.village_path"));
                    else {
                        var info=session.info(hover);
                        lines.addAll(info.subList(0,Math.min(info.size(),hover.road()?2:3)));
                    }
                }
            }
            box(lines,mouseX,mouseY);
        }
    }

    private int lastX,lastY;
    private long hoverAt;

    private void border(int x,int y,int w,int h,int color) {
        fill(x,y,x+w,y+1,color); fill(x,y+h-1,x+w,y+h,color);
        fill(x,y+1,x+1,y+h-1,color); fill(x+w-1,y+1,x+w,y+h-1,color);
    }
    private void panel(int x,int y,int w,int h) {
        fill(x+1,y,x+w-1,y+h,0xff101010); fill(x,y+1,x+w,y+h-1,0xff101010);
        fill(x+1,y+1,x+w-1,y+h-1,0xff353535);
        fill(x+1,y+1,x+w-1,y+2,0xff606060);
        fill(x+1,y+2,x+2,y+h-2,0xff505050);
        fill(x+1,y+h-2,x+w-1,y+h-1,0xff1d1d1d);
        fill(x+w-2,y+2,x+w-1,y+h-2,0xff222222);
    }
    private void icon(Icon i,int x,int y,int size) {
        ops.add(new Op(Kind.ICON,x,y,size,0,i.ordinal(),null));
    }
    private void strip(int y) {
        for (int x=0;x<width;x+=bandHeight) icon(Icon.DIRT,x,y,bandHeight);
        fill(0,y,width,y+bandHeight,0xb5050303);
        int line=y==0?bandHeight-2:y;
        fill(0,line,width,line+2,0xff161310);
        fill(0,line+1,width,line+2,0xff624d38);
    }
    private Component fitText(Component value,int w) {
        if (font.width(value.getString())<=w) return value;
        return RoadGame.literal(font.plainSubstrByWidth(value.getString(),Math.max(1,w-8))+"…");
    }
    private void toolbar(int mx,int my,Component status,int color) {
        if (sheet!=Sheet.MAP) {
            fill(0,0,width,height,0xa8101010);
            panel(dialogX,dialogY,dialogWidth,dialogHeight);
            if (sheet==Sheet.PLAN) {
                icon(Icon.POST,panelX,dialogY+5,16);
                changesList(mx,my);
            } else {
                var label=tr(sheet==Sheet.GENERATION?"generation":sheet==Sheet.EXIT?"confirm_exit":"confirm_clear");
                text(fitText(label,dialogWidth-2*DIALOG_PAD),width/2,dialogY+(sheet==Sheet.GENERATION?9:14),WHITE,true);
            }
        } else {
            strip(0);
            strip(height-bandHeight);
            icon(Icon.MAP,edge,(bandHeight-16)/2,16);
            text(fitText(compact?tr("short_title"):title,titleRoom),edge+20,(bandHeight-8)/2,WHITE,false);
            int y=bandHeight+edge;
            panel(edge,y,toolsW,2*inset+4*bh+3*GAP);
            panel(width-edge-bh-2*inset,y,bh+2*inset,2*inset+3*bh+2*GAP);
            if (trayWidth>0) panel(trayX,trayY,trayWidth,bh+2*inset);
            undoButton.active=first!=null || session.canUndo();
            redoButton.active=first==null && session.canRedo();
            zoomIn.active=zoomAt<ZOOMS.length-1;
            zoomOut.active=zoomAt>0;
            createButton.active=first==null;
            int left=edge+exitWidth+5,right=width-edge-createWidth-5;
            text(fitText(status==null?hint():status,right-left),(left+right)/2,height-(bandHeight+8)/2,status==null?WHITE:color,true);
        }
        for (int i=0;i<controls.size();i++) {
            Control c=controls.get(i);
            if (decided || pending!=null && (c.widget!=exportButton || exportQueued)) c.widget.active=false;
            ops.add(new Op(Kind.BUTTON,i,0,0,0,0,null));
            if (c.selected) border(c.x,c.y,c.w,c.h,0xffbc9955);
            int iconW=c.icon==null?0:16;
            int gap=c.icon==null || c.label==null?0:4;
            var label=c.label!=null?fitText(c.label,c.w-iconW-gap-10):EMPTY;
            int x=c.x+(c.left?6:(c.w-iconW-gap-font.width(label.getString()))/2);
            int y=c.y+c.h/2;
            int ink=c.widget.active?(c.selected?YELLOW:WHITE):GREY;
            if (c.icon!=null) symbol(c.icon,x,y-8,ink);
            if (c.label!=null) text(label,x+iconW+gap,y-4,ink,false);
        }
    }

    protected final AbstractWidget widget(Op op) { return controls.get(op.x0()).widget(); }
    protected static final Icon[] ICONS=Icon.values();

    private void symbol(Icon icon,int x,int y,int color) {
        if (icon.path!=null) {
            icon(icon,x,y,16);
            if (icon==Icon.EXPORT) {
                fill(x+9,y+7,x+12,y+12,GREEN);
                for (int j=0;j<4;j++) fill(x+6+j,y+11+j,x+15-j,y+12+j,GREEN);
            }
        } else if (icon==Icon.FOLDER) {
            boolean enabled=color!=GREY;
            int rim=enabled?0xff503417:0xff363636;
            fill(x+1,y+2,x+7,y+5,rim);
            fill(x+1,y+4,x+15,y+14,rim);
            fill(x+2,y+3,x+6,y+5,enabled?0xfff0c06a:0xff888888);
            fill(x+2,y+5,x+14,y+13,enabled?0xffaf7332:0xff666666);
            fill(x+2,y+7,x+14,y+12,enabled?0xffe8b153:0xff929292);
            fill(x+2,y+7,x+14,y+8,enabled?0xffffdf8b:0xffaaaaaa);
        } else if (icon==Icon.MINUS || icon==Icon.PLUS) {
            fill(x+3,y+7,x+13,y+9,color);
            if (icon==Icon.PLUS) fill(x+7,y+3,x+9,y+13,color);
        } else if (icon==Icon.CHECK) {
            for (int i=0;i<10;i++) {
                int row=y+9-Math.abs(i-3);
                fill(x+3+i,row,x+5+i,row+2,color==GREY?GREY:0xff99ff77);
            }
        } else {
            for (int i=0;i<5;i++) {
                int a=icon==Icon.UNDO?2+i:12-i;
                fill(x+a,y+6-i,x+a+2,y+8+i,color);
            }
            fill(x+5,y+6,x+11,y+8,color);
            int a=icon==Icon.UNDO?10:3;
            fill(x+a,y+7,x+a+3,y+12,color);
            fill(x+a-(icon==Icon.UNDO?2:0),y+11,x+a+(icon==Icon.UNDO?2:5),y+13,color);
        }
    }

    private Component hint() {
        if (selected!=null) return tr(compact?"move_short":"move");
        if (tool==Tool.ROAD) return tr(first==null?"start":"end");
        if (tool==Tool.SPAWN) return tr("put_spawn");
        return tr(tool==Tool.REMOVE?"take_out":"select");
    }

    private int handleAt(double x,double y) {
        if (selected!=null) for (int i=0;i<selected.size();i++) {
            var p=selected.point(i);
            if (Math.hypot(screenX(p.x())-x,screenY(p.z())-y)<=6) return i;
        }
        return -1;
    }
    private void dot(int x,int y,boolean plus) {
        int r=plus?5:4;
        fill(x-r-1,y-r-1,x+r+1,y+r+1,0xff102225);
        if (!plus) {
            border(x-r,y-r,2*r,2*r,0xff78ffff);
            fill(x-2,y-2,x+2,y+2,WHITE);
        } else {
            fill(x-3,y-1,x+3,y+1,WHITE);
            fill(x-1,y-3,x+1,y+3,WHITE);
        }
    }
    private void handles(WorldPreview.Pick hover,int mx,int my) {
        for (int i=-1;i<=selected.size();i++) {
            var p=selected.point(i);
            if (i<0 || i==selected.size()) mark(p,0xff82ffff);
            else dot(screenX(p.x()),screenY(p.z()),false);
        }
        if (moving!=null) {
            int color=session.overWater(moving)?RED:YELLOW;
            band(selected.point(handle-1),moving,color);
            band(moving,selected.point(insert?handle:handle+1),color);
            dot(screenX(moving.x()),screenY(moving.z()),false);
        } else if (handleAt(mx,my)<0 && session.onRoad(selected,hover) && !session.overWater(hover)) {
            var p=hover.snapped();
            dot(screenX(p.x()),screenY(p.z()),true);
        }
    }

    private void changesList(int mouseX,int mouseY) {
        text(RoadGame.translated(T+"edits.title",String.valueOf(changes.size())),panelX+20,dialogY+9,WHITE,false);
        if (changes.isEmpty()) {
            text(RoadGame.translated(T+"edits.none"),panelX,listY,GREY,false);
            return;
        }
        int from=listStart(),hovered=changeAt(mouseX,mouseY);
        boolean remove=hovered>=0 && mouseX>=panelX+panelW-16;
        for (int i=from;i<Math.min(changes.size(),from+listRows);i++) {
            int y=listY+(i-from)*LINE;
            boolean over=i==hovered;
            if (over) fill(panelX-2,y-1,panelX+panelW,y+LINE-1,0x30FFFFFF);
            var line=RoadGame.literal((i+1)+". "+changes.get(i).getString());
            boolean failed=i<problems.size() && problems.get(i)!=null;
            text(fitText(line,panelW-22),panelX,y+3,over?WHITE:failed?FAILED:GREY,false);
            text(RoadGame.literal("✕"),panelX+panelW-11,y+3,over && remove?RED:0xFFBA7973,false);
        }
        // Keep the hovered coordinates visible, even on small screens.
        int bottom=dialogY+dialogHeight-bh-DIALOG_PAD;
        int rule=listY+listRows*LINE+1;
        fill(panelX,rule,panelX+panelW,rule+1,0xFF202020);
        if (message!=null && System.currentTimeMillis()-messageAt<2500) {
            text(fitText(message,panelW),width/2,(rule+bottom-8)/2,messageGood?GREEN:RED,true);
        } else if (hovered>=0) {
            var problem=hovered<problems.size()?problems.get(hovered):null;
            var label=changes.get(hovered);
            String full=(hovered+1)+". "+label.getString();
            boolean clipped=font.width(full)>panelW-22;
            if (problem!=null) text(fitText(problem,panelW),width/2,bottom-24,FAILED,true);
            else if (clipped) {
                String rest=full.substring(font.plainSubstrByWidth(full,panelW-30).length());
                text(fitText(RoadGame.literal("…"+rest),panelW),width/2,bottom-24,WHITE,true);
            }
            int hintY=problem!=null || clipped?bottom-12:(rule+bottom-8)/2;
            text(fitText(tr(remove?"edits.remove":"locate"),panelW),width/2,hintY,remove?RED:GREY,true);
        }
        // A scroll bar when the list is longer than its room: the wheel over it scrolls.
        if (changes.size()>listRows && listRows>0) {
            int track=listRows*LINE,top=listY-1,x=panelX+panelW+2;
            int thumb=Math.max(6,track*listRows/changes.size());
            int at=top+(track-thumb)*from/Math.max(1,changes.size()-listRows);
            fill(x,top,x+2,top+track,0x40FFFFFF);
            fill(x,at,x+2,at+thumb,0xFFC0C0C0);
        }
    }

    // The first row of the change list shown.
    private int listStart() {
        int last=Math.max(0,changes.size()-listRows);
        return listFrom<0?last:Math.min(listFrom,last);
    }

    // The change of the list under the pointer, counted from 0, or -1.
    private int changeAt(double mouseX,double mouseY) {
        if (sheet!=Sheet.PLAN || mouseX<panelX || mouseX>=panelX+panelW || mouseY<listY-1 || changes.isEmpty()) return -1;
        int from=listStart();
        int row=(int)Math.floor((mouseY-listY+1)/LINE);
        return row<0 || row>=listRows || from+row>=changes.size()?-1:from+row;
    }

    // A box of text next to the pointer, kept on the screen, in the colours of the game's own tooltips.
    private void box(List<Component> lines,int mouseX,int mouseY) {
        if (lines.isEmpty()) return;
        int h=(lines.size()-1)*12+9;
        int bottom=trayWidth>0?trayY:height-bandHeight;
        int y=Math.max(bandHeight+6,Math.min(mouseY-12,bottom-h-6));
        // Keep the text in the gap between the two tool palettes when the pointer is near the top.
        int top=bandHeight+edge+2*inset;
        int left=y<top+4*bh+3*GAP+6?edge+toolsW+6:6;
        int right=y<top+3*bh+2*GAP+6?width-edge-2*inset-bh-6:width-6;
        int w=0;
        for (var l:lines) w=Math.min(right-left,Math.max(w,font.width(l.getString())));
        int x=mouseX+12;
        if (x+w>right) x=Math.max(left,mouseX-w-12);
        x=Math.max(left,Math.min(x,right-w));
        fill(x-3,y-4,x+w+3,y+h+3,0xFF100010);
        fill(x-3,y-4,x+w+3,y-3,0x505000FF);
        fill(x-3,y+h+2,x+w+3,y+h+3,0x5028007F);
        for (int i=0;i<lines.size();i++) text(fitText(lines.get(i),w),x,y+i*12,i==0?WHITE:GREY,false);
    }

    // The spot of the screen a block of the map is drawn at.
    private int screenX(int x) { return (int)Math.floor(mapX+((x-session.minX)/(double)WorldPreview.PIXEL-viewU)*side/viewSpan); }
    private int screenY(int z) { return (int)Math.floor(mapY+((z-session.minZ)/(double)WorldPreview.PIXEL-viewV)*side/viewSpan); }

    // A dotted line on the map from an end of the road being drawn to the pointer, or to its other end.
    private void band(WorldPreview.Pick from,WorldPreview.Pick to,int color) {
        if (map==null) return;
        int x0=screenX(from.x()),y0=screenY(from.z()),dx=screenX(to.x())-x0,dy=screenY(to.z())-y0;
        double length=Math.hypot(dx,dy);
        for (double d=0;d<length;d+=4) {
            int x=(int)Math.round(x0+dx*d/length),y=(int)Math.round(y0+dy*d/length);
            if (mouseOnMap(x,y)) fill(x,y,Math.min(x+2,mapX+side),Math.min(y+2,mapY+side),color);
        }
    }

    // Take samples in screen space so a long road at low zoom costs no more than the visible part.
    private void highlight(boolean eastWest,int start,int end,java.util.function.IntUnaryOperator center) {
        double perPixel=viewSpan*WorldPreview.PIXEL/side;
        double base=(eastWest?session.minX:session.minZ)+(eastWest?viewU:viewV)*WorldPreview.PIXEL;
        int left=Math.max(0,(int)Math.floor((start-base)/perPixel));
        int right=Math.min(side-1,(int)Math.floor((end-base)/perPixel));
        for (int i=left;i<=right;i+=2) {
            int at=Math.max(start,Math.min(end,(int)Math.floor(base+(i+.5)*perPixel)));
            int across=center.applyAsInt(at);
            int x=eastWest?mapX+i:screenX(across),y=eastWest?screenY(across):mapY+i;
            if (mouseOnMap(x,y)) fill(Math.max(x-1,mapX),Math.max(y-1,mapY),
                    Math.min(x+2,mapX+side),Math.min(y+2,mapY+side),RED);
        }
    }

    // A square round a spot on the map.
    private void mark(WorldPreview.Pick place,int color) {
        if (map==null) return;
        double scale=side/viewSpan;
        int sx=screenX(place.x()),sz=screenY(place.z());
        int r=(int)Math.max(6,Math.min(10,4*scale));
        if (sx<mapX || sz<mapY || sx>=mapX+side || sz>=mapY+side) return;
        border(sx-r-1,sz-r-1,r*2+2,r*2+2,0xff172321);
        fill(sx-r,sz-r,sx+r,sz-r+1,color);
        fill(sx-r,sz+r-1,sx+r,sz+r,color);
        fill(sx-r,sz-r,sx-r+1,sz+r,color);
        fill(sx+r-1,sz-r,sx+r,sz+r,color);
    }

    private void fill(int x0,int y0,int x1,int y1,int color) { ops.add(new Op(Kind.FILL,x0,y0,x1,y1,color,null)); }
    private void text(Component text,int x,int y,int color,boolean centered) {
        ops.add(new Op(centered?Kind.CENTERED:Kind.TEXT,x,y,x,y,color,text));
    }

    // ---- the map -------------------------------------------------------------------------------------------

    // Works out the part of the picture in view, and tells the plan, which plans it next.
    private void fit() {
        int size=session.size;
        double span=size/zoom;
        if (Double.isNaN(centerU)) { centerU=size/2.0; centerV=size/2.0; }
        viewSpan=span;
        viewU=centerU-span/2;
        viewV=centerV-span/2;
        // Close up, a screen pixel under 4 blocks, the rough ground (a sample every 8 blocks) would show: read it finely.
        double perPixel=viewSpan*WorldPreview.PIXEL/Math.min(1920,side*Math.max(1,minecraft.getWindow().getGuiScale()));
        double top=viewV+(bandHeight-mapY)*viewSpan/side;
        session.look(viewU,top,viewSpan,(height-2*bandHeight)*viewSpan/side,perPixel<4);
    }

    private boolean mouseOnMap(double x,double y) {
        if (sheet!=Sheet.MAP || x<0 || y<bandHeight || x>=width || y>=height-bandHeight) return false;
        double dy=y-bandHeight-edge;
        if (dy>=0 && x>=edge && x<edge+toolsW && dy<2*inset+4*bh+3*GAP) return false;
        if (dy>=0 && x>=width-edge-2*inset-bh && x<width-edge && dy<2*inset+3*bh+2*GAP) return false;
        return trayWidth==0 || y<trayY || y>=trayY+bh+2*inset || x<trayX || x>=trayX+trayWidth;
    }

    private WorldPreview.Pick pickAt(double x,double y) {
        fit();
        double u=viewU+(x-mapX)*viewSpan/side,v=viewV+(y-mapY)*viewSpan/side;
        var pick=session.pickAt(u,v,WorldPreview.PIXEL*viewSpan/side,selected);
        return pick!=null && tool==Tool.ROAD?pick.snapped():pick;
    }

    /** The mouse wheel; true when it zoomed the map or scrolled the change list. */
    protected final boolean scrolled(double x,double y,double amount) {
        if (amount==0 || pressed) return false;
        if (sheet==Sheet.PLAN && x>=panelX && x<panelX+panelW+6 && y>=listY-1 && y<listY+listRows*LINE) {
            int last=Math.max(0,changes.size()-listRows);
            int next=Math.max(0,Math.min(last,listStart()-(int)Math.signum(amount)));
            listFrom=next>=last?-1:next;
            return true;
        }
        if (!mouseOnMap(x,y)) return false;
        zoomTo(zoomAt+(amount>0?1:-1),x,y);
        return true;
    }

    // Zooms in or out by steps, keeping the picture's pixel at this spot of the screen where it is.
    private void zoomTo(int at,double x,double y) {
        at=Math.max(0,Math.min(ZOOMS.length-1,at));
        if (at==zoomAt) return;
        fit();
        double span=session.size/zoom;
        double atU=centerU-span/2+(x-mapX)*span/side,atV=centerV-span/2+(y-mapY)*span/side;
        double nextSpan=session.size/ZOOMS[at];
        centerU=atU-(x-mapX)*nextSpan/side+nextSpan/2;
        centerV=atV-(y-mapY)*nextSpan/side+nextSpan/2;
        zoomAt=at;
        zoom=ZOOMS[at];
    }

    protected final boolean pressed(double x,double y,int button) {
        if (decided || pending!=null) return true;
        int change=changeAt(x,y);
        if (button==0 && change>=0) {
            selected=null;
            if (x>=panelX+panelW-16) act(session.removeEdit(change));
            else {
                var spot=session.editPosition(change);
                if (spot!=null) {
                    centerU=(spot.x()-session.minX)/(double)WorldPreview.PIXEL;
                    centerV=(spot.z()-session.minZ)/(double)WorldPreview.PIXEL;
                }
                choose(Tool.NONE);
            }
            return true;
        }
        if (!mouseOnMap(x,y)) return false;
        int at=handleAt(x,y);
        if (button==1) {
            if (at>=0) reshape(kind,at,null,false);
            else if (first!=null) undo();
            else choose(Tool.NONE);
            return true;
        }
        if (button!=0 && button!=2) return false;
        handle=-1;
        if (button==0 && selected!=null) {
            var pick=pickAt(x,y);
            insert=at<0;
            if (!insert || session.onRoad(selected,pick)) {
                handle=insert?selected.segment(pick):at;
                moving=insert?pick.snapped():selected.point(at);
            }
        }
        pressed=true;
        pressButton=button;
        dragging=button==2;
        pressX=x; pressY=y; pressU=centerU; pressV=centerV;
        return true;
    }

    protected final boolean dragged(double x,double y,int button) {
        if (!pressed || button!=pressButton) return false;
        if (!dragging && Math.abs(x-pressX)+Math.abs(y-pressY)>3) dragging=true;
        if (dragging && handle>=0) moving=mouseOnMap(x,y)?pickAt(x,y):null;
        else if (dragging) {
            double span=session.size/zoom;
            centerU=pressU-(x-pressX)*span/side;
            centerV=pressV-(y-pressY)*span/side;
        }
        return true;
    }

    protected final boolean released(double x,double y,int button) {
        if (!pressed || button!=pressButton) return false;
        pressed=false;
        if (handle>=0) {
            if ((dragging || insert) && moving!=null && mouseOnMap(x,y)) reshape(kind,handle,moving,insert);
            moving=null;
            handle=-1;
        } else if (!dragging && button==0 && mouseOnMap(x,y)) use(pickAt(x,y));
        dragging=false;
        return true;
    }

    private void use(WorldPreview.Pick pick) {
        if (pick==null) return;
        switch (tool) {
            case NONE -> {
                selected=session.select(pick);
                if (selected!=null) kind=selected.tier();
                message=null;
                refreshButtons();
            }
            case REMOVE -> act(session.remove(pick));
            case SPAWN -> { act(session.setSpawn(pick)); if (message==null) choose(Tool.NONE); }
            case ROAD -> {
                if (pending!=null) return;
                if (session.overWater(pick)) { act(tr("edit.water")); return; }
                if (first==null) { first=pick; message=null; return; }
                var problem=session.pathProblem(first,pick);
                if (problem!=null) { act(problem); return; }
                retryFromStart=true;
                pendingFrom=first;
                pendingTo=pick;
                first=null;
                message=null;
                pending=session.addPath(pendingFrom,pendingTo,KINDS[kind]);
            }
        }
    }

    // The answer of a change: null when it was made.
    private void act(Component problem) {
        message=problem;
        messageGood=false;
        messageAt=System.currentTimeMillis();
        changesAt=-1;
        refreshButtons();
    }

    // ---- create or go back ---------------------------------------------------------------------------------

    private void decide(boolean create) {
        if (decided || pending!=null) return;
        sheet=Sheet.MAP;
        decided=true;
        back=!create;
        SettingsLink.log("Preview screen: "+(create?"create":"back")+" with "+session.edits()+" changes");
        // Back leaves once the client's world load is over: it still waits for the server here (PreviewWaitMixin,
        // PreviewLoadedMixin).
        if (!create) {
            WorldPreview.afterLoad=() -> {
                release();
                leave();
                session.dropWorld();
            };
        }
        session.decide(create);
        refreshButtons();
    }

    @Override
    public void removed() {
        // The settings screen comes and goes over this one; the texture goes with the decision.
        if (decided && !back) release();
        super.removed();
    }

    // ---- the unattended check ------------------------------------------------------------------------------

    private void autotest() {
        long now=System.currentTimeMillis();
        if (autoAt==0) autoAt=now;
        // A picture shows the frame before it: wait until the plan has been done for a while.
        if (session.busy() || pending!=null || session.version.get()==0) { idleSince=0; return; }
        if (idleSince==0) idleSince=now;
        if (now-autoAt<1500 || now-idleSince<1500) return;
        autoAt=now;
        boolean walk=AUTOTEST.startsWith("walk");
        switch (autoStep++) {
            case 0 -> { shot("preview-1-planned"); SettingsLink.log("Preview autotest: planned: "+session.status().getString()); }
            case 1 -> {
                if (!walk) { autoStep=20; return; }
                if (edits!=null && !data.explored && !data.density.isEmpty()) {
                    int before=edits.density();
                    nextDensity();
                    SettingsLink.log("Preview autotest: density "+before+" -> "+(edits==null?"?":edits.density()));
                }
            }
            case 2 -> shot("preview-2-density");
            case 3 -> {
                // The Road tool: a road of the plan, then open land some way off it.
                lastAnswer=RoadGame.literal("no road with open land beside it");
                for (var road:session.roads(false)) {
                    var at=session.pick(session.pixelX(road.x()),session.pixelZ(road.z()));
                    var land=landNear(road.x(),road.z(),160);
                    if (at==null || !at.road() || land==null) continue;
                    draw(road.x(),road.z(),land.x(),land.z());
                    break;
                }
            }
            case 4 -> {
                SettingsLink.log("Preview autotest: road from a road: "+answer(lastAnswer));
                // Then a village to open land beside it.
                lastAnswer=RoadGame.literal("no village with open land beside it");
                for (var village:session.places("village")) {
                    var land=landNear(village.x(),village.z(),200);
                    if (land==null) continue;
                    draw(village.x(),village.z(),land.x(),land.z());
                    break;
                }
            }
            case 5 -> SettingsLink.log("Preview autotest: road from a village: "+answer(lastAnswer));
            case 6 -> { shot("preview-3-edits"); SettingsLink.log("Preview autotest: changes: "+lines()); }
            case 7 -> {
                // The Remove tool on the plan's road nearest the spawn whose spot on the map is not a place.
                Component problem=RoadGame.literal("no road");
                choose(Tool.REMOVE);
                for (var road:session.roads(false)) {
                    var at=session.pick(session.pixelX(road.x()),session.pixelZ(road.z()));
                    if (at==null || !at.road()) continue;
                    int[] parts={0};
                    boolean canCut=session.traceCut(at,(ew,start,end,center)->parts[0]++);
                    if (!canCut) continue;
                    if (parts[0]==0) throw new AssertionError("Cut had no visible road");
                    SettingsLink.log("Preview autotest: highlighted "+parts[0]+" road sections before removal");
                    click(road.x(),road.z());
                    problem=message;
                    if (problem==null) break;
                }
                choose(Tool.REMOVE);
                act(problem);
                SettingsLink.log("Preview autotest: cut: "+answer(problem));
            }
            case 8 -> { shot("preview-4-cut"); SettingsLink.log("Preview autotest: changes: "+lines()); }
            case 9 -> { act(session.undo()); SettingsLink.log("Preview autotest: undo"); }
            case 10 -> { shot("preview-5-undo"); SettingsLink.log("Preview autotest: changes: "+lines()); }
            case 11 -> {
                // Zoom in twice on the middle of the map, by the wheel.
                scrolled(mapX+side/2.0,mapY+side/2.0,1);
                scrolled(mapX+side/2.0,mapY+side/2.0,1);
                // And the list scrolled up one row, and back.
                scrolled(panelX+4,listY+2,1);
                SettingsLink.log("Preview autotest: list from "+listStart()+" of "+changes.size()+" in "+listRows+" rows");
                scrolled(panelX+4,listY+2,-1);
                SettingsLink.log("Preview autotest: zoom "+zoom);
            }
            case 12 -> shot("preview-6-zoom");
            case 13 -> {
                // Out to 4 km across: the map beyond the first square is planned as it comes into view.
                while (zoomAt>1) zoomTo(zoomAt-1,mapX+side/2.0,mapY+side/2.0);
                fit();
                SettingsLink.log("Preview autotest: zoom out to "+zoom);
            }
            case 14 -> { shot("preview-7-wide"); SettingsLink.log("Preview autotest: wide: "+session.status().getString()); }
            case 15 -> {
                // Dragged a whole map's width to the west with the middle button: the land east of it comes in.
                zoomTo(WHOLE,mapX+side/2.0,mapY+side/2.0);
                pressed(mapX+side-2,mapY+side/2.0,2);
                dragged(mapX+2,mapY+side/2.0,2);
                released(mapX+2,mapY+side/2.0,2);
                fit();
                SettingsLink.log("Preview autotest: dragged east to "+Math.round(viewU)+","+Math.round(viewV));
            }
            case 16 -> { shot("preview-8-east"); SettingsLink.log("Preview autotest: east: "+session.status().getString()); }
            case 17 -> {
                centerU=-5;
                fit();
                if (centerU!=-5) throw new AssertionError("West pan reset to spawn");
                SettingsLink.log("Preview autotest: west pan retained");
                // The Spawn tool on land near the spawn, then the plan exported.
                centerU=Double.NaN;
                var land=landNear(session.spawnX(),session.spawnZ(),300);
                if (land==null) { SettingsLink.log("Preview autotest: no land for the spawn"); return; }
                choose(Tool.SPAWN);
                use(land);
                if (message==null) {
                    key(KEY_HOME,0);
                    if (centerU!=(land.x()-session.minX)/(double)WorldPreview.PIXEL
                            || centerV!=(land.z()-session.minZ)/(double)WorldPreview.PIXEL)
                        throw new AssertionError("Home missed the selected spawn");
                    SettingsLink.log("Preview autotest: Home found the selected spawn");
                }
                SettingsLink.log("Preview autotest: spawn at "+land.x()+" "+land.z()+": "+answer(message));
            }
            case 18 -> {
                export();
                SettingsLink.log("Preview autotest: export: "+answer(message)+" ok="+session.exported());
            }
            case 19 -> { shot("preview-9-spawn"); SettingsLink.log("Preview autotest: changes: "+lines()); }
            case 20 -> decide(!AUTOTEST.endsWith("back"));
            default -> {}
        }
    }

    private long idleSince;
    // The answer to the last road looked for.
    private Component lastAnswer;

    // A left click on the map at a block, as the mouse gives it: pressed and let go on the same spot.
    private void click(int x,int z) {
        fit();
        double sx=mapX+((x-session.minX)/(double)WorldPreview.PIXEL-viewU)*side/viewSpan,sz=mapY+((z-session.minZ)/(double)WorldPreview.PIXEL-viewV)*side/viewSpan;
        pressed(sx,sz,0);
        released(sx,sz,0);
    }

    // Draws a road with the Road tool, from one block to another, by two clicks on the map.
    private void draw(int x0,int z0,int x1,int z1) {
        // The square the plan started with in view, so both ends are on it.
        zoomAt=WHOLE;
        zoom=ZOOMS[WHOLE];
        centerU=Double.NaN;
        fit();
        tool=Tool.ROAD;
        first=null;
        message=null;
        click(x0,z0);
        if (first!=null) {
            int count=session.edits();
            var start=first;
            use(first);
            if (message==null || first!=start || pending!=null) throw new AssertionError("Start lost after a short route");
            use(new WorldPreview.Pick("water",x1,z1,null));
            if (message==null || first!=start || pending!=null) throw new AssertionError("Start lost at water");
            use(new WorldPreview.Pick("land",start.x()+3201,start.z(),null));
            if (message==null || first!=start || pending!=null) throw new AssertionError("Start lost beyond limit");
            for (int distance:new int[]{24,3200}) {
                var end=new WorldPreview.Pick("land",start.x()+distance,start.z(),null);
                if (session.pathProblem(start,end)!=null) throw new AssertionError("Valid limit refused");
            }
            SettingsLink.log("Preview autotest: water and distance checks retained start, 24 and 3200 allowed");
            key('Z',MOD_CONTROL);
            if (first!=null || count!=session.edits()) throw new AssertionError("Undo removed a previous edit");
            click(x0,z0);
            SettingsLink.log("Preview autotest: unfinished point cancelled without changing roads");
        }
        click(x1,z1);
        lastAnswer=pending!=null?RoadGame.literal("no answer"):message!=null?message:RoadGame.literal("nothing was looked for");
        refreshButtons();
    }

    // Open land, not a road or a place, about this many blocks from a block, or null.
    private WorldPreview.Pick landNear(int x,int z,int blocks) {
        for (int a=0;a<16;a++) {
            double angle=a*Math.PI/8;
            int bx=x+(int)Math.round(blocks*Math.cos(angle)),bz=z+(int)Math.round(blocks*Math.sin(angle));
            var p=session.pick(session.pixelX(bx),session.pixelZ(bz));
            if (p!=null && p.kind().equals("land")) return p;
        }
        return null;
    }

    private static String answer(Component problem) { return problem==null?"done":"refused, "+problem.getString(); }

    private String lines() {
        var out=new ArrayList<String>();
        var problems=session.editProblems();
        var lines=session.editLines();
        for (int i=0;i<lines.size();i++)
            out.add(lines.get(i).getString()+(i<problems.size() && problems.get(i)!=null?" ("+problems.get(i).getString()+")":""));
        return out.isEmpty()?"none":String.join("; ",out);
    }
}
