package tw.yuyue.modularcircuit.gui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.Feature;

final class FeatureHelp extends CompactScreen {
    /** indent is the text offset. A bullet is drawn on the first wrapped line of an item. */
    private record Line(OrderedText text,int color,int indent,boolean bullet) {}
    private static final int INDENT=10;
    private final List<Line> lines=new ArrayList<>();
    private final String prefix, binding;
    private int page, perPage;

    FeatureHelp(Screen parent,Feature feature,String key) {
        super(parent,feature.id());
        prefix="mc.feature."+feature.id();
        binding=key;
    }

    private void add(Text text,int color) {
        if (text.getString().isEmpty()) { lines.add(new Line(OrderedText.EMPTY,color,0,false)); return; }
        for (var part:textRenderer.wrapLines(text,span-16)) lines.add(new Line(part,color,0,false));
    }

    /** Each line of a multi-line text becomes one bullet item with a hanging indent. */
    private void items(Text text,int color) {
        String[] items=text.getString().split("\n");
        if (items.length<2) { add(text,color); return; }
        for (String item:items) {
            if (item.isBlank()) continue;
            var parts=textRenderer.wrapLines(Text.literal(item.strip()),span-16-INDENT);
            for (int i=0;i<parts.size();i++) lines.add(new Line(parts.get(i),color,INDENT,i==0));
        }
    }

    @Override protected void init() {
        layout(400,Math.min(204,height-12));
        perPage=Math.max(1,(height-2*top-56)/12);
        lines.clear();
        add(Text.translatable("mc.gui.intro"),GOLD);
        items(Text.translatable(prefix+".description"),WHITE);
        add(Text.empty(),DIM);
        add(Text.translatable("mc.gui.usage"),GOLD);
        items(Text.translatableWithFallback(prefix+".usage",Text.translatable("mc.gui.help_default").getString()),WHITE);
        add(Text.empty(),DIM);
        add(Text.translatable("mc.gui.help_key",binding.isBlank()?Text.translatable("mc.gui.unbound"):
                Text.literal(binding.replace(","," + "))),DIM);
        page=Math.min(page,(lines.size()-1)/perPage);
        button(span-54,2,54,Text.translatable("mc.gui.back"),this::close);
        if (lines.size()>perPage) {
            int y=height-2*top-22;
            button(span-52,y,24,Text.literal("<"),()->{page--;clearAndInit();}).active=page>0;
            button(span-24,y,24,Text.literal(">"),()->{page++;clearAndInit();}).active=(page+1)*perPage<lines.size();
        }
    }

    @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
        super.renderBackground(ctx,x,y,delta);
        ctx.fill(left,top+21,left+span,top+22,0x8065859a);
        for(int k=0;k<perPage && page*perPage+k<lines.size();k++) {
            var line=lines.get(page*perPage+k);
            int row=top+28+k*12;
            if (line.bullet) ctx.drawTextWithShadow(textRenderer,"•",left+10,row,GOLD);
            ctx.drawTextWithShadow(textRenderer,line.text,left+8+line.indent,row,line.color);
        }
    }
}
