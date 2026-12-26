package tw.yuyue.modularcircuit.gui;

import fi.dy.masa.malilib.hotkeys.KeybindMulti;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.core.CommandKeys;
import tw.yuyue.modularcircuit.core.CommandRanges;
import tw.yuyue.modularcircuit.core.MacroPlan;
import tw.yuyue.modularcircuit.core.MacroRanges;
import tw.yuyue.modularcircuit.core.CommandKeys.Entry;
import java.util.*;

public final class CommandScreen extends CompactScreen {
    private final CommandKeys model;
    private final Set<String> chord = new LinkedHashSet<>();
    private int index = -1, page, rows;
    private boolean editing, recording, confirm, enabled;
    private String name, command, key, scope, failure = "";
    private ButtonWidget capture;
    private String wheelPage, mode;
    private int slot, interval;
    private String action, syntaxError="";
    /** Expected range of the command being edited (2.0), refreshed when it changes and once a second. */
    private String inspected;
    private Text range;
    private boolean rangeWarn;
    private int age;

    CommandKeys model() { return model; }

    void applyMacro(String value,String kind,int ticks) {
        command=value;
        action=kind;
        interval=ticks;
        failure="";
    }
    private static final List<String> MODES = List.of("press", "release", "double");

    public CommandScreen(Screen parent, CommandKeys model) {
        super(parent, model.id());
        this.model = model;
    }

    private void edit(int i) {
        index = i;
        var e = i < 0 ? new Entry("", "", "", CommandKeys.here(), true, true) : model.entries().get(i);
        name = e.name(); command = e.command(); key = e.key(); scope = e.scope();
        confirm = e.confirm(); enabled = e.enabled();
        action=e.action(); interval=e.interval();
        mode = e.mode(); slot = e.slot();
        wheelPage = i < 0 ? model.pages().get(0) : e.page();
        editing = true;
        failure = "";
        clearAndInit();
    }

    private void save(boolean delete) {
        if (recording) return;
        var list = new ArrayList<>(model.entries());
        if (delete) list.remove(index);
        else {
            var cmd = command.strip();
            if (cmd.startsWith("/")) cmd = cmd.substring(1).strip();
            if (name.isBlank() || cmd.isBlank() || cmd.startsWith("/") || (key.isBlank() && slot == 0) || scope.isBlank() || (slot > 0 && wheelPage.isBlank())) {
                failure = "command_required"; return;
            }
            try { cmd=MacroPlan.compile(cmd,action,interval).source(); }
            catch (MacroPlan.Invalid error) {
                failure="macro_line";
                syntaxError=t(failure,error.line,t(error.getMessage())).getString();
                return;
            }
            if (enabled && model.conflict(key, index)) { failure = "conflict"; return; }
            String target = wheelPage.isBlank() ? "1" : wheelPage.strip();
            if (slot > model.slots()) { failure = "command_hidden"; return; }
            var e = new Entry(name.strip(), cmd, key, scope, confirm, enabled, target, slot, mode, action, interval);
            int used = model.occupant(target, slot, index);
            if (used >= 0) {
                if (index < 0 || list.get(index).slot() == 0) { failure = "command_taken"; return; }
                var original = list.get(index);
                var other = list.get(used);
                client.setScreen(new ConfirmScreen(ok -> {
                    client.setScreen(this);
                    if (!ok) return;
                    list.set(used, new Entry(other.name(), other.command(), other.key(), other.scope(),
                            other.confirm(), other.enabled(), original.page(), original.slot(), other.mode(), other.action(), other.interval()));
                    list.set(index, e);
                    commit(list);
                }, t("command_swap"), Text.literal(original.name()+" <-> "+other.name())));
                return;
            }
            if (index < 0) list.add(e); else list.set(index, e);
        }
        commit(list);
    }

    private void commit(List<Entry> list) {
        if (!model.save(list)) { failure = "save_error"; return; }
        if (index < 0) page = (list.size()-1)/rows;
        editing = false;
        failure = "";
        clearAndInit();
    }

    private Text keyText() {
        return recording ? t("record") : key.isBlank() ? Text.translatable("mc.gui.unbound")
                : Text.literal(key.replace(",", " + "));
    }

