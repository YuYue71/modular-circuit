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

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public final class ModularCircuitScreen extends Screen {
    private enum Tab { ALL, CATEGORY, KEYS, GENERAL }
    private record Binding(Text label, String value, String initial, Consumer<String> write) {}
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
    private String category = "", query = "";
    private Feature detail;
    private boolean enabledOnly, modifiedOnly, refresh;
    private int left, right, top, visible, scroll;
    private TextFieldWidget search;
    private static final int STEP = 24, GOLD = 0xFFE09A, DIM = 0xA5BCCF;

    public ModularCircuitScreen(Screen parent, FeatureManager manager) {
        super(t("title"));
        this.parent = parent;
        this.manager = manager;
    }

    private static Text t(String key, Object... args) {
        return Text.translatable("mc.gui." + key, args);
    }

    private static Text state(boolean on) {
        return Text.translatable("mc.gui." + (on ? "on" : "off"))
                .formatted(on ? Formatting.GREEN : Formatting.GRAY);
    }

    private static Text name(Feature f) { return Text.translatable("mc.feature." + f.id() + ".name"); }
    private static Text category(String id) { return Text.translatable("mc.category." + id); }

    private ButtonWidget button(int x, int y, int w, Text label, Runnable run) {
        boolean trim = textRenderer.getWidth(label) > w - 6;
        Text shown = trim ? Text.literal(textRenderer.trimToWidth(label.getString(), w - 12) + "...") : label;
        ButtonWidget b = addDrawableChild(ButtonWidget.builder(shown, ignored -> {
            run.run();
            refresh = true;
        }).dimensions(x, y, w, 20).build());
        if (trim) b.setTooltip(Tooltip.of(label));
        return b;
    }

    private String page() {
        return detail != null ? "detail/" + detail.id() : tab == Tab.CATEGORY ? "category/" + category : tab.name();
    }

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
        left = Math.max(8, (width - 630) / 2);
        right = width - left;
        int span = right - left;
        top = detail != null ? 55 : tab == Tab.GENERAL ? 56 : 82;
        visible = Math.max(1, (height - top - 32) / STEP);
        search = null;
        button(right - 100, 6, 100, t("master", state(manager.master())), () -> manager.setMaster(!manager.master()));
        bindings.add(new Binding(t("menuKey"), manager.menuKey(), FeatureManager.DEFAULT_MENU, manager::setMenuKey));
        bindings.add(new Binding(t("masterKey"), manager.masterKey(), FeatureManager.DEFAULT_MASTER, manager::setMasterKey));
        for (Feature f : manager.features())
            bindings.add(new Binding(name(f), manager.key(f), f.defaultKey(), v -> manager.setKey(f, v)));

        if (detail == null) {
            int w = (span - 9) / 4;
            List<String> categories = manager.features().stream().map(Feature::category).distinct().toList();
            if (!categories.isEmpty() && !categories.contains(category)) category = categories.get(0);
            for (Tab item : Tab.values()) {
                Text label = item == Tab.CATEGORY && !category.isEmpty()
                        ? category(category).copy().append(" >") : t(item.name().toLowerCase(Locale.ROOT));
                int x = left + item.ordinal() * (w + 3);
                ButtonWidget b = button(x, 31, item == Tab.GENERAL ? right - x : w,
                        item == tab ? label.copy().formatted(Formatting.YELLOW) : label, () -> {
                    if (item == Tab.CATEGORY && tab == item)
                        category = categories.get((categories.indexOf(category) + 1) % categories.size());
                    tab = item;
                });
                b.active = item != Tab.CATEGORY || !categories.isEmpty();
            }
            if (tab != Tab.GENERAL) {
                search = addDrawableChild(new TextFieldWidget(textRenderer, left + 1, 57,
                        span - 159, 18, t("search")));
                search.setMaxLength(128);
                search.setText(query);
                search.setPlaceholder(t("search"));
                search.setChangedListener(value -> {
                    query = value;
                    offsets.clear();
                    refresh = true;
                });
                button(right - 154, 56, 75, filter("enabled", enabledOnly), () -> {
                    enabledOnly = !enabledOnly;
                    offsets.clear();
                });
                button(right - 76, 56, 76, filter("modified", modifiedOnly), () -> {
                    modifiedOnly = !modifiedOnly;
                    offsets.clear();
                });
            }
        }

        List<Feature> matches = new ArrayList<>();
        if (tab == Tab.GENERAL || tab == Tab.KEYS) {
            for (Binding bind : bindings.subList(0, 2)) {
                boolean changed = !bind.initial.equals(bind.value);
                if (tab == Tab.GENERAL || (!enabledOnly && (!modifiedOnly || changed) && matches(bind.label.getString())))
                    rows.add(new Row(bind.label, bind.label, changed, y -> keyControls(bind, y)));
            }
        }
        if (tab != Tab.GENERAL) {
            int index = 2;
            for (Feature f : manager.features()) {
                Binding bind = bindings.get(index++);
                Text desc = Text.translatable("mc.feature." + f.id() + ".description");
                if (detail != null) {
                    if (detail != f) continue;
                } else if ((tab == Tab.CATEGORY && !category.equals(f.category()))
                        || (enabledOnly && (!(f instanceof ToggleFeature) || !manager.enabled(f)))
                        || (modifiedOnly && !manager.modified(f))
                        || !matches(name(f).getString() + " " + desc.getString() + " " + f.id())) continue;
                matches.add(f);
                Text hint = name(f).copy().append("\n").append(desc).append("\n")
                        .append(category(f.category())).append(" / " + f.id());
                rows.add(new Row(name(f), hint, manager.modified(f),
                        y -> tab == Tab.KEYS ? keyControls(bind, y) : featureControls(f, bind, y)));
                if (detail != null) for (Setting<?> s : f.settings()) {
                    Text label = Text.translatable("mc.feature." + f.id() + "." + s.id());
                    rows.add(new Row(label, label, s.modified(), y -> edit(s, label, y)));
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
        if (detail == null && (tab == Tab.ALL || tab == Tab.CATEGORY))
            button(left, bottom, 94, t("resetPage"), () -> client.setScreen(new ConfirmScreen(ok -> {
                if (ok) matches.forEach(manager::reset);
                client.setScreen(this);
            }, t("confirm"), t("warning", matches.size())))).active = !matches.isEmpty();
        if (rows.size() > visible) {
            ButtonWidget prev = button(right - 151, bottom, 22, Text.literal("<"), () -> offset(scroll - visible));
            ButtonWidget next = button(right - 92, bottom, 22, Text.literal(">"), () -> offset(scroll + visible));
            prev.setTooltip(Tooltip.of(t("previous")));
            next.setTooltip(Tooltip.of(t("next")));
            prev.active = scroll > 0;
            next.active = scroll + visible < rows.size();
        }
        button(right - 66, bottom, 66, t(detail == null ? "done" : "back"), this::close);
    }

    private boolean matches(String text) {
        return text.toLowerCase(Locale.ROOT).contains(query.strip().toLowerCase(Locale.ROOT));
    }

    private Text filter(String key, boolean on) {
        return Text.literal(on ? "[x] " : "[ ] ").append(t(key)).formatted(on ? Formatting.YELLOW : Formatting.WHITE);
    }

    private int keyControls(Binding bind, int y) {
        hotkey(bind, right - 176, y, 120);
        button(right - 53, y, 53, t("reset"), () -> bind.write.accept(bind.initial)).active = !bind.value.equals(bind.initial);
        return right - 176;
    }

    private void hotkey(Binding bind, int x, int y, int w) {
        String used = bindings.stream().filter(other -> other != bind && !bind.value.isBlank()
                && bind.value.equalsIgnoreCase(other.value)).map(other -> other.label.getString()).collect(Collectors.joining(", "));
        Text key = bind.value.isBlank() ? t("unbound") : Text.literal(bind.value.replace(",", " + "));
        ButtonWidget b = button(x, y, w, used.isEmpty() ? key : Text.literal("! ").append(key).formatted(Formatting.RED),
                () -> { recording = bind; chord.clear(); });
        if (!used.isEmpty()) b.setTooltip(Tooltip.of(t("conflict", used)));
    }

    private int featureControls(Feature f, Binding bind, int y) {
        int keyWidth = Math.min(126, (right - left) / 5);
        int x = right - 118 - keyWidth;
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
        ButtonWidget settings = button(right - 62, y, 29, Text.literal("..."), () -> detail = f);
        settings.setTooltip(Tooltip.of(t("settings")));
        settings.active = detail == null && !f.settings().isEmpty();
        ButtonWidget reset = button(right - 30, y, 30, Text.literal("R"), () -> manager.reset(f));
        reset.active = manager.modified(f);
        reset.setTooltip(Tooltip.of(t("reset")));
        return x;
    }

    private int edit(Setting<?> s, Text label, int y) {
        ButtonWidget reset = button(right - 53, y, 53, t("reset"), () -> {
            s.reset();
            manager.changed();
        });
        reset.active = s.modified();
        List<String> choices = s.choices();
        int x = right - 176;
        if (!choices.isEmpty()) {
            Text value = s.type() == Setting.Type.BOOLEAN ? state(Boolean.parseBoolean(s.text())) :
                    Text.translatableWithFallback("mc.feature." + detail.id() + "." + s.id() + "." + s.text(), s.text());
            button(x, y, 120, value, () -> {
                s.parse(choices.get((choices.indexOf(s.text()) + 1) % choices.size()));
                manager.changed();
            });
        } else {
            boolean color = s.type() == Setting.Type.COLOR;
            if (color) colors.put(y, s);
            TextFieldWidget field = addDrawableChild(new TextFieldWidget(textRenderer,
                    x + (color ? 19 : 1), y + 1, color ? 100 : 118, 18, label));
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
            if (hadFocus && search != null) {
                setInitialFocus(search);
                search.setCursor(cursor, false);
            }
        }
    }

    @Override public void close() {
        if (detail != null) {
            detail = null;
            refresh = true;
        } else client.setScreen(parent);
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
        super.renderBackground(ctx, mx, my, delta);
        ctx.fillGradient(left - 6, 0, right + 6, height, 0xF0152334, 0xF00A101C);
        ctx.fill(left - 6, 0, right + 6, 2, 0xFFFFCD76);
        ctx.drawTextWithShadow(textRenderer, title, left, 12, GOLD);
        if (right - left > 360)
            ctx.drawTextWithShadow(textRenderer, "0.1.0", left + textRenderer.getWidth(title) + 7, 12, DIM);
        if (detail != null)
            ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(
                    name(detail).getString() + " / " + t("option").getString(), right - left), left, 36, GOLD);
        if (rows.isEmpty()) ctx.drawCenteredTextWithShadow(textRenderer, t("empty"), width / 2, top + 6, DIM);
        for (int i = scroll; i < Math.min(rows.size(), scroll + visible); i++) {
            Row row = rows.get(i);
            int y = top + (i - scroll) * STEP;
            boolean hover = my >= y && my < y + 20 && mx >= left && mx < right;
            ctx.fill(left, y, right, y + 20, hover ? 0xFF314861 : 0xFF1D2E41);
            ctx.fill(left, y, left + 2, y + 20, row.modified ? 0xFFFFCD76 : 0xFF466480);
            if (colors.containsKey(y)) {
                int rgb = Integer.parseInt(colors.get(y).text().substring(1, 7), 16);
                ctx.fill(right - 175, y + 3, right - 161, y + 17, 0xFF000000 | rgb);
            }
            int limit = labelWidths.get(y);
            String value = row.label.getString();
            if (textRenderer.getWidth(value) > limit)
                value = textRenderer.trimToWidth(value, limit - 10) + "...";
            ctx.drawTextWithShadow(textRenderer, value, left + 7, y + 6, row.modified ? GOLD : 0xEFF5FF);
            if (hover && mx < left + limit + 14 && recording == null) setTooltip(row.hint);
        }
        int y = height - 19;
        int start = left + ((detail == null && (tab == Tab.ALL || tab == Tab.CATEGORY)) ? 101 : 0);
        int end = right - (rows.size() > visible ? 156 : 70);
        if (rows.size() > visible)
            ctx.drawCenteredTextWithShadow(textRenderer, Integer.toString(scroll + 1), right - 110, y, GOLD);
        Text count = manager.master() ? t("active", manager.features().stream().filter(manager::active).count()) : t("paused");
        String info = rows.size() + "  /  " + count.getString();
        if (textRenderer.getWidth(info) <= end - start)
            ctx.drawTextWithShadow(textRenderer, info, start, y, DIM);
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
