package tw.yuyue.modularcircuit.calculator;

import net.minecraft.client.gui.screen.Screen;
import tw.yuyue.modularcircuit.api.ScreenProvider;

public final class PriorityCalculator implements ScreenProvider {
    public String id() { return "priority_calculator"; }
    public String category() { return "timing"; }
    public String defaultKey() { return "P"; }

    public Screen createScreen(Screen parent) {
        return new PriorityCalculatorScreen(parent);
    }
}