    @Override protected void init() {
        int h = Math.min(292, height);
        layout(414, editing ? 190 : h);
        recording = false;
        inspected = null;
        int half = (span-4)/2;
        if (editing) {
            var first = field(80, 22, span-80, 48, name, t("name"), v -> { name=v; failure=""; });
            Runnable macro=()->client.setScreen(new MacroEditor(this,command,action,interval));
            if (command.startsWith("@") || command.contains("\n") || !action.equals("all")) {
                var summary=t("macro_"+action).getString()+" x"+command.lines().count();
                if(action.equals("interval")) summary+=" / "+interval+" GT";
                button(80,44,span-80,Text.literal(summary),macro).setTooltip(Tooltip.of(t("macro")));
            } else {
                field(80,44,span-150,256,command,t("command"),v->{command=v;failure="";});
                button(span-67,44,67,t("macro"),macro).setTooltip(Tooltip.of(t("macro_hint")));
            }
            setInitialFocus(first);
            capture = button(0, 66, half-61, keyText(), () -> {
                chord.clear(); recording=true; failure=""; setFocused(null); capture.setMessage(keyText());
            });
            button(half-58, 66, 58, Text.translatable("mc.gui.mode."+mode), () -> {
                mode = MODES.get((MODES.indexOf(mode)+1)%MODES.size());
                clearAndInit();
            }).setTooltip(Tooltip.of(t("command_mode")));
            var label = scope.equals("*") ? t("any") : scope.equals("single") ? t("single") :
                    scope.isEmpty() ? t("no_world") : Text.literal(scope.substring(scope.indexOf(':')+1));
            var scopeText = t("scope", label);
            button(half+4, 66, half, textRenderer.getWidth(scopeText) > half-6
                    ? Text.literal(textRenderer.trimToWidth(scopeText.getString(),half-16)+"...") : scopeText, () -> {
                scope = scope.equals("*") ? (CommandKeys.here().isEmpty() ? "single" : CommandKeys.here())
                        : scope.equals("single") ? "*" : "single";
                failure=""; clearAndInit();
            }).setTooltip(Tooltip.of(scopeText));
            button(0, 87, half, t("confirm", state(confirm)), () -> { confirm=!confirm; clearAndInit(); });
            button(half+4, 87, half, t("enabled", state(enabled)), () -> { enabled=!enabled; failure=""; clearAndInit(); });
            field(80,108,span-198,24,wheelPage,t("command_page"),v->{wheelPage=v;failure="";});
            button(span-115,108,21,Text.literal(">"),()->{
                var names = model.pages();
                wheelPage = names.get((names.indexOf(wheelPage.strip())+1)%names.size());
                failure=""; clearAndInit();
            }).setTooltip(Tooltip.of(t("command_next")));
            button(span-91,108,91,t("command_slot",slot==0 ? state(false) : Text.literal(""+slot)),()->{
                slot = slot>=model.slots()?0:slot+1;
                failure=""; clearAndInit();
            }).setTooltip(Tooltip.of(t("command_slot_hint",model.slots())));
            button(0, 167, half, t("save"), () -> save(false));
            button(half+4, 167, half, t("cancel"), this::close);
            return;
        }
        rows = Math.max(1,(h-69)/21);
        int last = Math.max(0,(model.entries().size()-1)/rows);
        page = Math.min(last, page);
        for (int n=0; n<rows && page*rows+n<model.entries().size(); n++) {
            int i=page*rows+n, y=42+21*n;
            var e=model.entries().get(i);
            button(span-95,y,48,t("edit"),()->edit(i)).setTooltip(Tooltip.of(Text.literal(e.preview())));
            button(span-44,y,44,t("delete"),()->client.setScreen(new ConfirmScreen(ok -> {
                client.setScreen(this);
                if (ok) { index=i; save(true); }
            }, t("delete"),Text.literal(e.name()))));
        }
        button(0,h-22,82,t("add"),()->edit(-1)).active=!model.invalid();
        button(span/2-52,h-22,24,Text.literal("<"),()->{page--; clearAndInit();}).active=page>0;
        button(span/2+28,h-22,24,Text.literal(">"),()->{page++; clearAndInit();}).active=page<last;
        button(span-72,h-22,72,net.minecraft.screen.ScreenTexts.DONE,this::close);
    }

    private Text state(boolean flag) { return Text.translatable(flag ? "mc.gui.on" : "mc.gui.off"); }

