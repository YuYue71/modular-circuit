package tw.yuyue.modularcircuit.calculator;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import java.math.BigInteger;
import java.util.*;

public class PriorityCalculatorScreen extends Screen implements tw.yuyue.modularcircuit.gui.theme.Themed {
    private static final int MAX_ROWS = 100_000, COPY_ALL_LIMIT = 2_000;
    private TextFieldWidget input;
    private List<List<String>> rows = List.of();
    private List<String> tokens = List.of();
    private int selected = -1, scroll = 0, visualScroll = 0;
    private final Screen parent;
    private final String initialInput;
    private final boolean reverse;
    private Text status = tr("model");
    private String separator = "";

    private static Text tr(String key, Object... args) {
        return Text.translatable("modular_circuit.calc." + key, args);
    }
    private int listTop, listBottom, listLeft, listRight, visualTop, visualBottom, visualLeft, visualRight;

    public PriorityCalculatorScreen(Screen parent, String initialInput, boolean reverse) {
        super(tr("title"));
        this.parent = parent;
        this.initialInput = initialInput;
        this.reverse = reverse;
    }

    @Override public void close() {
        client.setScreen(parent);
    }

    @Override protected void init() {
        String current = input == null ? initialInput : input.getText();
        int span = width - 32;
        int step = (span + 4) / 4;
        input = new TextFieldWidget(textRenderer, 16, 38, span - 92, 20, tr("input"));
        input.setMaxLength(512);
        input.setPlaceholder(tr("hint"));
        input.setText(current);
        addDrawableChild(input);
        addDrawableChild(ButtonWidget.builder(tr("generate"), b -> generate()).dimensions(width-104,38,88,20).build());
        addDrawableChild(ButtonWidget.builder(tr("copy"), b -> copySelected()).dimensions(16,height-30,step-4,20).build());
        addDrawableChild(ButtonWidget.builder(tr("all"), b -> copyAll()).dimensions(16+step,height-30,step-4,20).build());
        addDrawableChild(ButtonWidget.builder(tr("clear"), b -> clear()).dimensions(16+step*2,height-30,step-4,20).build());
        addDrawableChild(ButtonWidget.builder(Text.translatable("gui.back"), b -> close()).dimensions(16+step*3,height-30,step-4,20).build());
    }

