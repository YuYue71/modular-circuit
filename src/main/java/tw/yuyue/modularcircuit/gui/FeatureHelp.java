package tw.yuyue.modularcircuit.gui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.Feature;

final class FeatureHelp extends CompactScreen {
    private record Line(OrderedText text,int color) {}
    private final List<Line> lines=new ArrayList<>();
    private final String prefix, binding;
    private int page, perPage;

    FeatureHelp(Screen parent,Feature feature,String key) {
        super(parent,feature.id());
        prefix="mc.feature."+feature.id();
        binding=key;
    }

    private void add(Text text,int color) {
        for (var part:textRenderer.wrapLines(text,span-16)) lines.add(new Line(part,color));
    }

    @Override protected void init() {
        layout(400,Math.min(204,height-12));
        perPage=Math.max(1,(height-2*top-56)/12);
        lines.clear();
        add(Text.translatable("mc.gui.intro"),GOLD);
        add(Text.translatable(prefix+".description"),WHITE);
        add(Text.empty(),DIM);
        add(Text.translatable("mc.gui.usage"),GOLD);
        add(Text.translatableWithFallback(prefix+".usage",Text.translatable("mc.gui.help_default").getString()),WHITE);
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
            ctx.drawTextWithShadow(textRenderer,line.text,left+8,top+28+k*12,line.color);
        }
    }
}
