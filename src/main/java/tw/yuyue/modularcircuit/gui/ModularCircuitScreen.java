package tw.yuyue.modularcircuit.gui;

import fi.dy.masa.malilib.hotkeys.KeybindMulti;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.FeatureManager;
import tw.yuyue.modularcircuit.visual.VisualDisplay;
import tw.yuyue.modularcircuit.visual.Visuals;


import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public final class ModularCircuitScreen extends Screen {
    private enum Tab { ALL, VISUAL, FEATURES, TOOLS, FIXES, OTHER;
        String id() { return name().toLowerCase(Locale.ROOT); }
        static Tab of(Feature f) {
            for (Tab value : values()) if (value != ALL && value.id().equals(f.category())) return value;
            return OTHER;
        }
     }
    private record Binding(Feature feature, Text label, String value, String initial, Consumer<String> write) {}
    private record Row(Text label, Text hint, boolean modified, RowControls controls) {}
    private interface RowControls { int add(int y); }

    private final Screen parent;
    private final FeatureManager manager;
    private final List<Row> rows = new ArrayList<>();
    private final List<Binding> bindings = new ArrayList<>();
    private final Set<String> chord = new LinkedHashSet<>();
    private final Map<String, Integer> offsets = new HashMap<>();
    private final Map<Integer, Integer> labelWidths = new HashMap<>();
    private final Map<Integer, Setting<?>> colors = new HashMap<>();
    private Binding recording;
    private Tab tab = Tab.ALL;
    private static final List<String> GROUPS=List.of("all","combat","player","movement","inventory","building","display","system");
    private String group="all";

    // Other only lists features registered there. Features in another tab are not repeated in its groups.
    private static String section(Feature f) {
        return Tab.of(f)==Tab.OTHER ? f.subcategory() : "";
    }
    private boolean accepts(Feature f) {
        if(tab!=Tab.OTHER) return tab==Tab.ALL || tab==Tab.of(f);
        String section=section(f);
        return !section.isEmpty() && (group.equals("all") || group.equals(section));
    }
    private void sections(int span) {
        int w=span/4;
        for(int i=0;i<GROUPS.size();i++) {
            String key=GROUPS.get(i);
            Text title=t("section."+key);
            var control=button(left+i%4*w,68+i/4*20,w-2,
                    key.equals(group)?title.copy().formatted(Formatting.YELLOW):title,()->{
                        group=key;detail=null;
                    });
            control.active=!key.equals(group);
        }
    }
    private String query = "";
    private Feature detail;
    private boolean modifiedOnly, refresh, keyPage, searching, focusSearch;
    private int left, right, top, visible, scroll;
    private TextFieldWidget search;
    private static final int STEP = 20, H = 17, GOLD = 0xFFE09A, DIM = 0xA5BCCF;

    public ModularCircuitScreen(Screen parent, FeatureManager manager) {
        super(Text.literal("Modular Circuit"));
        this.parent = parent;
        this.manager = manager;
    }

    private static Text t(String key, Object... args) {
        return Text.translatable("mc.gui." + key, args);
    }

    private static Text state(boolean on) {
        return Text.translatable("mc.gui." + (on ? "on" : "off"))
                .formatted(on ? Formatting.GREEN : Formatting.RED);
    }

    private static Text name(Feature f) { return Text.translatable("mc.feature." + f.id() + ".name"); }
    private static Text category(String id) { return Text.translatable("mc.category." + id); }

    private ButtonWidget button(int x, int y, int w, Text label, Runnable run) {
        boolean trim = textRenderer.getWidth(label) > w - 6;
        Text shown = trim ? Text.literal(textRenderer.trimToWidth(label.getString(), w - 12) + "...") : label;
        ButtonWidget b = addDrawableChild(ButtonWidget.builder(shown, ignored -> {
            run.run();
            refresh = true;
        }).dimensions(x, y, w, H).build());
        if (trim) b.setTooltip(Tooltip.of(label));
        return b;
    }

    private String page() {
        return keyPage ? "keys" : tab==Tab.OTHER ? "other."+group : tab.id();
    }

    // Draw tiny icons on the GUI pixel grid, independent of resource-pack glyph coverage.
    private ButtonWidget icon(int x, int y, boolean gear, boolean selected, Text hint, Runnable run) {
        ButtonWidget b = addDrawableChild(new ButtonWidget(x, y, 18, H,
                Text.literal(gear ? "⚙" : "⌕"), ignored -> { run.run(); refresh = true; },
                text -> text.get()) {
            @Override public void drawMessage(DrawContext ctx, net.minecraft.client.font.TextRenderer font, int color) {
                int[] pixels = gear ? GEAR : SEARCH;
                for (int r = 0; r < pixels.length; r++)
                    for (int c = 0; c < 11; c++)
                        if ((pixels[r] & 1 << c) != 0)
                            ctx.fill(getX()+4+c, getY()+3+r, getX()+5+c, getY()+4+r, selected ? 0xFFFFDF70 : color);
            }
            @Override protected net.minecraft.text.MutableText getNarrationMessage() { return hint.copy(); }
        });
        b.setTooltip(Tooltip.of(hint));
        return b;
    }
    private static final int[] GEAR = {112,630,1022,508,1911,1911,1911,508,1022,630,112};
    private static final int[] SEARCH = {480,528,1032,1032,1032,1032,540,494,7,3,1};

    private void offset(int next) {
        offsets.put(page(), Math.max(0, Math.min(rows.size() - visible, next)));
        refresh = true;
    }

    @Override protected void init() {
        refresh = false;
        rows.clear();
        bindings.clear();
        labelWidths.clear();
        colors.clear();
        left = 10;
        right = Math.min(width - left, left + 506);
        int span = right - left;
        boolean grouped=!keyPage && tab==Tab.OTHER;
        top = grouped?110:70;
        visible = Math.max(1, (height - top - 26) / STEP);
        search = null;
        button(width - 96, 6, 86, t("master", state(manager.master())), () -> manager.setMaster(!manager.master()));
        bindings.add(new Binding(null, t("menuKey"), manager.menuKey(), FeatureManager.DEFAULT_MENU, manager::setMenuKey));
        bindings.add(new Binding(null, t("masterKey"), manager.masterKey(), FeatureManager.DEFAULT_MASTER, manager::setMasterKey));
        for (Feature f : manager.features())
            bindings.add(new Binding(f, name(f), manager.key(f), f.defaultKey(), v -> manager.setKey(f, v)));

        int x = left;
        for (Tab item : Tab.values()) {
            Text label = item == Tab.ALL ? t("all") : category(item.id());
            int w = textRenderer.getWidth(label) + 14;
            ButtonWidget part = button(x, 26, w, !keyPage && tab == item
                    ? label.copy().formatted(Formatting.YELLOW) : label, () -> {
                keyPage = false;
                tab = item;
                detail = null;
            });
            part.active = keyPage || tab != item;
            x += w + 3;
        }
        icon(left, 47, false, searching, t("search"), () -> {
            searching = !searching;
            focusSearch = searching;
            query = "";
            offsets.clear();
        });
        if (searching) {
            search = addDrawableChild(new TextFieldWidget(textRenderer, left+22, 48,
                    Math.min(span-134, 214), H-2, t("search")));
            search.setMaxLength(128);
            search.setText(query);
            search.setPlaceholder(t("search"));
            search.setChangedListener(value -> {
                query = value;
                offsets.clear();
                refresh = true;
            });
        }
        int filterX = searching ? left + Math.min(span-134, 214) + 26 : left + 21;
        Text filter = filter("modified", modifiedOnly);
        button(filterX, 47, Math.min(106, textRenderer.getWidth(filter)+12), filter, () -> {
            modifiedOnly = !modifiedOnly;
            offsets.clear();
        });

        if(grouped) sections(span);
        List<Feature> matches = new ArrayList<>();
        if (keyPage) {
            for (Binding bind : bindings) {
                boolean changed = bindingChanged(bind);
                if ((!modifiedOnly || changed) && matches(bind.label.getString()))
                    rows.add(new Row(bind.label, bind.label, changed, y -> keyControls(bind, y)));
            }
        } else {
            var ordered=new ArrayList<>(bindings);
            if (tab==Tab.VISUAL) ordered.sort(Comparator.comparingInt(b->
                    b.feature!=null && b.feature.id().equals("visual_mode") ? 0 : 1));
            for (Binding bind:ordered) {
                Feature f=bind.feature;
                if (f==null || !f.listed()) continue;
                Text desc=Text.translatable("mc.feature."+f.id()+".description");
                var children=bindings.stream().filter(b->b.feature!=null && f.id().equals(b.feature.parentId())).toList();
                boolean changed=manager.modified(f) || children.stream().anyMatch(b->manager.modified(b.feature));
                if (!accepts(f) || modifiedOnly && !changed) continue;
                boolean mainMatch=matches(name(f).getString()+" "+desc.getString()+" "+f.id());
                boolean nested=!query.isBlank() && (settingMatch(f) || children.stream().anyMatch(b->
                        matches(b.label.getString()+" "+b.feature.id()) || settingMatch(b.feature)));
                if (!mainMatch && !nested) continue;
                matches.add(f);
                Text hint=name(f).copy().append("\n").append(desc).append("\n")
                        .append(category(Tab.of(f).id())).append(" / "+f.id());
                rows.add(new Row(name(f),hint,changed,y->featureControls(f,bind,y,changed)));
                if (detail!=f && !nested) continue;
                boolean narrow=nested && detail!=f;
                if (f instanceof SettingsScreenProvider custom && !children.isEmpty()) {
                    rows.add(new Row(t("commands"),desc,false,y->{
                        button(right-120,y,120,t("open"),()->client.setScreen(custom.settingsScreen(this)));
                        return right-120;
                    }));
                }
                if (f.id().equals("signal_path")) {
                    for (String group:List.of("route","timing","appearance"))
                        addSettings(f,group,narrow);
                } else if (f.id().equals("visual_mode")) {
                    addSettings(f,"display_options",narrow);
                    addLayout((VisualDisplay)f,narrow);
                } else addSettings(f,"",narrow);
                for (var child:children) {
                    boolean childMatch=matches(child.label.getString()+" "+child.feature.id());
                    if (narrow && !childMatch && !settingMatch(child.feature)) continue;
                    rows.add(new Row(Text.literal("    ").append(child.label),
                            Text.translatable("mc.feature."+child.feature.id()+".description"),
                            bindingChanged(child),y->keyControls(child,y)));
                    addSettings(child.feature,"",narrow && !childMatch);
                }
            }
        }
        int bottom = height - 25;
        scroll = Math.min(offsets.getOrDefault(page(), 0), Math.max(0, rows.size() - visible));
        for (int i = scroll; i < Math.min(rows.size(), scroll + visible); i++) {
            int y = top + (i - scroll) * STEP;
            Row row = rows.get(i);
            int end = row.controls.add(y);
            labelWidths.put(y, end - left - 14);
        }
        if (!keyPage && matches.size() > 1)
            button(left, bottom, 94, t("resetPage"), () -> client.setScreen(new ConfirmScreen(ok -> {
                if (ok) matches.forEach(this::resetGroup);
                client.setScreen(this);
            }, t("confirm"), t("warning", matches.size())))).active = !matches.isEmpty();
        if (rows.size() > visible) {
            ButtonWidget prev = button(right - 211, bottom, 22, Text.literal("<"), () -> offset(scroll - visible));
            ButtonWidget next = button(right - 157, bottom, 22, Text.literal(">"), () -> offset(scroll + visible));
            prev.setTooltip(Tooltip.of(t("previous")));
            next.setTooltip(Tooltip.of(t("next")));
            prev.active = scroll > 0;
            next.active = scroll + visible < rows.size();
        }
        button(width - 134, bottom, 64, t(keyPage ? "back" : "keys"), () -> {
            keyPage = !keyPage;
            detail = null;
            query = "";
            modifiedOnly = false;
        });
        button(width - 67, bottom, 57, t("done"), () -> client.setScreen(parent));
    }

    private void resetGroup(Feature owner) {
        manager.reset(owner);
        for (var f:manager.features()) if (owner.id().equals(f.parentId())) manager.reset(f);
    }

    private Text label(Feature f,Setting<?> s) {
        return Text.translatable("mc.feature."+f.id()+"."+s.id());
    }
    private boolean settingMatch(Feature f) {
        if (f instanceof VisualDisplay && matches(t("hotbar_fields").getString())) return true;
        return f.settings().stream().anyMatch(s->!s.id().startsWith("line_") && !s.id().equals("layout")
                && matches(label(f,s).getString()+" "+s.id()));
    }
    private String group(String id) {
        return switch(id) {
            case "direction","live","budget","values","arrows","loops" -> "route";
            case "opacity","xray","background","local_opacity","local_xray","local_background" -> "appearance";
            default -> "timing";
        };
    }
    private void addSettings(Feature f,String group,boolean narrow) {
        boolean heading=!group.isEmpty();
        for (var s:f.settings()) {
            if (f.id().equals("visual_mode")) {
                if (s.id().startsWith("hud_") || s.id().startsWith("line_") || s.id().equals("layout")) continue;
            } else if (!group.isEmpty() && !group.equals(group(s.id()))) continue;
            Text label=label(f,s);
            if (narrow && !matches(label.getString()+" "+s.id())) continue;
            if (heading) {
                heading=false;
                Text title=t(group).copy().formatted(Formatting.AQUA);
                rows.add(new Row(title,title,false,y->right));
            }
            boolean unavailable=client.world!=null && client.getServer()==null &&
                    (f.id().equals("signal_path") && Set.of("order","lifetime","measured","micro","local_lifetime").contains(s.id())
                    || f.id().equals("tick_priority") && s.id().equals("queue"));
            boolean managed=Visuals.sharedRange(f) && VisualDisplay.managesRange()
                    && (s.id().equals("pointed") || s.id().equals("radius"));
            var reason=managed?t("managed_range"):t("local_only");
            rows.add(new Row(Text.literal("    ").append(label),unavailable || managed?reason:label,s.modified(),y->{
                if (!unavailable && !managed) return edit(f,s,label,y);
                var control=button(right-176,y,176,reason,()->{});
                control.setTooltip(Tooltip.of(reason));
                control.active=false;
                return right-176;
            }));
        }
    }

    private void addLayout(VisualDisplay display,boolean narrow) {
        boolean heading=true;
        for (String id:display.order()) {
            var field=display.field(id);
            var line=display.row(id);
            Text label=label(display,field);
            if (narrow && !matches(label.getString()+" "+field.id()+" "+t("hotbar_fields").getString())) continue;
            if (heading) {
                heading=false;
                rows.add(new Row(t("hotbar_fields"),t("layout_hint"),false,y->{
                    button(right-84,y,84,t("layout_reset"),display::resetLayout);
                    return right-84;
                }));
            }
            int index=display.order().indexOf(id);
            rows.add(new Row(Text.literal("  "+(index+1)+". ").append(label),t("layout_hint"),
                    field.modified() || line.modified(),y->{
                int x=right-161;
                var toggle=button(x,y,44,display.custom()?state(field.get()):t("smart"),()->{
                    field.parse(Boolean.toString(!field.get()));
                    manager.changed();
                });
                toggle.active=display.custom();
                toggle.setTooltip(Tooltip.of(t("custom_hint")));
                var row=button(x+46,y,63,t("line_"+line.get()),()->{
                    line.parse(line.choices().get((line.choices().indexOf(line.get())+1)%3));
                    manager.changed();
                });
                row.setTooltip(Tooltip.of(t("layout_hint")));
                for (int step:new int[]{-1,1}) {
                    var move=button(x+(step<0?111:137),y,24,Text.literal(step<0?"▲":"▼"),()->{
                        display.move(id,step);
                        if (step<0 && y==top || step>0 && y==top+(visible-1)*STEP) offset(scroll+step);
                    });
                    move.active=index+step>=0 && index+step<display.order().size();
                    move.setTooltip(Tooltip.of(t(step<0?"move_up":"move_down")));
                }
                return x;
            }));
        }
    }

    private boolean matches(String text) {
        return text.toLowerCase(Locale.ROOT).contains(query.strip().toLowerCase(Locale.ROOT));
    }

    private Text filter(String key, boolean on) {
        return Text.literal(on ? "[x] " : "[ ] ").append(t(key)).formatted(on ? Formatting.YELLOW : Formatting.WHITE);
    }

    private int keyControls(Binding bind, int y) {
        int start = right - (bind.feature == null ? 176 : 240);
        hotkey(bind, start, y, 120);
        if (bind.feature != null) modeButton(bind.feature, right - 117, y);
        button(right - 53, y, 53, t("reset"), () -> {
            bind.write.accept(bind.initial);
            if (bind.feature != null) manager.setMode(bind.feature, bind.feature.triggerModes().get(0));
        }).active = bindingChanged(bind);
        return start;
    }

    private boolean bindingChanged(Binding b) {
        return !b.initial.equals(b.value) || b.feature != null
                && !manager.mode(b.feature).equals(b.feature.triggerModes().get(0));
    }

    private void modeButton(Feature feature, int x, int y) {
        var modes = feature.triggerModes();
        String current = manager.mode(feature);
        var control = button(x, y, 61, t("mode." + current), () ->
                manager.setMode(feature, modes.get((modes.indexOf(current)+1)%modes.size())));
        control.active = modes.size() > 1;
        control.setTooltip(Tooltip.of(t("mode_hint." + current)));
    }

    private void hotkey(Binding bind, int x, int y, int w) {
        String used = bindings.stream().filter(other -> other != bind && !bind.value.isBlank()
                && FeatureManager.sameKeys(bind.value, other.value)).map(other -> other.label.getString()).collect(Collectors.joining(", "));
        if (manager.usedByCommand(bind.value))
            used = (used.isEmpty() ? "" : used + ", ") + Text.translatable("mc.feature.command_keys.name").getString();
        Text key = bind.value.isBlank() ? t("unbound") : Text.literal(bind.value.replace(",", " + "));
        ButtonWidget b = button(x, y, w, used.isEmpty() ? key : Text.literal("! ").append(key).formatted(Formatting.RED),
                () -> { recording = bind; chord.clear(); });
        if (!used.isEmpty()) b.setTooltip(Tooltip.of(t("conflict", used)));
    }

    private int featureControls(Feature f, Binding bind, int y, boolean changed) {
        int keyWidth = Math.min(137, Math.max(41, (right - left) - 328));
        int x = right - 194 - keyWidth;
        ButtonWidget action;
        if (f instanceof ToggleFeature) {
            action = button(x, y, 50, state(manager.enabled(f)), () -> manager.setEnabled(f, !manager.enabled(f)));
        } else {
            action = button(x, y, 50, t(f instanceof ActionFeature ? "open" : "hold"), () -> manager.trigger(f));
            action.active = f instanceof ActionFeature && manager.master() && (!f.requiresWorld() || client.world != null);
            if (!manager.master()) action.setTooltip(Tooltip.of(t("paused")));
            else if (f.requiresWorld() && client.world == null) action.setTooltip(Tooltip.of(t("world")));
        }
        hotkey(bind, x + 53, y, keyWidth);
        modeButton(f, right - 139, y);
        ButtonWidget settings = icon(right - 75, y, true, detail == f, t("settings"), () -> {
            if (f instanceof SettingsScreenProvider custom && bindings.stream().noneMatch(b->b.feature!=null && f.id().equals(b.feature.parentId()))) {
                client.setScreen(custom.settingsScreen(this));
                return;
            }
            detail = detail == f ? null : f;
            if (detail != null) {
                int index = (y - top) / STEP + scroll;
                offsets.put(page(),index);
            }
        });
        settings.active = f instanceof SettingsScreenProvider || !f.settings().isEmpty();
        button(right-55,y,18,Text.literal("!").formatted(Formatting.YELLOW),
                () -> client.setScreen(new FeatureHelp(this,f,bind.value)))
                .setTooltip(Tooltip.of(t("help",name(f))));
        ButtonWidget reset = button(right - 35, y, 35, t("reset"), () -> resetGroup(f));
        reset.active = changed;
        reset.setTooltip(Tooltip.of(t("reset")));
        return x;
    }

    private int edit(Feature owner, Setting<?> s, Text label, int y) {
        ButtonWidget reset = button(right - 53, y, 53, t("reset"), () -> {
            s.reset();
            manager.changed();
        });
        reset.active = s.modified();
        List<String> choices = s.choices();
        int x = right - 176;
        if (!choices.isEmpty()) {
            Text value = s.type() == Setting.Type.BOOLEAN ? state(Boolean.parseBoolean(s.text())) :
                    Text.translatableWithFallback("mc.feature." + owner.id() + "." + s.id() + "." + s.text(), s.text());
            button(x, y, 120, value, () -> {
                s.parse(choices.get((choices.indexOf(s.text()) + 1) % choices.size()));
                manager.changed();
            });
        } else {
            boolean color = s.type() == Setting.Type.COLOR;
            if (color) colors.put(y, s);
            TextFieldWidget field = addDrawableChild(new TextFieldWidget(textRenderer,
                    x + (color ? 19 : 1), y + 1, color ? 100 : 118, H-2, label));
            field.setMaxLength(Math.max(4096, s.text().length()));
            field.setText(s.text());
            field.setChangedListener(value -> {
                boolean valid = s.parse(value);
                if (valid) manager.changed();
                reset.active = !valid || s.modified();
                field.setEditableColor(valid ? 0xE0E0E0 : 0xFF7777);
                field.setTooltip(valid ? null : Tooltip.of(t("invalid")));
            });
        }
        return x;
    }

    @Override public void tick() {
        if (refresh && recording == null) {
            boolean hadFocus = search != null && search.isFocused();
            int cursor = hadFocus ? search.getCursor() : 0;
            clearAndInit();
            if ((hadFocus || focusSearch) && search != null) {
                focusSearch = false;
                setInitialFocus(search);
                search.setCursor(cursor, false);
            }
        }
    }

    @Override public void close() {
        if (detail != null) {
            detail = null;
            refresh = true;
        } else if (keyPage) { keyPage = false; refresh = true; }
        else client.setScreen(parent);
    }

    @Override public void removed() {
        recording = null;
        manager.save();
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (recording == null) return super.keyPressed(key, scan, mods);
        if (key == GLFW.GLFW_KEY_ESCAPE) recording = null;
        else if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) finishRecording("");
        else if (key > 0) {
            String token = KeybindMulti.getStorageStringForKeyCode(key);
            if (token != null && !token.isBlank()) chord.add(token);
        }
        return true;
    }

    @Override public boolean keyReleased(int key, int scan, int mods) {
        if (recording == null) return super.keyReleased(key, scan, mods);
        if (!chord.isEmpty() && chord.contains(KeybindMulti.getStorageStringForKeyCode(key)))
            finishRecording(String.join(",", chord));
        return true;
    }

    private void finishRecording(String keys) {
        recording.write.accept(keys);
        recording = null;
        refresh = true;
    }

    @Override public boolean charTyped(char c, int mods) {
        return recording != null || super.charTyped(c, mods);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (recording != null) {
            recording = null;
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (recording != null || vertical == 0 || rows.size() <= visible) return false;
        offset(scroll - (int) Math.signum(vertical));
        return true;
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        if (client.world == null) super.renderBackground(ctx, mx, my, delta);
        ctx.fill(0, 0, width, height, 0xA6000000);
        ctx.drawTextWithShadow(textRenderer, title, left, 10, 0xFFFFFF);
        if (keyPage) ctx.drawTextWithShadow(textRenderer, t("keys"), left + 94, 10, GOLD);
        if (rows.isEmpty()) ctx.drawCenteredTextWithShadow(textRenderer, t("empty"), width / 2, top + 6, DIM);
        for (int i = scroll; i < Math.min(rows.size(), scroll + visible); i++) {
            Row row = rows.get(i);
            int y = top + (i - scroll) * STEP;
            boolean hover = my >= y && my < y + H && mx >= left && mx < right;
            if (hover || row.label.getString().startsWith("    "))
                ctx.fill(left, y, right, y + H, hover ? 0x38FFFFFF : 0x74000000);
            if (colors.containsKey(y)) {
                int rgb = Integer.parseInt(colors.get(y).text().substring(1, 7), 16);
                ctx.fill(right - 175, y + 3, right - 161, y + 17, 0xFF000000 | rgb);
            }
            int limit = labelWidths.get(y);
            String value = row.label.getString();
            if (textRenderer.getWidth(value) > limit)
                value = textRenderer.trimToWidth(value, limit - 10) + "...";
            ctx.drawTextWithShadow(textRenderer, value, left + 3, y + 4, row.modified ? GOLD : 0xEFF5FF);
            if (hover && mx < left + limit + 14 && recording == null) setTooltip(row.hint);
        }
        if (rows.size() > visible) {
            int px = right - 173;
            ctx.drawCenteredTextWithShadow(textRenderer, Integer.toString(scroll + 1), px, height - 21, GOLD);
        }
        if (!manager.master() && width > 400) ctx.drawTextWithShadow(textRenderer, t("paused"), left+105, height-21, DIM);
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        super.render(ctx, mx, my, delta);
        if (recording != null) {
            ctx.fill(0, 0, width, height, 0xED0B1523);
            ctx.drawCenteredTextWithShadow(textRenderer, recording.label, width / 2, height / 2 - 29, DIM);
            Text keys = chord.isEmpty() ? t("recording") : Text.literal(String.join(" + ", chord));
            ctx.drawCenteredTextWithShadow(textRenderer, keys, width / 2, height / 2 - 9, GOLD);
            ctx.drawTextWrapped(textRenderer, t("record"), left, height / 2 + 15, right - left, 0xFFFFFF);
        }
    }
}
