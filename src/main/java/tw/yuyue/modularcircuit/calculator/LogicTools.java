package tw.yuyue.modularcircuit.calculator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.api.FeatureRegistrar;
import tw.yuyue.modularcircuit.api.ScreenProvider;
import tw.yuyue.modularcircuit.api.Setting;
import tw.yuyue.modularcircuit.gui.CompactScreen;

public final class LogicTools {
    private LogicTools() {}

    public static void register(FeatureRegistrar r) {
        var hub=new Hub(r instanceof tw.yuyue.modularcircuit.core.FeatureManager manager
                ? manager::changed : () -> {});
        r.register(hub);
        r.register(hub.table);
        r.register(hub.map);
    }

    private static final class Hub implements ScreenProvider {
        private final Tool table=new Tool(this,false), map=new Tool(this,true);
        private final Setting<Boolean> lastMap=Setting.bool("map",false);
        private final Runnable changed;
        Hub(Runnable changed) { this.changed=changed; }
        public String id() { return "logic_tools"; }
        public String category() { return "tools"; }
        public List<Setting<?>> settings() { return List.of(lastMap); }
        public Screen createScreen(Screen parent) { return view(lastMap.get()).createScreen(parent); }
        Tool view(boolean showMap) { return showMap?map:table; }
        void remember(boolean showMap) {
            if (lastMap.get()==showMap) return;
            lastMap.parse(Boolean.toString(showMap));
            changed.run();
        }
    }

    // Keep both legacy IDs as direct shortcuts with independent input counts.
    private static final class Tool implements ScreenProvider {
        private final Hub hub;
        private final boolean map;
        private final Setting<String> inputs=Setting.choice("inputs","4","2","3","4");
        Tool(Hub hub,boolean map) { this.hub=hub; this.map=map; }
        public String parentId() { return "logic_tools"; }
        public boolean listed() { return false; }
        public String id() { return map?"karnaugh_map":"truth_table"; }
        public String category() { return "tools"; }
        public List<Setting<?>> settings() { return List.of(inputs); }
        public Screen createScreen(Screen parent) { return new Editor(parent,this); }
    }

    private static final class Editor extends CompactScreen {
        private final Tool tool;
        private final List<Integer> groups=new ArrayList<>();
        private String formula="", minimum="0", error="";
        private int n, ones, dc, selected, focus=-1;
        private boolean map, grouping, pending;
        private List<Integer> optimum=List.of();

        Editor(Screen parent,Tool tool) {
            super(parent,tool.hub.id());
            tool.hub.remember(tool.map);
            this.tool=tool;
            n=Integer.parseInt(tool.inputs.get());
            map=tool.map;
        }

        private void resetGroups() {
            groups.clear();
            selected=0;
            focus=-1;
            grouping=false;
            error="";
        }

        private void recalculate() {
            resetGroups();
            optimum=BooleanTable.minimize(n,ones,dc);
            minimum=BooleanTable.expression(n,optimum);
            pending=false;
            clearAndInit();
        }

        private void apply() {
            try {
                int count=n;
                for (char c:formula.toUpperCase(Locale.ROOT).toCharArray())
                    if (c>='A' && c<='D') count=Math.max(count,c-'A'+1);
                int truth=BooleanTable.evaluate(formula,count);
                n=count;
                ones=truth;
                dc=0;
                recalculate();
            } catch (IllegalArgumentException e) {
                pending=true;
                error="logic_invalid";
            }
        }

        private void click(int index) {
            int bit=1<<index;
            if (pending) { error="logic_pending";return; }
            if (grouping) {
                selected^=bit;
                error="";
                clearAndInit();
                return;
            }
            if ((ones&bit)!=0) { ones^=bit;dc|=bit; }
            else if ((dc&bit)!=0) dc^=bit;
            else ones|=bit;
            formula="";
            recalculate();
        }

        private void addGroup() {
            if (!BooleanTable.validGroup(n,selected,ones,dc) || groups.contains(selected)) {
                error="logic_bad_group";
                return;
            }
            groups.add(selected);
            focus=groups.size()-1;
            selected=0;
            error="";
            clearAndInit();
        }

        private static String bits(int x,int width) {
            String value=Integer.toBinaryString(x);
            return "0".repeat(width-value.length())+value;
        }
        private static int gray(int x) { return x^(x>>1); }

        private void cell(int x,int y,int w,int index) {
            int bit=1<<index;
            String value=(ones&bit)!=0?"1":(dc&bit)!=0?"X":"0";
            int marked=selected!=0?selected:focus<0?0:groups.get(focus);
            Formatting color=(marked&bit)!=0?Formatting.GOLD:(ones&bit)!=0?Formatting.GREEN:
                    (dc&bit)!=0?Formatting.AQUA:Formatting.WHITE;
            String label=map?value:bits(index,n)+" "+value;
            button(x,y,w,Text.literal(label).formatted(color),()->click(index))
                    .setTooltip(Tooltip.of(Text.literal("m"+index+"  "+bits(index,n)+" = "+value)));
        }

