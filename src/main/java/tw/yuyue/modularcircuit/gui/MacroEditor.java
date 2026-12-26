package tw.yuyue.modularcircuit.gui;

import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.core.CommandKeys;
import tw.yuyue.modularcircuit.core.CommandRanges;
import tw.yuyue.modularcircuit.core.MacroPlan;
import tw.yuyue.modularcircuit.core.MacroRanges;

/**
 * Multi-line macro editor. 2.0: TAB completes the line under the cursor (CommandSuggestions); below the box that
 * line's expected range, its usage or syntax error and a description of the argument under the cursor are shown,
 * and the world outlines the ranges of all lines.
 * Depends on: CommandScreen (owner, receives the result), MacroPlan (compile, ticks), MacroRanges (ranges, preview).
 */
final class MacroEditor extends CompactScreen {
    private final CommandScreen owner;
    private String raw, action, delay, error="";
    private int h, cursor=-1, age;
    private CommandSuggestions suggest;
    private boolean edited=true, moved;
    private List<CommandRanges.Result> all=List.of();
    private Text range;
    private boolean rangeWarn;

    MacroEditor(CommandScreen owner,String command,String action,int delay) {
        super(owner,"command_keys");
        this.owner=owner;
        this.action=action;
        this.delay=Integer.toString(delay);
        raw=command;
    }

    @Override protected void init() {
        h=Math.min(height,300);
        layout(414,h);
        button(0,21,span/2-21,t("macro_"+action),()->{
            var modes=CommandKeys.ACTIONS;
            action=modes.get((modes.indexOf(action)+1)%modes.size());
            error="";
            clearAndInit();
        });
        button(span/2-18,21,51,t("macro_help"),()->client.setScreen(new Guide(this)));
        if (action.equals("interval"))
            field(span-60,21,60,8,delay,Text.literal("GT"),s->{delay=s;error="";});
        // Three lines under the box: the range of the cursor line, its usage or error, then what the argument is.
        var box=addDrawableChild(new EditBoxWidget(textRenderer,left,top+60,span-8,h-142,
                t("macro_hint"),t("macro")));
        box.setMaxLength(MacroPlan.MAX_INPUT);
        box.setText(raw);
        suggest=new CommandSuggestions(box,textRenderer);
        box.setChangeListener(s->{raw=s;error="";edited=true;suggest.edited();});
        setInitialFocus(box);
        edited=true;
        button(0,h-23,span/2-2,t("macro_apply"),this::apply);
        button(span/2+2,h-23,span/2-2,t("cancel"),this::close);
    }

    /**
     * Refreshes the ranges: all lines after an edit, the cursor line after a move, and both once a second
     * because the player may still move while this screen is open in multiplayer.
     */
    @Override public void tick() {
        super.tick();
        suggest.tick();
        if (suggest.cursor()!=cursor) { cursor=suggest.cursor(); moved=true; }
        if (++age%20==0) edited=true;
        if (!edited && !moved) return;
        var ranges=owner.model().ranges();
        if (edited) all=ranges.inspectAll(raw);
        var line=ranges.inspect(MacroRanges.command(suggest.line()));
        range=MacroRanges.summary(line);
        rangeWarn=MacroRanges.warns(line);
        ranges.preview(this,all,line==null?List.of():List.of(line));
        suggest.refreshUsage();
        edited=moved=false;
    }

    private void apply() {
        int ticks;
        // Same units as @wait (2.0): 10, 10gt, 5rt, 2s or 500ms, stored as game ticks.
        try { ticks=MacroPlan.ticks(delay); } catch(MacroPlan.Invalid e) { ticks=0; }
        if (ticks<1 || ticks>72000) {
            if (action.equals("interval")) { error=t("macro_delay").getString();return; }
            ticks=10;
        }
        try { owner.applyMacro(MacroPlan.compile(raw,action,ticks).source(),action,ticks); }
        catch (MacroPlan.Invalid ex) {
            error=t("macro_line",ex.line,t(ex.getMessage())).getString();
            return;
        }
        close();
    }

    @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
        super.renderBackground(ctx,x,y,delta);
        if(action.equals("interval")) line(ctx,span/2+36,26,span/2-99,t("macro_gt").getString(),DIM);
        line(ctx,0,45,span,t("macro_hint").getString(),DIM);
        if (range!=null) line(ctx,0,h-78,span,range.getString(),rangeWarn?RED:GOLD);
        line(ctx,0,h-66,span,suggest.usage().getString(),suggest.usageError()?RED:DIM);
        line(ctx,0,h-54,span,suggest.help().getString(),DIM);
        line(ctx,0,h-40,span,error.isEmpty()?t("macro_note_"+action).getString():error,error.isEmpty()?GOLD:RED);
    }

    @Override public void render(DrawContext ctx,int x,int y,float delta) {
        super.render(ctx,x,y,delta);
        suggest.render(ctx);
    }

    // The open completion list takes TAB, arrows, Enter, Esc and clicks first; everything else edits as before.
    @Override public boolean keyPressed(int code,int scan,int mods) {
        return suggest.keyPressed(code,mods) || super.keyPressed(code,scan,mods);
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        return suggest.mouseClicked(x,y) || super.mouseClicked(x,y,button);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        return suggest.mouseScrolled(x,y,vertical) || super.mouseScrolled(x,y,horizontal,vertical);
    }

    private static final class Guide extends CompactScreen {
        private java.util.List<net.minecraft.text.OrderedText> lines;
        private int rows,page;
        Guide(MacroEditor parent) { super(parent,"command_keys"); }
        @Override protected void init() {
            int h=Math.min(300,height);
            layout(414,h);
            lines=textRenderer.wrapLines(t("macro_guide"),span-8);
            rows=Math.max(1,(h-52)/12);
            page=Math.min(page,Math.max(0,(lines.size()-1)/rows));
            button(0,h-23,40,Text.literal("<"),()->{page--;clearAndInit();}).active=page>0;
            button(span-40,h-23,40,Text.literal(">"),()->{page++;clearAndInit();}).active=(page+1)*rows<lines.size();
            button(span/2-52,h-23,104,net.minecraft.screen.ScreenTexts.DONE,this::close);
        }
        @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
            super.renderBackground(ctx,x,y,delta);
            for (int i=0;i<rows && page*rows+i<lines.size();i++)
                ctx.drawTextWithShadow(textRenderer,lines.get(page*rows+i),left+4,top+24+12*i,WHITE);
        }
    }
}
