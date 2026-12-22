package tw.yuyue.modularcircuit.core;

import com.google.gson.*;
import fi.dy.masa.malilib.hotkeys.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.gui.CommandScreen;
import java.nio.file.Path;
import java.util.*;
import java.util.function.IntSupplier;

public final class CommandKeys implements ToggleFeature, SettingsScreenProvider {
    public record Entry(String name, String command, String key, String scope, boolean confirm, boolean enabled,
                        String page, int slot, String mode, String action, int interval) {
        public Entry(String name, String command, String key, String scope, boolean confirm, boolean enabled,
                     String page, int slot, String mode) {
            this(name,command,key,scope,confirm,enabled,page,slot,mode,"all",10);
        }

        public List<String> lines() { return command.lines().toList(); }
        public String preview() {
            String first=lines().get(0);
            String label=first.startsWith("@")?first:"/"+first;
            if (action.equals("all") && !command.contains("\n")) return label;
            return Text.translatable("mc.ui.macro_"+action).getString()+" x"+lines().size()+" "+label;
        }
        public Entry(String name, String command, String key, String scope, boolean confirm, boolean enabled) {
            this(name, command, key, scope, confirm, enabled, "1", 0, "press");
        }

        public Entry {
            // Legacy command files contain only a direct shortcut.
            if (page == null && slot == 0) page = "1";
            if (mode == null) mode = "press";
            if (action == null) { action="all"; interval=10; }
        }
    }

    private IntSupplier wheelSlots = () -> 8;
    public void setWheelSlots(IntSupplier slots) { wheelSlots = slots; }
    public int slots() { return wheelSlots.getAsInt(); }

    public List<String> pages() {
        var pages = entries.stream().filter(e -> e.slot > 0).map(Entry::page).distinct().toList();
        return pages.isEmpty() ? List.of("1") : pages;
    }

    public int occupant(String page, int slot, int exclude) {
        if (slot == 0) return -1;
        for (int i = 0; i < entries.size(); i++) {
            var e = entries.get(i);
            if (i != exclude && e.slot == slot && e.page.equals(page)) return i;
        }
        return -1;
    }

    private final FeatureManager manager;
    private final ConfigStore store;
    private final Gson gson = new Gson();
    private List<Entry> entries = List.of();
    private boolean invalid;

    public CommandKeys(FeatureManager manager, Path path) {
        this.manager = manager;
        store = new ConfigStore(path);
    }

    public String id() { return "command_keys"; }
    public String category() { return "features"; }
    public boolean requiresWorld() { return true; }
    public Screen settingsScreen(Screen parent) { return new CommandScreen(parent, this); }
    public List<Entry> entries() { return entries; }
    public boolean invalid() { return invalid; }

    public static String here() {
        var client = MinecraftClient.getInstance();
        if (client.world == null) return "";
        if (client.getServer() != null)
            return "world:" + client.getServer().getSavePath(WorldSavePath.ROOT).normalize().getFileName();
        var server = client.getCurrentServerEntry();
        return server == null ? "" : "server:" + server.address.toLowerCase(Locale.ROOT);
    }

    private static boolean valid(Entry e) {
        if (e == null || e.name == null || e.command == null || e.key == null || e.scope == null) return false;
        if (e.name.isBlank() || e.name.length() > 48 || e.command.isBlank() || !ACTIONS.contains(e.action) || e.interval<1 || e.interval>72000
                || e.command.length()>MacroPlan.MAX_INPUT || e.lines().size()>MacroPlan.MAX_LINES || e.command.endsWith("\n") || e.command.contains("\r")
                || e.lines().stream().anyMatch(c -> c.isBlank() || MacroPlan.tooLong(c) || c.stripLeading().startsWith("/")
                        || c.codePoints().anyMatch(Character::isISOControl))
                || e.key.length() > 160 || e.scope.isBlank() || e.slot < 0 || e.slot > 16
                || e.page == null || e.page.isBlank() || e.page.length() > 24
                || e.page.codePoints().anyMatch(Character::isISOControl)
                || !Set.of("press", "release", "double").contains(e.mode)) return false;
        if (e.key.isBlank()) return e.slot > 0;
        var key = KeybindMulti.fromStorageString(e.key, KeybindSettings.INGAME_BOTH);
        return key.isValid() && key.getKeys().size() == e.key.split(",", -1).length;
    }