        @Override protected void init() {
            layout(410,180);
            button(span-159,2,46,Text.literal("A-"+(char)('A'+n-1)),()->{
                n=n==4?2:n+1;
                formula="";ones=dc=0;recalculate();
            }).setTooltip(Tooltip.of(t("logic_count")));
            button(span-110,2,54,Text.translatable("mc.gui.reset"),()->client.setScreen(tool.hub.view(map).createScreen(parent)));
            button(span-53,2,53,Text.translatable("mc.gui.back"),this::close);
            var input=field(0,23,span-110,256,formula,Text.literal("A&B | A&!B"),s->{
                formula=s;
                pending=!s.isBlank();
                error="";
            });
            input.setTooltip(Tooltip.of(t("logic_syntax")));
            button(span-107,23,51,t("logic_apply"),this::apply);
            button(span-53,23,53,t("copy"),()->{
                if (!pending) client.keyboard.setClipboard(minimum);
                else error="logic_pending";
            });
            int x=span-100;
            int cols=map?1<<((n+1)/2):1<<(n-2);
            int rows=map?1<<(n/2):4;
            int start=map?36:0;
            int width=Math.min((x-start-3)/cols,map?52:72);
            for (int r=0;r<rows;r++) for (int c=0;c<cols;c++) {
                int index=map?gray(r)*cols+gray(c):c*4+r;
                cell(start+c*width,74+r*20,width-2,index);
            }
            button(x,57,100,t(map?"logic_show_table":"logic_show_map"),()->{
                map=!map;tool.hub.remember(map);grouping=false;selected=0;error="";clearAndInit();
            });
            button(x,77,100,t(grouping?"logic_edit":"logic_select"),()->{
                grouping=!grouping;selected=0;focus=-1;error="";clearAndInit();
            });
            button(x,97,49,t("logic_add"),this::addGroup).active=grouping && selected!=0;
            button(x+51,97,49,t("logic_clear"),()->{resetGroups();clearAndInit();});
            button(x,117,100,t("logic_auto"),()->{
                if (pending) {error="logic_pending";return;}
                resetGroups();groups.addAll(optimum);if (!groups.isEmpty()) focus=0;clearAndInit();
            });
            button(x,137,100,t("logic_next",focus+1,groups.size()),()->{
                selected=0;focus=(focus+1)%groups.size();error="";clearAndInit();
            }).active=!groups.isEmpty();
        }

        @Override public boolean keyPressed(int key,int scan,int mods) {
            if ((key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER)
                    && getFocused() instanceof net.minecraft.client.gui.widget.TextFieldWidget) {
                apply();
                return true;
            }
            return super.keyPressed(key,scan,mods);
        }

        @Override public void renderBackground(DrawContext ctx,int mx,int my,float delta) {
            super.renderBackground(ctx,mx,my,delta);
            line(ctx,0,44,span,pending?t("logic_pending").getString():"F = "+minimum,GOLD);
            if (!pending && my>=top+41 && my<top+56) setTooltip(Text.literal("F = "+minimum));
            int cols=map?1<<((n+1)/2):1<<(n-2), start=map?36:0;
            int w=Math.min((span-103-start)/cols,map?52:72);
            String vars="ABCD".substring(0,n);
            if (map) {
                line(ctx,0,60,36,vars.substring(0,n/2)+"/"+vars.substring(n/2),GOLD);
                for (int r=0;r<(1<<(n/2));r++) line(ctx,4,78+r*20,28,bits(gray(r),n/2),DIM);
            }
            for (int c=0;c<cols;c++) {
                String label=map?bits(gray(c),(n+1)/2):vars+" F";
                line(ctx,start+c*w+(w-textRenderer.getWidth(label))/2,60,w,label,DIM);
            }
            if (!error.isEmpty()) { line(ctx,0,162,span,t(error).getString(),RED);return; }
            if (groups.isEmpty() || selected!=0) {
                line(ctx,0,162,span,t(grouping?"logic_guide":"logic_cycle").getString(),DIM);
            } else {
                int covered=0;
                for (int cells:groups) covered|=cells;
                boolean complete=(covered&ones)==ones;
                String value=t(complete?"logic_done":"logic_incomplete").getString()+"  "+
                    (focus<0?"":"["+BooleanTable.term(n,groups.get(focus))+"]  ")+BooleanTable.expression(n,groups);
                line(ctx,0,162,span,value,complete?0x85eeab:GOLD);
                if (my>=top+158 && my<top+177) setTooltip(Text.literal(value));
            }
        }
    }
}
