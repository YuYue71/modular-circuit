package tw.yuyue.modularcircuit.visual;

import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.gui.CompactScreen;

final class EventScreen extends CompactScreen {
    private static final String[] FILTERS={"all","local","client","tis","marks"};
    private int filter,channel,page,count,pages;
    private boolean running;
    private List<EventTrace.Row> visible=List.of();
    EventScreen(Screen parent) { super(parent,"event_view"); }
    @Override public boolean shouldPause() { return false; }

    @Override protected void init() {
        layout(510,Math.min(294,height));
        count=Math.max(1,(height-2*top-78)/14);
        int w=span/4;
        running=Scope.recording();
        button(span-104,2,54,t(running?"scope_pause":"scope_start"),()->{
            Scope.toggleRecording();page=0;clearAndInit();
        }).active=Scope.ready();
        button(span-48,2,48,Text.translatable("mc.gui.back"),this::close);
        button(0,23,w-2,t("ev_"+FILTERS[filter]),()->{filter=(filter+1)%FILTERS.length;page=0;clearAndInit();});
        button(w,23,w-2,channel==0?t("ev_channels"):Text.literal("C"+channel),()->{channel=(channel+1)%5;page=0;clearAndInit();});
        button(2*w,23,w-2,t("ev_older"),()->{page++;refresh();});
        button(3*w,23,w,t("ev_newer"),()->{page=Math.max(0,page-1);refresh();});
        refresh();
    }
    private void refresh() {
        var all=EventTrace.snapshot().stream()
                .filter(r->channel==0 || (r.mask()&(1<<(channel-1)))!=0)
                .filter(r->filter==0 || (filter==4?EventTrace.marked(r.id()):FILTERS[filter].equals(r.source())))
                .toList();
        pages=Math.max(0,all.size()-1)/count+1;
        page=Math.min(page,pages-1);
        int end=all.size()-page*count;
        visible=all.subList(Math.max(0,end-count),end);
    }
    @Override public void tick() {
        if(running!=Scope.recording()) clearAndInit();
        else if(running) refresh();
    }
    private int index(double x,double y) {
        return x<left || x>=left+span || y<top+56?-1:(int)(y-top-56)/14;
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        int i=index(x,y);
        if(button==0 && i>=0 && i<visible.size()) {
            EventTrace.mark(visible.get(i)); refresh(); return true;
        }
        return super.mouseClicked(x,y,button);
    }
    private String label(EventTrace.Row r) {
        String time=r.gt()<0?" CT#"+r.sample():" "+r.gt()+":"+r.order();
        return "#"+r.id()+" "+t("ev_"+r.source()).getString()+time+" "+EventTrace.channels(r.mask())+" "+
                t("ev_"+r.kind()).getString()+" "+r.detail()+(r.parent()==0?"":"  <- #"+r.parent());
    }
    @Override public void renderBackground(DrawContext ctx,int mx,int my,float delta) {
        super.renderBackground(ctx,mx,my,delta);
        line(ctx,0,44,span,(page+1)+"/"+pages+"  "+t("ev_hint").getString(),DIM);
        int hover=index(mx,my);
        if(visible.isEmpty()) line(ctx,4,63,span-8,t("ev_empty").getString(),DIM);
        for(int i=0;i<visible.size();i++) {
            var row=visible.get(i);
            int y=56+i*14;
            boolean mark=EventTrace.marked(row.id());
            ctx.fill(left,top+y,left+span,top+y+14,hover==i?0xff32465b:i%2==0?0xff142333:0xff0c1723);
            int color=switch(row.source()) {case "local"->0x75ede0;case "tis"->0xd0abff;default->WHITE;};
            line(ctx,3,y+3,span-6,(mark?"* ":"")+label(row),mark?GOLD:color);
        }
        line(ctx,0,57+count*14,span,t("ev_clock").getString(),DIM);
        if(hover>=0 && hover<visible.size()) {
            var row=visible.get(hover);
            ctx.drawOrderedTooltip(textRenderer,textRenderer.wrapLines(Text.literal(label(row)+(row.gt()<0?"":"  CT#"+row.sample())),Math.min(350,width-40)),mx,my);
        }
    }
}
