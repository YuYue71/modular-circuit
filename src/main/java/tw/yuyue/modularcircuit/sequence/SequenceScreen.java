package tw.yuyue.modularcircuit.sequence;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.gui.CompactScreen;
import static tw.yuyue.modularcircuit.sequence.Sequences.*;

final class SequenceScreen extends CompactScreen {
    private String status="";
    private int page=cursor/4;
    SequenceScreen(Screen parent) { super(parent,"sequence_replay"); }
    private Text seq(String key,Object... args) {return t("seq_"+key,args);}
    private void confirm(String title,Runnable action) {
        var world=client.world;
        int token=generation;
        Text note=seq(title.equals("warn")?"warning":"replace_note");
        if (title.equals("warn") && idOnly()) note=note.copy().append(" ").append(seq("id_only"));
        client.setScreen(new ConfirmScreen(ok->{
            if (world==null || client.world!=world || token!=generation) {client.setScreen(null);return;}
            client.setScreen(this);
            if (ok) action.run();
        },seq(title),note));
    }

    private void runStep(boolean single) {
        confirm("warn",()->{client.setScreen(null);play(single);});
    }

    private void transfer(boolean load) {
        status="working";
        try { SequenceFile.begin(load); }
        catch (RuntimeException e) { status="error"; }
        clearAndInit();
    }

    void finished(String message) {
        status=message;
        if (status.equals("loaded")) page=0;
        clearAndInit();
    }

    @Override protected void init() {
        layout(414,180);
        int a=span/4;
        if (SequenceFile.busy()) {
            button(span-54,2,54,Text.translatable("mc.gui.back"),this::close);
            button((span-100)/2,100,100,seq("cancel"),SequenceFile::cancel);
            return;
        }
        page=Math.min(page,Math.max(0,(steps.size()-1)/4));
        button(span-138,2,80,seq(steps.isEmpty()?"record":"append"),()->{
            client.setScreen(null);
            record();
        });
        button(span-54,2,54,Text.translatable("mc.gui.back"),this::close);
        button(0,23,a-2,seq(cursor>0 && cursor<steps.size()?"resume":"play"),()->runStep(false)).active=!steps.isEmpty();
        button(a,23,a-2,seq("step"),()->runStep(true)).active=!steps.isEmpty();
        button(a*2,23,a-2,seq("stop"),()->{clear();page=0;status="";clearAndInit();});
        button(a*3,23,span-a*3,seq("clear"),()->confirm("clear",()->{
            replace(null,java.util.List.of());page=0;status="";clearAndInit();
        })).active=!steps.isEmpty();
        button(0,44,a-2,seq(loop?"loop":"once"),()->{loop=!loop;clearAndInit();});
        button(a,44,a-2,seq(relative?"relative":"absolute"),()->{relative=!relative;clear();clearAndInit();});
        button(2*a,44,a-2,Text.literal(rates[speed]+"x"),()->{speed=(speed+1)%rates.length;clearAndInit();});
        button(3*a,44,20,Text.literal("<"),()->{page--;clearAndInit();}).active=page>0;
        button(span-20,44,20,Text.literal(">"),()->{page++;clearAndInit();}).active=(page+1)*4L<steps.size();
        field(0,125,span-124,40,file,seq("file"),s->{file=s;status="";});
        button(span-120,125,58,seq("import"),()->confirm("import",()->transfer(true)));
        button(span-58,125,58,seq("export"),()->transfer(false)).active=!steps.isEmpty();
    }

    @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
        super.renderBackground(ctx,x,y,delta);
        int a=span/4;
        if (SequenceFile.busy()) {
            line(ctx,0,52,span,SequenceFile.progress().getString(),GOLD);
            line(ctx,0,70,span,seq("reserve").getString(),DIM);
            return;
        }
        line(ctx,span-253,6,112,Math.min((long)cursor+1,steps.size())+" / "+steps.size(),GOLD);
        line(ctx,3*a+23,48,span-3*a-44,""+(page+1),DIM);
        if (steps.isEmpty()) line(ctx,0,82,span,seq("empty").getString(),DIM);
        for(int i=4*page;i<Math.min(steps.size(),4L*page+4);i++) {
            Step s;
            try { s=steps.get(i); }
            catch (java.io.UncheckedIOException e) {
                if (!status.equals("error")) storageError();
                status="error";
                break;
            }
            var p=relative?s.pos().subtract(start()):s.pos();
            int y0=67+(i%4)*14;
            String text=(i+1)+"  +"+s.gt()+" GT  "+seq(s.kind().name()).getString()+"  "+p.toShortString()
                    +"  "+(s.kind()==Kind.MOVE?"":s.face().asString())+"  "+Math.round(s.yaw())+"/"+Math.round(s.pitch())
                    +"  "+(s.slot()<0?"":"["+(s.slot()+1)+"] ")+s.item().replace("minecraft:","");
            line(ctx,0,y0,span,text,i==cursor?GOLD:WHITE);
        }
        boolean failed=status.equals("error") || status.equals("low_space");
        line(ctx,0,148,span,seq(status.isEmpty()?(!steps.isEmpty() && idOnly()?"id_only":"note"):status).getString(),
                failed?RED:DIM);
        line(ctx,0,164,span,"config/modular_circuit/sequences/"+file+".json",DIM);
    }
}
