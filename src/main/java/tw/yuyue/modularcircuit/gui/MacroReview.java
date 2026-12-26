package tw.yuyue.modularcircuit.gui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.core.CommandKeys.Entry;
import tw.yuyue.modularcircuit.core.CommandRanges;
import tw.yuyue.modularcircuit.core.MacroPlan;
import tw.yuyue.modularcircuit.core.MacroRanges;

/**
 * The reviewed list is the immutable selection that will be dispatched. 2.0: every command line is followed by its
 * expected range, and the world outlines all ranges while this screen is open.
 * Depends on: MacroPlan (the compiled selection), MacroRanges (ranges and preview).
 */
public final class MacroReview extends CompactScreen {
    private final Entry entry;
    private final MacroPlan plan;
    private final boolean unknown;
    private final Runnable accept;
    private final MacroRanges ranges;
    private List<OrderedText> lines;
    private int page, rows, pages, h;
    private boolean warned;

    public MacroReview(Entry entry,MacroPlan plan,boolean unknown,Runnable accept,MacroRanges ranges) {
        super(null,"command_keys");
        this.entry=entry;
        this.plan=plan;
        this.unknown=unknown;
        this.accept=accept;
        this.ranges=ranges;
    }

    protected void init() {
        h=Math.min(300,height);
        layout(414,h);
        lines=new ArrayList<>();
        var all=new ArrayList<CommandRanges.Result>();
        warned=false;
        for (String s:plan.source().lines().toList()) {
            lines.addAll(textRenderer.wrapLines(Text.literal(s.startsWith("@")?s:"/"+s),span-10));
            if (s.startsWith("@")) continue;
            var range=ranges.inspect(s);
            var note=MacroRanges.summary(range);
            if (range!=null) all.add(range);
            if (note==null) continue;
            boolean warn=range.warns();
            warned|=warn;
            lines.addAll(textRenderer.wrapLines(Text.literal("  ").append(note).styled(st->st.withColor(warn?RED:GOLD)),span-10));
        }
        ranges.preview(this,all,List.of());
        rows=Math.max(1,(h-85)/11);
        pages=Math.max(1,(lines.size()+rows-1)/rows);
        page=Math.min(page,pages-1);
        button(0,h-23,80,t("macro_run"),()->{ close(); accept.run(); }).active=page==pages-1;
        button(span/2-60,h-23,23,Text.literal("<"),()->{page--;clearAndInit();}).active=page>0;
        button(span/2+37,h-23,23,Text.literal(">"),()->{page++;clearAndInit();}).active=page+1<pages;
        button(span-80,h-23,80,t("cancel"),this::close);
    }

    @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
        super.renderBackground(ctx,x,y,delta);
        String mode=t("macro_"+entry.action()).getString();
        if (entry.action().equals("interval")) mode+=" "+entry.interval()+" GT";
        line(ctx,0,23,span,t("macro_summary",plan.steps().size(),plan.totalTicks()).getString()+"  "+mode+"  "+entry.name(),GOLD);
        for(int i=0;i<rows && page*rows+i<lines.size();i++)
            ctx.drawTextWithShadow(textRenderer,lines.get(page*rows+i),left+4,top+41+11*i,WHITE);
        line(ctx,0,h-39,span,t(unknown?"permission":warned?"range_warning":"macro_warning").getString(),unknown||warned?RED:GOLD);
        line(ctx,span/2-27,h-18,56,(page+1)+" / "+pages,DIM);
    }
}
