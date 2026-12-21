package tw.yuyue.modularcircuit.calculator;

import java.util.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.gui.CompactScreen;

public final class SignalEncoder implements ScreenProvider {
    private final ComparatorChain chain;
    public SignalEncoder() { this(new ComparatorChain()); }
    public SignalEncoder(ComparatorChain chain) { this.chain=chain; }

    Screen fromSignal(Screen parent,int power) {
        var editor=new EncoderScreen(parent);
        // A narrow preset must not truncate an extended signal or allocate a huge one-hot string.
        if (editor.bitCount!=0 && power>=(1L<<editor.bitCount)) {
            editor.widthText="0";
            editor.bitCount=0;
        }
        editor.input=SignalCode.encode(editor.mode,power,editor.bitCount);
        return editor;
    }

    private static final List<String> MODES=List.of("dec","bin","hex","bcd","gray","hot","lanes");
    private final Setting<String> source=Setting.choice("source","dec",MODES.toArray(String[]::new));
    private final Setting<Boolean> groups=Setting.bool("groups",true);
    private final Setting<Integer> bits=Setting.integer("bits",0,0,31);
    public String id() { return "signal_encoder"; }
    public String category() { return "tools"; }
    public List<Setting<?>> settings() { return List.of(source,groups,bits); }
    public Screen createScreen(Screen parent) { return new EncoderScreen(parent); }

    private final class EncoderScreen extends CompactScreen {
        private String widthText=""+bits.get(), mode=source.get(), input=SignalCode.encode(mode,0,bits.get());
        private int bitCount=bits.get();
        private final String[] words=new String[MODES.size()];
        private int level;
        private ButtonWidget send;
        private final List<ButtonWidget> copies=new ArrayList<>();
        EncoderScreen(Screen parent) { super(parent,"signal_encoder"); }

        private Text label(String key) { return Text.translatable("mc.feature.signal_encoder.source."+key); }
        private void select(String key,int value) {
            mode=key;
            if (bitCount<0) { widthText="0";bitCount=0; }
            input=SignalCode.encode(key,Math.max(0,value),bitCount);
            clearAndInit();
        }
        private void update(String value) {
            input=value;
            bitCount=widthText.matches("[0-9]{1,2}")?Integer.parseInt(widthText):-1;
            if (bitCount>31) bitCount=-1;
            level=SignalCode.decode(mode,input,bitCount);
            send.active=level>=0;
            for (int i=0;i<copies.size();i++) {
                String key=MODES.get(i);
                String raw=level<0?"":SignalCode.encode(key,level,bitCount);
                var button=copies.get(i);
                button.active=level>=0;
                button.setTooltip(level<0?null:net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal(raw)));
                if (groups.get() && !key.equals("lanes") && !key.equals("dec") && !raw.startsWith("@"))
                    raw=raw.replaceAll("(.)(?=(.{4})+$)","$1 ");
                words[i]=raw;
            }
        }
        @Override protected void init() {
            layout(400,180);
            copies.clear();
            send=button(span-202,2,83,t("to_chain"),()->client.setScreen(chain.fromSignal(this,level)));
            button(span-56,2,56,Text.translatable("mc.gui.back"),this::close);
            button(span-116,2,56,Text.translatable("mc.gui.reset"),()->client.setScreen(createScreen(parent)));
            setInitialFocus(field(75,23,span-166,180,input,label(mode),this::update));
            field(span-89,23,32,3,widthText,Text.literal("0"),s->{widthText=s;update(input);});
            button(span-55,23,55,Text.literal("bit >"),()->{
                int[] presets={0,4,8,10,12,16,31};
                int next=0;
                for (int b:presets) if (b>bitCount) {next=b;break;}
                widthText=""+next;
                clearAndInit();
            }).setTooltip(net.minecraft.client.gui.tooltip.Tooltip.of(t("width_hint")));
            for (int i=0;i<MODES.size();i++) {
                String key=MODES.get(i);
                int y=42+i*17;
                button(0,y,71,label(key),()->select(key,level)).active=!mode.equals(key);
                copies.add(button(span-48,y,48,t("copy"),()->client.keyboard.setClipboard(SignalCode.encode(key,level,bitCount))));
            }
            for (int i=0;i<16;i++) {
                int n=i, x=i*span/16;
                button(x,161,(i+1)*span/16-x-1,Text.literal(""+i),()->select(mode,n));
            }
            update(input);
        }

        @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
            super.renderBackground(ctx,x,y,delta);
            line(ctx,2,27,70,label(mode).getString(),GOLD);
            if (level<0) { line(ctx,77,50,span-129,t("bad_extended").getString(),RED);return; }
            for (int i=0;i<MODES.size();i++) {
                String key=MODES.get(i), word=words[i];
                if (key.equals("hot") && textRenderer.getWidth(word)>span-129) word="@"+level;
                line(ctx,77,46+i*17,span-129,word,mode.equals(key)?GOLD:WHITE);
            }
            if (level<16) ctx.fill(left+level*span/16,top+160,left+(level+1)*span/16-1,top+161,0xffffce71);
        }
    }
}
