package tw.yuyue.modularcircuit.calculator;

import net.minecraft.client.gui.screen.Screen;
import tw.yuyue.modularcircuit.api.ScreenProvider;
import tw.yuyue.modularcircuit.api.Setting;
import java.util.List;

public final class PriorityCalculator implements ScreenProvider {
    private final Setting<String> initialInput = Setting.choice("initial_input", "0,1,2", "A,B,C", "0,1,2", "1,2,3");
    private final Setting<String> displayOrder = Setting.choice("display_order", "forward", "forward", "reverse");

    public String id() { return "priority_calculator"; }
    public String category() { return "tools"; }
    /** 2.2: unbound by default, P is common in other mods. Saved settings keep their key. */
    public String defaultKey() { return ""; }
    public List<Setting<?>> settings() { return List.of(initialInput, displayOrder); }

    public Screen createScreen(Screen parent) {
        return new PriorityCalculatorScreen(parent, initialInput.get(), displayOrder.get().equals("reverse"));
    }
}
