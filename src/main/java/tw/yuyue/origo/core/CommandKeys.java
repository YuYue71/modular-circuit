package tw.yuyue.origo.core;

import com.google.gson.*;
import fi.dy.masa.malilib.hotkeys.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.WorldSavePath;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.gui.CommandScreen;
import java.nio.file.Path;
import java.util.*;
import java.util.function.IntSupplier;

public final class CommandKeys implements ToggleFeature, SettingsScreenProvider, WorldRenderer {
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

    /**
     * Runs a step that is the cheat lock's command (CheatLock.isCommand) inside the client: Origo sets it to its
     * lockCommand, so this package does not depend on Origo. Gets the line with its slash. Without it such a step
     * would go to Fabric's client commands, which reject it because the command is deliberately not registered.
     */
    private java.util.function.Consumer<String> localCommand = line -> {};
    public void setLocalCommand(java.util.function.Consumer<String> handler) { localCommand = handler; }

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
    /** Range outlines (2.0): expected regions before running, the regions with the server's reply after sending. */
    private final Setting<Boolean> rangePreview = Setting.bool("range_preview", true), rangeFeedback = Setting.bool("range_feedback", true);
    private final Setting<Integer> rangeTime = Setting.millis("range_time", 5000, 1000, 60000);
    private final MacroRanges ranges = new MacroRanges();

    public CommandKeys(FeatureManager manager, Path path) {
        this.manager = manager;
        store = new ConfigStore(path);
    }

    public String id() { return "command_keys"; }
    public String category() { return "features"; }
    public boolean requiresWorld() { return true; }
    public Screen settingsScreen(Screen parent) { return new CommandScreen(parent, this); }
    public List<Setting<?>> settings() { return List.of(rangePreview, rangeFeedback, rangeTime); }
    public MacroRanges ranges() { return ranges; }
    public void renderWorld(WorldRenderContext ctx) { ranges.render(ctx, rangePreview.get(), rangeFeedback.get(), rangeTime.get()); }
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

    /** Keys of the enabled macros, none while the file is invalid. FeatureManager reads them for conflicts. */
    public List<String> keys() {
        if (invalid) return List.of();
        return entries.stream().filter(e -> e.enabled && !e.key.isBlank()).map(e -> e.key).toList();
    }

    public boolean conflict(String key, int exclude) {
        if (key.isBlank()) return false;
        if (FeatureManager.sameKeys(key, manager.menuKey()) || FeatureManager.sameKeys(key, manager.masterKey())) return true;
        // A feature the cheat restriction withholds counts as absent, as in FeatureManager.conflict.
        for (var f : manager.features()) if (!manager.withheld(f) && FeatureManager.sameKeys(key, manager.key(f))) return true;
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
                       net.minecraft.client.network.ClientPlayNetworkHandler handler, int index, long due, int id) {}
    private Run pending;
    /** Id of the latest run, so replies are summarized per run. */
    private int runs;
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
    public void onDisable() { cancel(); cursors.clear(); ranges.clear(); }

    private boolean connected(Run run) {
        var client=MinecraftClient.getInstance();
        return client.player!=null && client.world==run.world && client.getNetworkHandler()==run.handler
                && run.handler.getConnection().isOpen() && available(run.entry);
    }

    /**
     * Weak network and kick guard (2.0): mirrors the vanilla server's spam counter, which adds 20 per
     * chat command, drops 1 per tick and disconnects a non-operator above 200. Commands that would cross
     * a safety margin of 160 wait instead of being sent. Singleplayer is exempt.
     */
    private int spam;
    private static final int SPAM_COST = 20, SPAM_LIMIT = 160;

    public void tick() {
        if (MinecraftClient.getInstance().isPaused()) return;
        clock++;
        if (spam > 0) spam--;
        var replies=ranges.settle(pending==null?-1:pending.id);
        // A single command's reply is already the last chat line; summarize only runs of several commands.
        if (replies!=null && replies[0]+replies[1]+replies[2]>1) notifyPlayer("result",replies[0],replies[1],replies[2]);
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
            // The cheat lock's command never reaches the server, so it neither counts toward nor waits for the spam limit.
            boolean local=step.kind()==MacroPlan.Kind.COMMAND && CheatLock.isCommand("/"+step.text());
            boolean sent=step.kind()==MacroPlan.Kind.COMMAND && !local;
            if (sent && !MinecraftClient.getInstance().isInSingleplayer() && spam+SPAM_COST>SPAM_LIMIT) {
                int wait=spam+SPAM_COST-SPAM_LIMIT;
                pending=new Run(entry,run.plan,run.world,run.handler,i,clock+wait,run.id);
                notifyPlayer("throttled",wait);
                return;
            }
            if (sent) spam+=SPAM_COST;
            switch(step.kind()) {
                case MESSAGE -> MinecraftClient.getInstance().player.sendMessage(Text.literal(step.text()),false);
                case COMMAND -> {
                    if (local) localCommand.accept("/"+step.text());
                    else {
                        // Resolve the range from the state at sending time, which the server sees with this command.
                        if (rangeFeedback.get()) ranges.sent(step.text(),run.id);
                        run.handler.sendChatCommand(step.text());
                    }
                }
                case STOP -> { return; }
                case WAIT -> {}
            }
            if (generation!=session || !connected(run)) return;
            if (entry.action.equals("cycle"))
                cursors.put(entry,cursors.getOrDefault(entry,0)+1);
            if (step.ticks()>0) {
                pending=new Run(entry,run.plan,run.world,run.handler,i+1,clock+step.ticks(),run.id);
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
        var run=new Run(e,plan,world,handler,0,0,++runs);
        boolean unknown=plan.steps().stream().anyMatch(s->s.kind()==MacroPlan.Kind.COMMAND && !known(s.text()));
        if (!e.confirm && !unknown) send(run);
        else {
            int session=generation;
            Runnable accept=()->{ if(session==generation && pending==null) send(run); };
            if (selected.size()>1 || selected.get(0).startsWith("@")) {
                client.setScreen(new tw.yuyue.origo.gui.MacroReview(e,plan,unknown,accept,ranges));
            } else {
                var prompt=Text.literal("/"+selected.get(0));
                // Expected range under the command, and outlined in the world while the question is open.
                var range=ranges.inspect(selected.get(0));
                var note=MacroRanges.summary(range);
                if (note!=null) prompt.append("\n").append(note.copy().formatted(range.warns()?Formatting.RED:Formatting.GOLD));
                if (unknown) prompt.append("\n").append(Text.translatable("mc.ui.permission"));
                var screen=new ConfirmScreen(ok -> {
                    client.setScreen(null);
                    if (ok) accept.run();
                },Text.translatable("mc.ui.run",e.name),prompt);
                ranges.preview(screen,List.of(),range==null?List.of():List.of(range));
                client.setScreen(screen);
            }
        }
        return true;
    }
}
