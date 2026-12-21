package tw.yuyue.modularcircuit.core;

import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.ActionFeature;
import tw.yuyue.modularcircuit.api.Setting;
import tw.yuyue.modularcircuit.gui.CommandWheelScreen;
import static tw.yuyue.modularcircuit.api.Setting.*;

public final class CommandWheel implements ActionFeature {
    private final CommandKeys commands;
    private final Setting<String> count = choice("slots", "12", "4", "6", "8", "12", "16");
    private final Setting<Integer> size = integer("size",100,50,150),
            opacity = integer("opacity",60,0,100), center = integer("center",20,10,45);
    private final Setting<Boolean> names = bool("names",true), preview = bool("preview",true),
            sound = bool("sound",false), scroll = bool("scroll",true);

    public CommandWheel(CommandKeys commands) { this.commands = commands; }
    public String parentId() { return "command_keys"; }
    public boolean listed() { return false; }
    public String id() { return "command_wheel"; }
    public String category() { return "features"; }
    public boolean requiresWorld() { return true; }
    public List<String> triggerModes() { return List.of("hold","toggle"); }
    public List<Setting<?>> settings() { return List.of(count,size,opacity,center,names,preview,sound,scroll); }
    public int slots() { return Integer.parseInt(count.get()); }
    public Screen editor(Screen parent) { return commands.settingsScreen(parent); }
    public void execute() { open(false, () -> false); }

    public void open(boolean hold, BooleanSupplier down) {
        var client = MinecraftClient.getInstance();
        if (client.currentScreen != null || client.world == null || client.player == null || !client.isWindowFocused()) return;
        if (!commands.ready()) {
            client.player.sendMessage(Text.translatable(commands.invalid()?"mc.ui.save_error":"mc.wheel.disabled"), true);
            return;
        }
        var options = new CommandWheelScreen.Options(slots(),size.get(),opacity.get(),center.get(),
                names.get(),preview.get(),sound.get(),scroll.get());
        client.setScreen(new CommandWheelScreen(commands,options,hold,down));
    }
}