    private static boolean validList(List<Entry> list) {
        var occupied = new HashSet<String>();
        for (var e : list)
            if (!valid(e) || (e.slot > 0 && !occupied.add(e.slot + ":" + e.page))) return false;
        return true;
    }

    public void load() {
        var data = store.load(error -> invalid = true);
        if (!data.has("entries")) return;
        try {
            var list = new ArrayList<Entry>();
            for (var item : data.getAsJsonArray("entries")) {
                var e = gson.fromJson(item, Entry.class);
                list.add(e);
            }
            if (!validList(list)) { invalid = true; return; }
            entries = List.copyOf(list);
        } catch (RuntimeException badData) { invalid = true; }
    }

    // Command definitions survive general feature resets. Publish only after an atomic save.
    public boolean save(List<Entry> list) {
        if (invalid || !validList(list)) return false;
        var data = new JsonObject();
        data.addProperty("schemaVersion", 1);
        data.add("entries", gson.toJsonTree(list));
        try { store.save(data); }
        catch (Exception error) { return false; }
        cancel();
        cursors.clear();
        entries = List.copyOf(list);
        return true;
    }

    public boolean usesKey(String key) {
        return !invalid && !key.isBlank() && entries.stream().anyMatch(e -> e.enabled && FeatureManager.sameKeys(key, e.key));
    }

    public boolean conflict(String key, int exclude) {
        if (key.isBlank()) return false;
        if (FeatureManager.sameKeys(key, manager.menuKey()) || FeatureManager.sameKeys(key, manager.masterKey())) return true;
        for (var f : manager.features()) if (FeatureManager.sameKeys(key, manager.key(f))) return true;
        for (int i=0; i<entries.size(); i++)
            if (i != exclude && entries.get(i).enabled && FeatureManager.sameKeys(key, entries.get(i).key)) return true;
        return false;
    }

    public static boolean known(String command) {
        var handler = MinecraftClient.getInstance().getNetworkHandler();
        return handler == null || handler.getCommandDispatcher().getRoot().getChild(command.split(" ", 2)[0]) != null;
    }

    public void bind(IKeybindManager target) {
        if (invalid) return;
        for (int i=0; i<entries.size(); i++) {
            var e = entries.get(i);
            if (!e.enabled || e.key.isBlank() || conflict(e.key, i)) continue;
            int index = i;
            target.addKeybindToMap(Shortcut.bind(manager, e.key, e.mode, () -> available(e),
                    ignored -> !conflict(e.key, index) && invoke(e), () -> {}));
        }
    }

    public boolean ready() { return manager.active(this) && !invalid; }

    public boolean available(Entry e) {
        if (e == null || !ready() || !entries.contains(e) || !e.enabled) return false;
        return e.scope.equals("*") || e.scope.equals(here())
                || e.scope.equals("single") && MinecraftClient.getInstance().getServer() != null;
    }

    public static final List<String> ACTIONS = List.of("all","cycle","random","type","interval");
    private final Map<Entry,Integer> cursors = new HashMap<>();
    private record Run(Entry entry, MacroPlan plan, net.minecraft.client.world.ClientWorld world,
                       net.minecraft.client.network.ClientPlayNetworkHandler handler, int index, long due) {}
    private Run pending;
    private long clock;
    private int generation;

    private void notifyPlayer(String key,Object... args) {
        var player=MinecraftClient.getInstance().player;
        if (player!=null) player.sendMessage(Text.translatable("mc.ui.macro_"+key,args),true);
    }

    public void cancel() {
        generation++;
        if (pending!=null) {
            pending=null;
            notifyPlayer("cancelled");
        }
    }
    public void onDisable() { cancel(); cursors.clear(); }

