package tw.yuyue.modularcircuit.gui;

import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.core.CommandKeys;
import tw.yuyue.modularcircuit.core.CommandKeys.Entry;

public final class CommandWheelScreen extends Screen {
    public record Options(int slots, int size, int opacity, int center,
                          boolean names, boolean preview, boolean sound, boolean scroll) {}

    private static final double TURN = 2*Math.PI;
    /** 2.2 plain theme: grey slots, a white edge on the pointed slot, vanilla yellow for its name. */
    private static final int GOLD = 0xffff55, WHITE = 0xe6e8ee, DIM = 0x9ca2af;
    private final CommandKeys commands;
    private final Options opt;
    private final boolean hold;
    private final BooleanSupplier down;
    private final List<String> pages;
    private final Entry[] entries;
    private ClientWorld world;
    private int page, selected = -1, radius;
    private boolean finished;
    private long since;

    public CommandWheelScreen(CommandKeys commands, Options opt, boolean hold, BooleanSupplier down) {
        super(Text.translatable("mc.feature.command_wheel.name"));
        this.commands = commands;
        this.opt = opt;
        this.hold = hold;
        this.down = down;
        pages = commands.pages();
        entries = new Entry[opt.slots];
        changePage(0);
    }

    private void changePage(int offset) {
        page = Math.floorMod(page+offset,pages.size());
        selected = -1;
        java.util.Arrays.fill(entries,null);
        for (Entry e : commands.entries()) {
            if (e.slot()>0 && e.slot()<=entries.length && pages.get(page).equals(e.page()))
                entries[e.slot()-1] = e;
        }
    }

    @Override protected void init() {
        if (world == null) world = client.world;
        radius = Math.min(Math.min(width/2-6,height/2-22), Math.min(108,height*36/100)*opt.size/100);
    }

    @Override public boolean shouldPause() { return false; }

    private boolean valid() {
        return !finished && client.currentScreen == this && client.isWindowFocused() && client.world == world
                && world != null && client.player != null && client.player.isAlive() && commands.ready();
    }

    @Override public void tick() {
        if (!valid()) close();
        else if (hold && !down.getAsBoolean()) accept();
    }

    @Override public void close() {
        finished = true;
        if (client.currentScreen == this) client.setScreen(null);
    }

    // Slot 1 points up. Extending the wedges to the window edge allows fast flicks.
    private int hit(double x,double y) {
        double dx = x-width/2, dy = y-height/2;
        if (Math.hypot(dx,dy) <= radius*opt.center/100.0) return -1;
        return Math.floorMod((int)Math.round(Math.atan2(dx,-dy)*opt.slots/TURN),opt.slots);
    }

    public void accept() {
        var window = client.getWindow();
        choose(hit(client.mouse.getX()*width/window.getWidth(),client.mouse.getY()*height/window.getHeight()));
    }

