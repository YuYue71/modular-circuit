package tw.yuyue.modularcircuit.calculator;

import java.math.BigDecimal;
import java.util.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.gui.CompactScreen;

public final class GeneralCalculator implements ScreenProvider {
    private final Setting<String> radix = Setting.choice("radix","dec","dec","hex","bin");
    private final Setting<Integer> limit = Setting.integer("history",20,0,100);
    private final List<String> history = new ArrayList<>();
    public String id() { return "general_calculator"; }
    public String category() { return "tools"; }
    public List<Setting<?>> settings() { return List.of(radix,limit); }
    public Screen createScreen(Screen parent) {
        trim();
        return new Calculator(parent);
    }
    private void trim() { while (history.size()>limit.get()) history.remove(history.size()-1); }

    private final class Calculator extends CompactScreen {
        private String expression = "";
        private String base = radix.get();
        private TextFieldWidget input;
        private BigDecimal answer;
        private int at = -1;
        private boolean error;

        Calculator(Screen parent) { super(parent,"general_calculator"); }

        @Override protected void init() {
            layout(390,180);
            int step=span/8;
            button(span-64,2,64,Text.translatable("mc.gui.back"),this::close);
            input=field(0,23,span,256,expression,t("expression"),s -> {
                expression=s; answer=null; error=false; at=-1;
            });
            setInitialFocus(input);
            button(span-54,44,54,t("copy"),()->{
                if (answer!=null) client.keyboard.setClipboard(result());
            });
            String[] keys={"7","8","9","/","(",")","<<",">>","4","5","6","*","&","|","^","~",
                           "1","2","3","-","0x","0b","%","C","0",".","=","+","DEC","HEX","BIN","<-"};
            for (int i=0;i<keys.length;i++) {
                String token=keys[i];
                button(i%8*step,65+i/8*19,step-2,Text.literal(token),()->key(token));
            }
            button(0,143,29,Text.literal("<"),()->recall(1));
            button(31,143,29,Text.literal(">"),()->recall(-1));
            button(span-72,143,72,t("clear_history"),()->{history.clear(); at=-1;});
        }

        private void recall(int change) {
            if (history.isEmpty()) return;
            int next = Math.max(0,Math.min(history.size()-1,at+change));
            input.setText(history.get(next));
            at=next;
            evaluate(false);
        }

        private void key(String token) {
            switch (token) {
                case "DEC","HEX","BIN" -> { base=token.toLowerCase(Locale.ROOT); if (!expression.isBlank()) evaluate(false); }
                case "C" -> { input.setText(""); at=-1; }
                case "<-" -> input.eraseCharacters(-1);
                case "=" -> evaluate(true);
                default -> input.write(token);
            }
            setFocused(input);
        }

        private void evaluate(boolean record) {
            try {
                answer=GeneralExpression.evaluate(expression);
                error=false;
                if (record && limit.get()>0) {
                    history.remove(expression); history.add(0,expression); trim(); at=0;
                }
            } catch (IllegalArgumentException | ArithmeticException invalid) { answer=null; error=true; }
        }

        private String result() {
            if (answer==null) return error ? t("invalid").getString() : "";
            if (base.equals("dec") || answer.stripTrailingZeros().scale()>0)
                return answer.stripTrailingZeros().toPlainString();
            return (answer.signum()<0?"-":"")+(base.equals("hex")?"0x":"0b")
                    +answer.abs().toBigIntegerExact().toString(base.equals("hex")?16:2).toUpperCase(Locale.ROOT);
        }

        @Override public boolean keyPressed(int code,int scan,int mods) {
            if (code==GLFW.GLFW_KEY_ENTER || code==GLFW.GLFW_KEY_KP_ENTER) { key("="); return true; }
            if (code==GLFW.GLFW_KEY_UP || code==GLFW.GLFW_KEY_DOWN) { recall(code==GLFW.GLFW_KEY_UP?1:-1); return true; }
            return super.keyPressed(code,scan,mods);
        }

        @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
            super.renderBackground(ctx,x,y,delta);
            String shown = answer!=null && answer.stripTrailingZeros().scale()>0 ? "DEC" : base.toUpperCase(Locale.ROOT);
            line(ctx,0,48,span-58,shown+"  =  "+result(),error?RED:GOLD);
            line(ctx,67,147,span-145,t("history",at+1,history.size()).getString(),DIM);
            line(ctx,0,165,span,t("operators").getString(),DIM);
        }
    }
}