    private boolean connected(Run run) {
        var client=MinecraftClient.getInstance();
        return client.player!=null && client.world==run.world && client.getNetworkHandler()==run.handler
                && run.handler.getConnection().isOpen() && available(run.entry);
    }

    public void tick() {
        if (MinecraftClient.getInstance().isPaused()) return;
        clock++;
        if (pending==null) return;
        if (!connected(pending)) { cancel(); return; }
        long left=pending.due-clock;
        if (left>0 && (left<=20 || left%5==0))
            notifyPlayer("remaining",pending.index,pending.plan.steps().size(),left);
        if (clock>=pending.due) {
            var run=pending;
            pending=null;
            send(run);
        }
    }

    private void send(Run run) {
        var entry=run.entry;
        int session=generation;
        var steps=run.plan.steps();
        for (int i=run.index;i<steps.size();i++) {
            if (generation!=session || !connected(run)) return;
            var step=steps.get(i);
            switch(step.kind()) {
                case MESSAGE -> MinecraftClient.getInstance().player.sendMessage(Text.literal(step.text()),false);
                case COMMAND -> run.handler.sendChatCommand(step.text());
                case STOP -> { return; }
                case WAIT -> {}
            }
            if (generation!=session || !connected(run)) return;
            if (entry.action.equals("cycle"))
                cursors.put(entry,cursors.getOrDefault(entry,0)+1);
            if (step.ticks()>0) {
                pending=new Run(entry,run.plan,run.world,run.handler,i+1,clock+step.ticks());
                notifyPlayer("remaining",i+1,steps.size(),step.ticks());
                return;
            }
        }
        if (steps.size()>1 || run.plan.totalTicks()>0)
            notifyPlayer("done",steps.size());
    }

    public boolean invoke(Entry e) {
        var client = MinecraftClient.getInstance();
        var world = client.world;
        var handler = client.getNetworkHandler();
        if (world==null || handler==null || !handler.getConnection().isOpen() || !available(e)) return false;
        if (pending!=null) {
            if (pending.entry.equals(e)) cancel();
            else notifyPlayer("busy",pending.entry.name);
            return true;
        }
        MacroPlan plan;
        try { plan=MacroPlan.compile(e.command,e.action,e.interval); }
        catch (MacroPlan.Invalid error) {
            notifyPlayer("line",error.line,Text.translatable("mc.ui."+error.getMessage()));
            return true;
        }
        var commands=plan.source().lines().toList();
        if (e.action.equals("type")) {
            client.setScreen(new net.minecraft.client.gui.screen.ChatScreen("/"+commands.get(0)));
            return true;
        }
        List<String> selected=switch(e.action) {
            case "cycle" -> List.of(commands.get(Math.floorMod(cursors.getOrDefault(e,0),commands.size())));
            case "random" -> List.of(commands.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(commands.size())));
            default -> commands;
        };
        if (e.action.equals("cycle") || e.action.equals("random")) plan=MacroPlan.compile(selected.get(0),e.action,e.interval);
        var run=new Run(e,plan,world,handler,0,0);
        boolean unknown=plan.steps().stream().anyMatch(s->s.kind()==MacroPlan.Kind.COMMAND && !known(s.text()));
        if (!e.confirm && !unknown) send(run);
        else {
            int session=generation;
            Runnable accept=()->{ if(session==generation && pending==null) send(run); };
            if (selected.size()>1 || selected.get(0).startsWith("@")) {
                client.setScreen(new tw.yuyue.modularcircuit.gui.MacroReview(e,plan,unknown,accept));
            } else {
                var prompt=Text.literal("/"+selected.get(0));
                if (unknown) prompt.append("\n").append(Text.translatable("mc.ui.permission"));
                client.setScreen(new ConfirmScreen(ok -> {
                    client.setScreen(null);
                    if (ok) accept.run();
                },Text.translatable("mc.ui.run",e.name),prompt));
            }
        }
        return true;
    }
}
