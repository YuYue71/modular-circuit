package tw.yuyue.modularcircuit.calculator;

import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.screen.*;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.FeatureManager;
import tw.yuyue.modularcircuit.gui.CompactScreen;

public final class ContainerCalculator implements ScreenProvider {
    private final SignalEncoder encoder;
    public ContainerCalculator() { this(new SignalEncoder()); }
    public ContainerCalculator(SignalEncoder encoder) { this.encoder=encoder; }

    Screen encode(Screen parent,int power) { return encoder.fromSignal(parent,power); }

    static final List<String> TYPES = List.of("chest","double","hopper","dropper","pot","furnace","custom");
    static final int[] SLOTS = {27,54,5,9,1,3};
    private static final int[] CAPS = {64,16,1};
    private final Setting<Boolean> extended=Setting.bool("extended",false);
    private final Setting<Boolean> preview=Setting.bool("preview",false);
    private final Setting<String> kind = Setting.choice("kind","chest",TYPES.toArray(String[]::new));
    private final Setting<String> stack = Setting.choice("stack","64","64","16","1");
    public String id() { return "container_calculator"; }
    public String category() { return "tools"; }
    public List<Setting<?>> settings() { return List.of(kind,stack,extended,preview); }

    private static BooleanSupplier showPreview = () -> false;

    public static void registerPreview(FeatureManager manager) {
        for (Feature feature : manager.features()) {
            if (feature instanceof ContainerCalculator calculator) {
                showPreview = () -> manager.master() && calculator.preview.get();
                return;
            }
        }
    }

    public static boolean previewEnabled() { return showPreview.getAsBoolean(); }

    // A screen can represent a virtual container. Report the visible inventory's equivalent
    // strength only, never infer a world block or count the player's slots or cursor stack.
    public static int previewPower(ScreenHandler handler) {
        int size;
        if (handler instanceof GenericContainerScreenHandler chest) {
            if (chest.getRows()!=3 && chest.getRows()!=6) return -1;
            size=chest.getRows()*9;
        } else if (handler instanceof Generic3x3ContainerScreenHandler) size=9;
        else if (handler instanceof HopperScreenHandler || handler instanceof BrewingStandScreenHandler) size=5;
        else if (handler instanceof AbstractFurnaceScreenHandler) size=3;
        else if (handler instanceof ShulkerBoxScreenHandler) size=27;
        else return -1;
        if (handler.slots.size()<size) return -1;
        var inventory=handler.getSlot(0).inventory;
        if (inventory.size()!=size) return -1;
        for (int i=0;i<size;i++) {
            var slot=handler.getSlot(i);
            if (slot.inventory!=inventory || slot.getIndex()!=i) return -1;
        }
        return ScreenHandler.calculateComparatorOutput(inventory);
    }
    public Screen createScreen(Screen parent) { return extended.get()?new OverstackScreen(parent,this,TYPES.indexOf(kind.get()),stack.get()):normal(parent); }

    Screen normal(Screen parent) { return new ContainerScreen(parent); }

    // Use units of 1/64 of a slot. All three stack fractions are exact in float.
    static int signal(int slots, int units) {
        return MathHelper.lerpPositive(units/(64f*slots),0,15);
    }

    /**
     * For the block data editor's signal helper: the fewest items of one kind (stacking to maxCount: 64, 16 or 1)
     * that make a comparator read `target` from a container whose inventory has `slots` slots, when they may fill
     * at most `room` of them (one half of a double chest fills 27 of its 54). 0 for target 0; -1 when the room
     * cannot reach the target. Uses signal(), the same float sum as ScreenHandler.calculateComparatorOutput.
     */
    public static int itemsFor(int slots, int target, int maxCount, int room) {
        if (target <= 0) return 0;
        int weight = 64 / Math.max(1, maxCount);
        for (int n = 1; n <= room * maxCount; n++) {
            int level = signal(slots, n * weight);
            if (level == target) return n;
            if (level > target) return -1;
        }
        return -1;
    }

    /** The comparator level of `units` 64ths of a slot in a container of `slots` slots, for the editor's preview. */
    public static int levelOf(int slots, int units) { return slots <= 0 ? 0 : signal(slots, units); }

    record Result(int used, int power, int min, int max) {}
    static Result calculate(int slots, int[] counts, int index, int target) {
        int used=0, fixed=0, units=0;
        for (int i=0;i<3;i++) {
            int size=CAPS[i], n=counts[i];
            used+=(n+size-1)/size;
            units+=n*(64/size);
            if (i!=index) fixed+=(n+size-1)/size;
        }
        int size=CAPS[index], step=64/size, base=units-counts[index]*step;
        int min=-1, max=-1;
        for (int n=0;n<=(slots-fixed)*size;n++) {
            int level=signal(slots,base+n*step);
            if (level>target) break;
            if (level==target) {
                if (min<0) min=n;
                max=n;
            }
        }
        return new Result(used,used>slots ? -1 : signal(slots,units),min,max);
    }

