package tw.yuyue.modularcircuit.calculator;

import java.util.Locale;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import tw.yuyue.modularcircuit.gui.CompactScreen;

final class OverstackScreen extends CompactScreen {
    private final ContainerCalculator owner;
    private int type;
    private final String[] values;
    private static final String[] LABELS={"normal_cap","actual_cap","total_items","target"};
    private int slots, cap, limit, count, target, min, max;
    private boolean valid;
    private ButtonWidget apply, copy, send;

    OverstackScreen(Screen parent,ContainerCalculator owner,int type,String normal) {
        super(parent,"container_calculator");
        this.owner=owner;
        this.type=type;
        values=new String[]{normal,"64","0","29","27"};
    }

    // Pack identical items from the first slot. Preserve vanilla float accumulation order.
    static float fill(int slots,int cap,int limit,int count) {
        float sum=0;
        for (int remaining=count;remaining>0;remaining-=limit)
            sum+=Math.min(remaining,limit)/(float)cap;
        return sum/slots;
    }

    static int output(int slots,int cap,int limit,int count) {
        return MathHelper.lerpPositive(fill(slots,cap,limit,count),0,15);
    }

    static int lower(int slots,int cap,int limit,int target) {
        int lo=0,hi=slots*limit+1;
        while (lo<hi) {
            int mid=(lo+hi)/2;
            if (output(slots,cap,limit,mid)<target) lo=mid+1;
            else hi=mid;
        }
        return lo;
    }

    @Override protected void init() {
        layout(410,180);
        button(span-174,2,54,t("plain_mode"),()->client.setScreen(owner.normal(parent)));
        button(span-116,2,56,Text.translatable("mc.gui.reset"),()->client.setScreen(new OverstackScreen(parent,owner,type,"1")));
        button(span-56,2,56,Text.translatable("mc.gui.back"),this::close);
        button(0,23,span-106,Text.translatable("mc.feature.container_calculator.kind."+ContainerCalculator.TYPES.get(type)),
                ()->{type=(type+1)%ContainerCalculator.TYPES.size();clearAndInit();});
        for (int i=0;i<4;i++) {
            int k=i,x=i*span/4;
            var f=field(x,57,(i+1)*span/4-x-3,10,values[i],t(LABELS[i]),s->{values[k]=s;update();});
            if (i==2) setInitialFocus(f);
        }
        if (type==ContainerCalculator.SLOTS.length)
            field(span-44,23,44,6,values[4],t("slots"),s->{values[4]=s;update();});
        apply=button(0,155,span-150,t("apply_min"),()->{values[2]=""+min;clearAndInit();});
        send=button(span-147,155,91,t("to_encoder"),
                ()->client.setScreen(owner.encode(this,output(slots,cap,limit,count))));
        copy=button(span-53,155,53,t("copy"),()->client.keyboard.setClipboard(
                slots+" / "+cap+" / "+limit+" -> "+target+" : "+plan()));
        update();
    }

    private int number(int index,int low,int high) {
        if (!values[index].matches("[0-9]+")) throw new IllegalArgumentException();
        int n=Integer.parseInt(values[index]);
        if (n<low || n>high) throw new IllegalArgumentException();
        return n;
    }

    private void update() {
        valid=false;
        try {
            slots=type<ContainerCalculator.SLOTS.length?ContainerCalculator.SLOTS[type]:number(4,1,999);
            cap=number(0,1,64);
            limit=number(1,1,127);
            count=number(2,0,Integer.MAX_VALUE);
            target=number(3,0,Integer.MAX_VALUE-1);
            min=lower(slots,cap,limit,target);
            max=lower(slots,cap,limit,target+1)-1;
            valid=true;
        } catch (IllegalArgumentException ignored) { }
        send.active=valid && count<=slots*limit;
        apply.active=copy.active=valid && min<=max;
    }

    private String plan() {
        return t("item_range",min,max).getString()+"   ("+min/limit+" x "+limit+" + "+min%limit+")";
    }

    @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
        super.renderBackground(ctx,x,y,delta);
        line(ctx,span-100,27,55,t("slots").getString(),DIM);
        if (type<ContainerCalculator.SLOTS.length) line(ctx,span-40,27,40,""+slots,WHITE);
        for (int i=0;i<4;i++) line(ctx,i*span/4,45,span/4-2,t(LABELS[i]).getString(),i==3?GOLD:DIM);
        line(ctx,0,81,span,t("cap_hint").getString(),DIM);
        if (!valid) { line(ctx,0,102,span,t("invalid_over").getString(),RED);return; }
        if (count>slots*limit) line(ctx,0,99,span,t("overfull").getString(),RED);
        else {
            float ratio=fill(slots,cap,limit,count);
            line(ctx,0,99,span,t("over_level",output(slots,cap,limit,count)).getString()+"    "+
                    String.format(Locale.ROOT,"%.2f%%",100*ratio)+"    "+
                    t("used_slots",(count+limit-1)/limit,slots).getString(),GOLD);
        }
        line(ctx,0,119,span,t("reverse_level",target,output(slots,cap,limit,slots*limit)).getString(),DIM);
        line(ctx,0,136,span,min<=max?plan():t("no_plan").getString(),min<=max?WHITE:RED);
    }
}