    @Override public void renderBackground(DrawContext ctx,int x,int y,float delta) {
        super.renderBackground(ctx,x,y,delta);
        if (!editing) {
            int h=Math.min(height,292);
            boolean failed=model.invalid() || !failure.isBlank();
            Text status=failed?t("save_error"):model.ready()?t("storage"):Text.translatable("mc.wheel.disabled");
            line(ctx,0,24,span,status.getString(),failed?RED:model.ready()?DIM:GOLD);
            line(ctx,span/2-16,h-18,35,""+(page+1),GOLD);
            for(int n=0; n<rows && page*rows+n<model.entries().size();n++) {
                int i=page*rows+n;
                var e=model.entries().get(i);
                boolean conflict=e.enabled() && model.conflict(e.key(),i);
                boolean hidden=e.slot()>model.slots();
                int color=!e.enabled()?DIM:conflict||hidden?RED:WHITE;
                line(ctx,0,46+21*n,span-205,(conflict?"! ":e.enabled()?"":"["+state(false).getString()+"] ")+e.name(),color);
                String placement=e.slot()==0 ? "" : e.page()+" #"+e.slot();
                String binding=e.key().replace(",", "+");
                if (!binding.isEmpty() && !placement.isEmpty()) placement+=" / ";
                line(ctx,span-202,46+21*n,104,placement+binding,color);
            }
        } else {
            line(ctx,0,26,77,t("name").getString(),DIM);
            line(ctx,0,48,77,t("command_label").getString(),DIM);
            line(ctx,0,112,77,t("command_page").getString(),DIM);
            String cmd=command.strip().replaceFirst("^/","");
            String note=recording ? "record_hint" : !failure.isBlank() ? failure :
                    enabled && !key.isBlank() && model.conflict(key,index) ? "conflict" :
                    slot>model.slots() ? "command_hidden" :
                    model.occupant(wheelPage.strip(),slot,index)>=0 ?
                            (index>=0 && model.entries().get(index).slot()>0?"command_will_swap":"command_taken") :
                    !action.equals("type") && !cmd.isBlank() && cmd.lines().anyMatch(c->!c.startsWith("@") && !CommandKeys.known(c)) ? "permission" : "command_route";
            line(ctx,0,129,span,note.equals("macro_line")?syntaxError:t(note).getString(),note.equals("command_route")||recording?DIM:RED);
            if (range!=null) line(ctx,0,142,span,range.getString(),rangeWarn?RED:GOLD);
            line(ctx,0,154,span,t("storage").getString(),DIM);
        }
    }

    /** Outlines the edited command while this screen is open: one command labelled, a macro's lines plainly. */
    @Override public void tick() {
        super.tick();
        var ranges=model.ranges();
        if (!editing) {
            // Only the current screen ticks, so this clears our own preview and nobody else's.
            ranges.preview(this,List.of(),List.of());
            inspected=null;
            range=null;
            return;
        }
        if (command.equals(inspected) && ++age%20!=0) return;
        inspected=command;
        var all=ranges.inspectAll(command);
        boolean single=!command.contains("\n") && MacroRanges.command(command)!=null;
        rangeWarn=all.stream().anyMatch(CommandRanges.Result::warns);
        range=single && !all.isEmpty() ? MacroRanges.summary(all.get(0)) : rangeWarn ? t("range_warning") : null;
        ranges.preview(this,single?List.of():all,single?all:List.of());
    }

    @Override public boolean keyPressed(int code,int scan,int mods) {
        if (!recording) return super.keyPressed(code,scan,mods);
        if (code==GLFW.GLFW_KEY_ESCAPE) recording=false;
        else if (code==GLFW.GLFW_KEY_BACKSPACE || code==GLFW.GLFW_KEY_DELETE) { key=""; recording=false; }
        else if (code>0) {
            String token=KeybindMulti.getStorageStringForKeyCode(code);
            if (token!=null && !token.isBlank()) chord.add(token);
        }
        capture.setMessage(keyText());
        return true;
    }

    @Override public boolean keyReleased(int code,int scan,int mods) {
        if (!recording) return super.keyReleased(code,scan,mods);
        if (chord.contains(KeybindMulti.getStorageStringForKeyCode(code))) {
            key=String.join(",",chord); recording=false; capture.setMessage(keyText());
        }
        return true;
    }

    @Override public boolean charTyped(char c,int mods) { return recording || super.charTyped(c,mods); }
    @Override public void close() {
        if (!editing) { super.close(); return; }
        editing=false; failure=""; clearAndInit();
    }
}