    private void choose(int index) {
        Entry e = index<0 ? null : entries[index];
        boolean run = valid() && e!=null && commands.available(e);
        close();
        if (run) commands.invoke(e);
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if (button==GLFW.GLFW_MOUSE_BUTTON_RIGHT) close();
        else if (!hold && button==GLFW.GLFW_MOUSE_BUTTON_LEFT) choose(hit(x,y));
        return true;
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        if (opt.scroll && pages.size()>1 && vertical!=0) changePage(vertical>0?-1:1);
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        if (key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT) {
            changePage(key==GLFW.GLFW_KEY_LEFT?-1:1);
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    private void arc(DrawContext ctx,double inner,double outer,double start,double end,int argb) {
        var matrix = ctx.getMatrices().peek().getPositionMatrix();
        var buffer = ctx.getVertexConsumers().getBuffer(RenderLayer.getGui());
        int steps = (int)Math.ceil((end-start)*24);
        for (int i=0;i<steps;i++) {
            double a = start+(end-start)*i/steps, b = start+(end-start)*(i+1)/steps;
            float ax=(float)Math.sin(a),ay=-(float)Math.cos(a),bx=(float)Math.sin(b),by=-(float)Math.cos(b);
            buffer.vertex(matrix,ax*(float)inner,ay*(float)inner,0).color(argb).next();
            buffer.vertex(matrix,bx*(float)inner,by*(float)inner,0).color(argb).next();
            buffer.vertex(matrix,bx*(float)outer,by*(float)outer,0).color(argb).next();
            buffer.vertex(matrix,ax*(float)outer,ay*(float)outer,0).color(argb).next();
        }
    }

    private String fit(String text,int room) {
        return textRenderer.getWidth(text)<=room ? text : textRenderer.trimToWidth(text,Math.max(0,room-9))+"...";
    }

    private void line(DrawContext ctx,String value,int x,int y,int color) {
        ctx.drawTextWithShadow(textRenderer,value,x-textRenderer.getWidth(value)/2,y-4,color);
    }

    private String tr(String key) { return Text.translatable("mc.wheel."+key).getString(); }

    private void caption(DrawContext ctx,String text,int y,int color) {
        String shown = fit(text,width-16);
        int half = textRenderer.getWidth(shown)/2+5;
        ctx.fill(-half,y-7,half,y+7,tw.yuyue.modularcircuit.gui.theme.Theme.lift(0xdc0a0c11));
        line(ctx,shown,0,y,color);
    }

    @Override public void render(DrawContext ctx,int mx,int my,float delta) {
        // No themed backdrop here, so the interface brightness and mark are read first.
        tw.yuyue.modularcircuit.gui.theme.Theme.refresh();
        int next = hit(mx,my);
        if (next!=selected) {
            selected=next;
            since=Util.getMeasuringTimeMs();
            if (opt.sound && selected>=0)
                client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK,1.6f));
        }
        int alpha = (255*opt.opacity/100)<<24;
        double step=TURN/opt.slots, inner=radius*.47;
        var matrices=ctx.getMatrices();
        matrices.push();
        matrices.translate(width/2,height/2,0);
        arc(ctx,0,inner-1,0,TURN,alpha | tw.yuyue.modularcircuit.gui.theme.Theme.lift(0x0a0c11) & 0xffffff);
        double cancel = radius*opt.center/100.0;
        arc(ctx,cancel-1,cancel,0,TURN,selected<0?tw.yuyue.modularcircuit.gui.theme.Theme.alpha(tw.yuyue.modularcircuit.gui.theme.Theme.MARK,0x90):tw.yuyue.modularcircuit.gui.theme.Theme.alpha(tw.yuyue.modularcircuit.gui.theme.Theme.EDGE_HOVER,0x40));
        for (int i=0;i<opt.slots;i++) {
            double a=(i-.5)*step+.012,b=(i+.5)*step-.012;
            boolean focus=i==selected;
            boolean active=entries[i]!=null && commands.available(entries[i]);
            // Slot fills and edges take the interface brightness; the pointed slot's edge takes the mark colour.
            int edge=focus?(active?tw.yuyue.modularcircuit.gui.theme.Theme.MARK:0xb05050):tw.yuyue.modularcircuit.gui.theme.Theme.lift(active?0x4a5061:0x2a2e38);
            // Rainbow: an active slot's edge takes the flowing hue at its outer middle, so the colours run round.
            if (tw.yuyue.modularcircuit.gui.theme.Theme.flowing() && active) edge=tw.yuyue.modularcircuit.gui.theme.Theme.flow((float)(width/2+Math.sin(i*step)*radius),(float)(height/2-Math.cos(i*step)*radius)) & 0xffffff;
            int outer=radius+(focus?3:0);
            arc(ctx,inner,outer,a,b,alpha | tw.yuyue.modularcircuit.gui.theme.Theme.lift(focus?(active?0x3a3d46:0x3a2a2a):(active?0x1f222b:0x121419)) & 0xffffff);
            arc(ctx,outer-(focus?3:1),outer,a,b,0xff000000 | edge);
        }
        ctx.draw();
        int room=(int)Math.min(radius*.45,radius*.69*step)-2;
        for (int i=0;i<opt.slots;i++) {
            double a=i*step;
            int x=(int)Math.round(Math.sin(a)*radius*.73),y=(int)Math.round(-Math.cos(a)*radius*.73);
            Entry e=entries[i];
            boolean active=e!=null && commands.available(e);
            String label=opt.names && e!=null && room>=18 ? fit(e.name(),room) : ""+(i+1);
            line(ctx,label,x,y,i==selected?GOLD:active?WHITE:DIM);
        }
        Entry current=selected<0?null:entries[selected];
        int space=(int)(inner*1.72);
        if (current==null) line(ctx,fit(tr(selected<0?"cancel":"empty"),space),0,0,DIM);
        else {
            boolean enabled=commands.available(current);
            boolean details=!enabled || opt.preview;
            line(ctx,fit(opt.names?current.name():"#"+(selected+1),space),0,details?-6:0,GOLD);
            if (details) {
                String value=enabled?current.preview():tr("inactive");
                int length=textRenderer.getWidth(value);
                int excess=Math.max(0,length-space);
                if (excess>0) {
                    int shift=(int)Math.max(0,Math.min(excess,((Util.getMeasuringTimeMs()-since)/45)%(excess+40)-20));
                    ctx.enableScissor(width/2-space/2, height/2, width/2+space/2, height/2+14);
                    ctx.drawTextWithShadow(textRenderer,value,-space/2-shift,3,WHITE);
                    ctx.disableScissor();
                } else line(ctx,value,0,7,WHITE);
            }
        }
        String heading=pages.get(page)+"   "+(page+1)+" / "+pages.size();
        caption(ctx,pages.size()>1?"<   "+heading+"   >":heading,-radius-12,WHITE);
        String hint=commands.entries().stream().noneMatch(e->e.slot()>0)?tr("setup"):tr(hold?"hold":"toggle");
        caption(ctx,hint,radius+12,DIM);
        matrices.pop();
    }
}