    private final class ContainerScreen extends CompactScreen {
        private final String[] counts={"0","0","0"};
        private int type=TYPES.indexOf(kind.get()), index=stack.choices().indexOf(stack.get()), target=1;
        private String custom="27";
        private int slots;
        private Result result;
        private ButtonWidget apply, copy, send;
        ContainerScreen(Screen parent) { super(parent,"container_calculator"); }

        @Override protected void init() {
            layout(400,180);
            button(span-56,2,56,Text.translatable("mc.gui.back"),this::close);
            button(span-174,2,54,t("over_mode"),()->client.setScreen(new OverstackScreen(parent,ContainerCalculator.this,type,""+CAPS[index])));
            button(span-116,2,56,Text.translatable("mc.gui.reset"),()->client.setScreen(normal(parent)));
            button(0,23,span-106,Text.translatable("mc.feature.container_calculator.kind."+TYPES.get(type)),
                    ()->{type=(type+1)%TYPES.size();clearAndInit();});
            if (type==SLOTS.length) field(span-44,23,44,6,custom,t("slots"),s->{custom=s;update();});
            for (int i=0;i<3;i++) {
                int k=i, x=i*span/3;
                var input=field(x,56,(i+1)*span/3-x-3,9,counts[i],Text.literal("0"),s->{counts[k]=s;update();});
                if (i==index) setInitialFocus(input);
            }
            button(64,103,20,Text.literal("-"),()->{target=(target+15)%16;clearAndInit();});
            button(113,103,20,Text.literal("+"),()->{target=(target+1)%16;clearAndInit();});
            button(139,103,span-139,t("vary",CAPS[index]),()->{index=(index+1)%3;clearAndInit();});
            apply=button(0,154,span-150,t("apply_min"),()->{counts[index]=""+result.min;clearAndInit();});
            send=button(span-147,154,91,t("to_encoder"),()->client.setScreen(encode(this,result.power)));
            copy=button(span-53,154,53,t("copy"),()->client.keyboard.setClipboard(
                    t("target").getString()+" "+target+" / "+t("vary",CAPS[index]).getString()+" / "+range()));
            update();
        }

        private int parse(String value) {
            if (!value.matches("[0-9]{1,6}")) throw new IllegalArgumentException();
            return Integer.parseInt(value);
        }

        private void update() {
            result=null;
            try {
                slots=type<SLOTS.length ? SLOTS[type] : parse(custom);
                if (slots>=1 && slots<=999) {
                    int[] values=Arrays.stream(counts).mapToInt(s->s.isEmpty()?0:parse(s)).toArray();
                    result=calculate(slots,values,index,target);
                }
            } catch (IllegalArgumentException ignored) { }
            send.active=result!=null && result.power>=0;
            apply.active=copy.active=result!=null && result.min>=0;
        }

        private String range() {
            if (result.min<0) return t("unreachable").getString();
            int size=CAPS[index];
            return t("item_range",result.min,result.max).getString()+"    ("+result.min/size+" x "+size+" + "+result.min%size+")";
        }

        @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
            super.renderBackground(ctx,x,y,delta);
            line(ctx,span-100,27,55,t("slots").getString(),DIM);
            if (type<SLOTS.length) line(ctx,span-40,27,40,""+slots,WHITE);
            for (int i=0;i<3;i++) line(ctx,i*span/3,44,span/3-2,t("stack_count",CAPS[i]).getString(),i==index?GOLD:DIM);
            line(ctx,0,107,62,t("target").getString(),DIM);
            line(ctx,90,107,22,""+target,GOLD);
            if (result==null) { line(ctx,0,80,span,t("bad_counts").getString(),RED);return; }
            line(ctx,0,79,span/2,t("used_slots",result.used,slots).getString(),DIM);
            boolean fits=result.power>=0;
            line(ctx,span/2,79,span/2,fits?t("level_out",result.power).getString():t("overfull").getString(),fits?GOLD:RED);
            for (int i=0;i<15;i++) ctx.fill(left+i*span/15,top+93,left+(i+1)*span/15-2,top+97,
                    i<result.power?0xffff6253:0xff35485b);
            line(ctx,0,131,span,range(),apply.active?WHITE:RED);
        }
    }
}
