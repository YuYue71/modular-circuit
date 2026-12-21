package tw.yuyue.modularcircuit.calculator;

import java.util.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.analysis.SignalAnalysis;
import tw.yuyue.modularcircuit.gui.CompactScreen;

public final class ComparatorChain implements ScreenProvider {
    private final Setting<Integer> stages=Setting.integer("stages",3,1,32);
    public String id() { return "comparator_chain"; }
    public String category() { return "tools"; }
    public List<Setting<?>> settings() { return List.of(stages); }
    public Screen createScreen(Screen parent) { return new Chain(parent); }

    Screen fromSignal(Screen parent,int power) {
        var chain=new Chain(parent);
        chain.rear=Integer.toString(power);
        return chain;
    }

    private static final class Stage {
        String left="0",right="0";
        boolean subtract;
        int result;
    }

    private final class Chain extends CompactScreen {
        private final List<Stage> rows=new ArrayList<>();
        private String rear="0";
        private int page, result;
        private ButtonWidget copy;

        Chain(Screen parent) {
            super(parent,"comparator_chain");
            for (int i=0;i<stages.get();i++) rows.add(new Stage());
        }

        private int parse(String s) {
            if (!s.matches("[0-9]{1,10}")) return -1;
            try { return Integer.parseInt(s); }
            catch (NumberFormatException e) { return -1; }
        }

        private void update() {
            result=parse(rear);
            for (Stage stage:rows) {
                int l=parse(stage.left),r=parse(stage.right);
                result=result<0 || l<0 || r<0 ? -1 : SignalAnalysis.calculate(result,l,r,stage.subtract);
                stage.result=result;
            }
            copy.active=result>=0;
        }

        @Override protected void init() {
            layout(410,180);
            int w=(span-100)/3;
            button(span-56,2,56,Text.translatable("mc.gui.back"),this::close);
            button(span-116,2,56,Text.translatable("mc.gui.reset"),()->client.setScreen(createScreen(parent)));
            setInitialFocus(field(54,23,span-199,12,rear,Text.literal("A"),s->{rear=s;update();}));
            button(span-140,23,68,t("stage_add"),()->{
                rows.add(new Stage());page=(rows.size()-1)/4;clearAndInit();
            }).active=rows.size()<32;
            button(span-68,23,68,t("stage_drop"),()->{
                rows.remove(rows.size()-1);page=Math.min(page,(rows.size()-1)/4);clearAndInit();
            }).active=rows.size()>1;
            for (int i=page*4;i<Math.min(rows.size(),page*4+4);i++) {
                Stage stage=rows.get(i);
                int y=56+(i%4)*21;
                button(18,y,70,Text.translatable(stage.subtract?"mc.cmp.subtract":"mc.cmp.compare"),
                        ()->{stage.subtract=!stage.subtract;clearAndInit();});
                field(91,y,w,12,stage.left,Text.literal("L"),s->{stage.left=s;update();});
                field(94+w,y,w,12,stage.right,Text.literal("R"),s->{stage.right=s;update();});
            }
            button(0,155,22,Text.literal("<"),()->{page--;clearAndInit();}).active=page>0;
            button(65,155,22,Text.literal(">"),()->{page++;clearAndInit();}).active=(page+1)*4<rows.size();
            copy=button(span-54,155,54,t("copy"),()->client.keyboard.setClipboard(""+result));
            update();
        }

        @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
            super.renderBackground(ctx,x,y,delta);
            int w=(span-100)/3;
            line(ctx,0,27,52,t("chain_in").getString(),DIM);
            line(ctx,18,44,70,t("chain_mode").getString(),DIM);
            line(ctx,91,44,w,"L",DIM);
            line(ctx,94+w,44,w,"R",DIM);
            line(ctx,98+2*w,44,w,"OUT",GOLD);
            for (int i=page*4;i<Math.min(rows.size(),page*4+4);i++) {
                int at=60+(i%4)*21, n=rows.get(i).result;
                line(ctx,0,at,18,""+(i+1),DIM);
                line(ctx,98+2*w,at,w,n<0?"?":""+n,n<0?RED:WHITE);
            }
            line(ctx,0,141,span,t("chain_note").getString(),DIM);
            line(ctx,28,159,36,(page+1)+"/"+((rows.size()+3)/4),DIM);
            line(ctx,94,159,span-151,result<0?t("bad_chain").getString():t("over_level",result).getString(),result<0?RED:GOLD);
        }
    }
}