    private void generate() {
        try {
            List<String> parsed = PermutationGenerator.parse(input.getText());
            BigInteger count = PermutationGenerator.factorial(parsed.size());
            if (count.compareTo(BigInteger.valueOf(MAX_ROWS)) > 0) { status = tr("limit"); rows = List.of(); selected=-1; tokens=parsed; visualScroll=0; return; }
            tokens = parsed; rows = PermutationGenerator.generate(parsed); selected = rows.isEmpty() ? -1 : 0; scroll=0; visualScroll=0;
            status = tr("count", tokens.size(), count.toString());
            separator = input.getText().contains(",") ? ", " : "";
        } catch (IllegalArgumentException ex) { rows=List.of(); selected=-1; status=tr(ex.getMessage()); }
    }
    private void clear() { input.setText(""); rows=List.of(); tokens=List.of(); selected=-1; scroll=0; visualScroll=0; status=tr("model"); }
    private String formatRow(List<String> row) { return String.join(separator, row); }
    private void copySelected() { if (selected>=0 && selected<rows.size()) client.keyboard.setClipboard(formatRow(rows.get(selected))); }
    private void copyAll() {
        if (rows.isEmpty()) { status=tr("none"); return; }
        if (rows.size()>COPY_ALL_LIMIT) { status=tr("many"); return; }
        StringJoiner joiner=new StringJoiner(System.lineSeparator()); rows.forEach(row -> joiner.add(formatRow(row))); client.keyboard.setClipboard(joiner.toString()); status=tr("copied", rows.size());
    }
    @Override public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        tw.yuyue.modularcircuit.gui.theme.Theme.backdrop(context, width, height, delta);
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context,mouseX,mouseY,delta);
        context.drawCenteredTextWithShadow(textRenderer,title,width/2,12,0xFFFFFF);
        context.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(status.getString(),width-32),16,66,0xFFFF55);
        int x=16, rowH=12, outerGap=10;
        listLeft=x;
        int listWidth=Math.max(96,Math.min(290,(width-52)*36/100));
        listRight=listLeft+listWidth;
        visualLeft=listRight+outerGap;
        visualRight=width-16;
        listTop=96; listBottom=height-40; visualTop=listTop; visualBottom=listBottom;
        int visibleRows=Math.max(0,(listBottom-listTop)/rowH);

        scroll=Math.min(scroll,Math.max(0,rows.size()-visibleRows));
        context.drawTextWithShadow(textRenderer,tr("list"),listLeft,listTop-12,0xFFFFFF);
        context.fill(listLeft-2,listTop-2,listRight,listBottom,tw.yuyue.modularcircuit.gui.theme.Theme.lift(0x9007080D));
        for(int i=scroll;i<Math.min(rows.size(),scroll+visibleRows);i++) {
            int y=listTop+(i-scroll)*rowH;
            if(i==selected) context.fill(listLeft-1,y-1,listRight-1,y+rowH,tw.yuyue.modularcircuit.gui.theme.Theme.lift(0xFF2C303B));
            String line=textRenderer.trimToWidth((i+1)+". "+formatRow(rows.get(i)),listWidth-8);
            context.drawTextWithShadow(textRenderer,line,listLeft+3,y,0xFFFFFF);
        }

        String selectionLabel=rows.isEmpty()?"": " " + (selected+1) + "/" + rows.size();
        context.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(tr("order").getString()+selectionLabel,Math.max(0,visualRight-visualLeft)),visualLeft,listTop-12,0xFFFFFF);
        context.fill(visualLeft-2,visualTop-2,visualRight,visualBottom,tw.yuyue.modularcircuit.gui.theme.Theme.lift(0x9007080D));
        context.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(tr(reverse ? "guide_reverse" : "guide").getString(),visualRight-visualLeft-8),visualLeft+4,visualTop+3,0x9CA2AF);

        if(selected>=0 && selected<rows.size()) {
            List<String> row=rows.get(selected);
            int cardHeight=40, cardGap=12, itemStep=cardHeight+cardGap;
            int firstCardY=visualTop+18;
            int visibleCards=Math.max(1,(visualBottom-firstCardY+cardGap-3)/itemStep);
            int maxVisualScroll=Math.max(0,row.size()-visibleCards);
            visualScroll=Math.max(0,Math.min(visualScroll,maxVisualScroll));
            context.fill(visualLeft+4,visualTop+17,visualRight-4,visualBottom-4,0x44000000);
            int cardX=visualLeft+6;
            int cardRight=visualRight-8;
            context.enableScissor(visualLeft+2,visualTop+16,visualRight-2,visualBottom-2);
            for(int i=visualScroll;i<Math.min(row.size(),visualScroll+visibleCards);i++) {
                // Reverse only the card layout. Ranks and copied permutations stay in model order.
                int index = reverse ? row.size() - 1 - i : i;
                String symbol=row.get(index);
                int cardY=firstCardY+(i-visualScroll)*itemStep;
                int cardWidth=cardRight-cardX;
                if(cardWidth<=0 || cardY+cardHeight>visualBottom-3) break;
                // 2.2 plain theme: grey cards raised by the interface brightness; only the first place keeps a colour, vanilla yellow.
                int cardColor=tw.yuyue.modularcircuit.gui.theme.Theme.lift(index==0?0xDD23262F:0xCC1B1E27);
                int borderColor=index==0?0xFFFFFF55:tw.yuyue.modularcircuit.gui.theme.Theme.EDGE_HOVER;
                context.fill(cardX,cardY,cardRight,cardY+cardHeight,cardColor);
                // The first place keeps its yellow; the other card frames flow in rainbow mode like the rest.
                if(index==0) context.drawBorder(cardX,cardY,cardWidth,cardHeight,borderColor);
                else tw.yuyue.modularcircuit.gui.theme.Theme.frame(context,cardX,cardY,cardWidth,cardHeight,borderColor);

                int badgeLeft=cardX+5, badgeTop=cardY+5;
                context.fill(badgeLeft,badgeTop,badgeLeft+30,badgeTop+30,tw.yuyue.modularcircuit.gui.theme.Theme.lift(index==0?0xFF3A3D46:0xFF2A2D36));
                context.drawCenteredTextWithShadow(textRenderer,Integer.toString(index+1),badgeLeft+15,badgeTop+11,0xFFFFFF);

                int textX=badgeLeft+38, textWidth=Math.max(0,cardRight-textX-6);
                String rankText=(index==0 ? tr("first") : tr("rank",index+1)).getString();
                context.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(rankText,textWidth),textX,cardY+4,index==0?0xFFFFFF55:0xFFE6E8EE);
                var component=ComponentRegistry.find(symbol);
                String detail=component==null?tr("custom").getString():Text.translatable(component.displayName()).getString()+"  /  "+component.delayTicks()+" RT";
                context.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(symbol+" / "+detail,textWidth),textX,cardY+18,0x9CA2AF);

                if(i<row.size()-1 && i<visualScroll+visibleCards-1) {
                    context.drawCenteredTextWithShadow(textRenderer,reverse ? "↑" : "↓",cardX+20,cardY+cardHeight+1,0x9CA2AF);
                }
            }
            context.disableScissor();
            if(maxVisualScroll>0) {
                String range=""+(visualScroll+1)+"-"+Math.min(row.size(),visualScroll+visibleCards)+" / "+row.size();
                context.drawTextWithShadow(textRenderer,range,visualRight-textRenderer.getWidth(range)-5,visualBottom-11,0x9CA2AF);
            }
        } else {
            context.drawTextWithShadow(textRenderer,tr("none"),visualLeft+8,visualTop+28,Formatting.GRAY.getColorValue());
        }
    }
    @Override public boolean mouseClicked(double mouseX,double mouseY,int button) {
        if(button==0 && mouseX>=listLeft && mouseX<listRight && mouseY>=listTop && mouseY<listBottom) {
            int index=scroll+(int)((mouseY-listTop)/12); if(index>=0&&index<rows.size()) { selected=index; visualScroll=0; }
        }
        return super.mouseClicked(mouseX,mouseY,button);
    }
    @Override public boolean mouseScrolled(double mouseX,double mouseY,double horizontalAmount,double verticalAmount) {
        if(mouseX>=listLeft && mouseX<listRight && mouseY>=listTop && mouseY<listBottom && !rows.isEmpty()) {
            int visible=Math.max(1,(listBottom-listTop)/12);
            scroll=Math.max(0,Math.min(rows.size()-visible,scroll+(verticalAmount<0?3:-3)));
            return true;
        }
        if(mouseX>=visualLeft && mouseX<visualRight && mouseY>=visualTop && mouseY<visualBottom && selected>=0 && selected<rows.size()) {
            int cardHeight=40, cardGap=12, firstCardY=visualTop+18;
            int visible=Math.max(1,(visualBottom-firstCardY+cardGap-3)/(cardHeight+cardGap));
            int maximum=Math.max(0,rows.get(selected).size()-visible);
            visualScroll=Math.max(0,Math.min(maximum,visualScroll+(verticalAmount<0?1:-1)));
            return true;
        }
        return super.mouseScrolled(mouseX,mouseY,horizontalAmount,verticalAmount);
    }
    @Override public boolean shouldPause() { return false; }
}
