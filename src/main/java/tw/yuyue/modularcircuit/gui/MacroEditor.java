package tw.yuyue.modularcircuit.gui;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.core.CommandKeys;
import tw.yuyue.modularcircuit.core.MacroPlan;

final class MacroEditor extends CompactScreen {
    private final CommandScreen owner;
    private String raw, action, delay, error="";
    private int h;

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
            field(span-60,21,60,5,delay,Text.literal("GT"),s->{delay=s;error="";});
        var box=addDrawableChild(new EditBoxWidget(textRenderer,left,top+60,span-8,h-118,
                t("macro_hint"),t("macro")));
        box.setMaxLength(MacroPlan.MAX_INPUT);
        box.setText(raw);
        box.setChangeListener(s->{raw=s;error="";});
        setInitialFocus(box);
        button(0,h-23,span/2-2,t("macro_apply"),this::apply);
        button(span/2+2,h-23,span/2-2,t("cancel"),this::close);
    }

    private void apply() {
        int ticks;
        try { ticks=Integer.parseInt(delay); } catch(NumberFormatException e) { ticks=0; }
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
        line(ctx,0,h-40,span,error.isEmpty()?t("macro_note_"+action).getString():error,error.isEmpty()?GOLD:RED);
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
            button(span/2-52,h-23,104,Text.translatable("mc.gui.done"),this::close);
        }
        @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
            super.renderBackground(ctx,x,y,delta);
            for (int i=0;i<rows && page*rows+i<lines.size();i++)
                ctx.drawTextWithShadow(textRenderer,lines.get(page*rows+i),left+4,top+24+12*i,WHITE);
        }
    }
}
