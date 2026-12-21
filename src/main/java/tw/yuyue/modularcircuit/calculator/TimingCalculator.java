package tw.yuyue.modularcircuit.calculator;

import java.util.*;
import java.math.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.gui.CompactScreen;

public final class TimingCalculator implements ScreenProvider {
    private final Setting<Double> rate = Setting.decimal("tps",20,0.1,10000);
    private final Setting<String> initial = Setting.choice("unit","GT","GT","RT","s","Hz");
    public String id() { return "timing_calculator"; }
    public String category() { return "tools"; }
    public List<Setting<?>> settings() { return List.of(rate,initial); }
    public Screen createScreen(Screen parent) { return new Timing(parent); }

    public Screen fromScope(Screen parent, double periodGt, double highGt) {
        var timing = new Timing(parent);
        timing.unit = timing.pulseUnit = "GT";
        timing.value = fmt(periodGt);
        timing.pulse = fmt(highGt);
        return timing;
    }

    record Cycle(double ticks, double seconds, double hz, double high, double low, double duty) {}

    static Cycle calculate(double tps, double value, String unit, double pulse, String pulseUnit) {
        double ticks = switch (unit) {
            case "GT" -> value;
            case "RT" -> value*2;
            case "s" -> value*tps;
            case "Hz" -> tps/value;
            default -> throw new IllegalArgumentException();
        };
        double high = switch (pulseUnit) {
            case "%" -> ticks*(pulse/100);
            case "GT" -> pulse;
            case "RT" -> pulse*2;
            case "s" -> pulse*tps;
            default -> throw new IllegalArgumentException();
        };
        if (!(tps>0 && ticks>0 && high>=0 && high<=ticks && Double.isFinite(ticks)
                && Double.isFinite(tps/ticks) && Double.isFinite(ticks/tps))) throw new IllegalArgumentException();
        return new Cycle(ticks,ticks/tps,tps/ticks,high,ticks-high,high/ticks*100);
    }

    private static String fmt(double value) {
        return BigDecimal.valueOf(value).round(new MathContext(9)).stripTrailingZeros().toPlainString();
    }

    private final class Timing extends CompactScreen {
        private String value="20", unit=initial.get(), pulse="50", pulseUnit="%", tps=fmt(rate.get());
        private final List<String> units=List.of("GT","RT","s","Hz"), highUnits=List.of("%","GT","RT","s");
        private Cycle cycle;
        Timing(Screen parent) { super(parent,"timing_calculator"); }

        @Override protected void init() {
            layout(406,180);
            int split=span/2, label=58;
            button(span-62,2,62,Text.translatable("mc.gui.back"),this::close);
            var first=field(label,24,split-label-46,18,value,t("period"),s->{value=s; update();});
            setInitialFocus(first);
            button(split-44,24,39,Text.literal(unit),()->{unit=units.get((units.indexOf(unit)+1)%4);clearAndInit();});
            field(split+label,24,span-split-label-41,18,pulse,t("high"),s->{pulse=s;update();});
            button(span-39,24,39,Text.literal(pulseUnit),()->{
                pulseUnit=highUnits.get((highUnits.indexOf(pulseUnit)+1)%4);clearAndInit();
            });
            field(label,46,split-label-5,18,tps,Text.literal("TPS"),s->{tps=s;update();});
            button(split,46,split/2-1,Text.translatable("mc.gui.reset"),()->{
                unit=initial.get(); value="20"; pulse="50"; pulseUnit="%"; tps=fmt(rate.get()); clearAndInit();
            });
            button(split+split/2+2,46,span-split-split/2-2,t("copy"),()->{
                if (cycle!=null) client.keyboard.setClipboard(period()+"\n"+levels()+"\n"+duty());
            });
            update();
        }

        private double parse(String s) {
            if (!s.matches("[0-9]*[.]?[0-9]+")) throw new IllegalArgumentException();
            return Double.parseDouble(s);
        }

        private void update() {
            try {
                double speed=parse(tps);
                if (speed<0.1 || speed>10000) throw new IllegalArgumentException();
                cycle=calculate(speed,parse(value),unit,parse(pulse),pulseUnit);
            } catch (IllegalArgumentException e) { cycle=null; }
        }

        private String period() {
            return fmt(cycle.ticks)+" GT   /   "+fmt(cycle.ticks/2)+" RT   /   "+fmt(cycle.seconds)+" s";
        }
        private String levels() {
            return t("high").getString()+" "+fmt(cycle.high)+" GT     "+t("low").getString()+" "+fmt(cycle.low)+" GT";
        }
        private String duty() {
            return fmt(cycle.hz)+" Hz     "+t("duty").getString()+" "+fmt(cycle.duty)+"%";
        }
        @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
            super.renderBackground(ctx,x,y,delta);
            line(ctx,0,28,56,unit.equals("Hz")?t("frequency").getString():t("period").getString(),DIM);
            line(ctx,span/2+2,28,54,t(pulseUnit.equals("%")?"duty":"high").getString(),DIM);
            line(ctx,0,50,55,"TPS",DIM);
            if (cycle==null) { line(ctx,0,78,span,t("bad_time").getString(),RED); return; }
            line(ctx,0,73,span,period(),GOLD);
            line(ctx,0,90,span,duty(),WHITE);
            line(ctx,0,107,span,levels(),WHITE);
            int mid=left+(int)Math.round(span*cycle.duty/100);
            ctx.fill(left,top+126,left+span,top+147,0xff243543);
            if (mid>left) ctx.fill(left,top+126,mid,top+129,0xff73eabc);
            if (mid<left+span) ctx.fill(mid,top+144,left+span,top+147,0xff8acfff);
            if (mid>left && mid<left+span) ctx.fill(mid-1,top+126,mid+1,top+147,0xffe5efff);
            boolean whole=cycle.ticks>=1 && Math.abs(cycle.high-Math.rint(cycle.high))<1e-9
                    && Math.abs(cycle.low-Math.rint(cycle.low))<1e-9;
            line(ctx,0,159,span,t(whole?"cycle":"fraction").getString(),whole?DIM:GOLD);
        }
    }
}
