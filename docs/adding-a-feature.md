# Add a feature

Create `src/main/java/tw/yuyue/modularcircuit/SignalLabel.java`. This example displays a configurable reference value in the HUD.

```java
package tw.yuyue.modularcircuit;

import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import tw.yuyue.modularcircuit.api.*;

public final class SignalLabel implements ToggleFeature, HudRenderer {
    private final Setting<Integer> power = Setting.integer("power", 7, 0, 15);
    public String id() { return "signal_label"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(power); }

    @Override public void renderHud(DrawContext draw, float delta) {
        draw.drawTextWithShadow(MinecraftClient.getInstance().textRenderer,
                power.text(), 8, 8, 0xFFCC66);
    }
}
```

Add `registrar.register(new SignalLabel());` inside `Features.register`. Add these entries to the English language file and translate them using the [localization guide](localization.md).

```json
{
  "mc.feature.signal_label.name": "Reference signal",
  "mc.feature.signal_label.description": "Show a reference signal level on the HUD.",
  "mc.feature.signal_label.usage": "Enable the overlay and change Level with the gear.",
  "mc.feature.signal_label.power": "Level"
}
```

Run `./gradlew runClient`, enter a world and enable Reference signal. Change Level using the gear. Y + X should hide the value and restore it on the next press.

For an independent tool window, see [PriorityCalculator](../src/main/java/tw/yuyue/modularcircuit/calculator/PriorityCalculator.java). Implement ScreenProvider and pass the supplied parent to your screen. Restore it in close().
