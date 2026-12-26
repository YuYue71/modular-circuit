package tw.yuyue.modularcircuit.gui;

import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.*;

/**
 * Short localized description of the command argument under the cursor in the macro editor, chosen by the
 * argument's type (block position with ~ and ^, entity selector, block, item, text, numbers with their range).
 * The type objects come from the client's command tree (the server's tree as it sent it), so the mapping is by
 * class, never by name: class names are obfuscated outside the dev environment. Types it does not know get a
 * generic line. Language keys: mc.ui.arg_ plus the kind returned by kind(), and for commands mc.ui.cmd_<root>[_<literal>] (UsageText.descriptionKeys).
 * Depends on: UsageText, Brigadier and net.minecraft.command.argument types. Client thread only.
 */
final class ArgumentHelp {
    private ArgumentHelp() {}

    /** The description lines for every argument node that can follow the cursor position, empty when only keywords can. */
    static String describe(CommandNode<CommandSource> parent) {
        var parts = new ArrayList<String>();
        for (var child : parent.getChildren()) {
            if (!(child instanceof ArgumentCommandNode<CommandSource, ?> argument)) continue;
            var type = argument.getType();
            parts.add(UsageText.describe(argument.getName(), I18n.translate("mc.ui.arg_" + kind(type)), range(type)));
        }
        return UsageText.join(parts, 170);
    }

    /**
     * The help line of the command being typed (the macro editor's second line). It joins, with " | ":
     * - what the command does: the description of the first-level subcommand typed or under the cursor, else the
     *   command's, from mc.ui.cmd_<root>_<literal> and mc.ui.cmd_<root>, or for gamerule the vanilla gamerule.<name>
     *   text; unknown commands, Carpet's for one, have none;
     * - what may follow: the argument types, else the keywords from the tree (sorted, cut with a count), else for a
     *   finished command (its last word a keyword with nothing after it) that it is complete.
     * nodes are the parsed nodes of the command under the cursor, at the cursor in the input, next the node whose
     * children may follow and complete whether the cursor follows a finished keyword, which is complete when nothing can come after it. Names come from the
     * client's command tree, so every command a server or mod adds gets the keyword line.
     */
    static String help(List<ParsedCommandNode<CommandSource>> nodes, int at, CommandNode<CommandSource> next, boolean exact) {
        // A redirecting node (execute's run, as, at) continues with the children of its target, as Brigadier parses it.
        if (next.getRedirect() != null) next = next.getRedirect();
        var parts = new ArrayList<String>();
        String about = about(nodes, at);
        if (!about.isEmpty()) parts.add(about);
        String follow = describe(next);
        if (follow.isEmpty()) {
            var words = new ArrayList<String>();
            for (var child : next.getChildren()) if (child instanceof LiteralCommandNode<CommandSource>) words.add(child.getName());
            follow = UsageText.keywords(words, 90);
        }
        if (follow.isEmpty() && exact && next.getChildren().isEmpty()) follow = I18n.translate("mc.ui.cmd_complete");
        if (!follow.isEmpty()) parts.add(follow);
        return UsageText.join(parts, 400);
    }

    /** The description of the typed root command and its first-level literal; "" when the language file has none. */
    private static String about(List<ParsedCommandNode<CommandSource>> nodes, int at) {
        var typed = new ArrayList<CommandNode<CommandSource>>();
        for (var n : nodes) if (n.getRange().getStart() < at) typed.add(n.getNode());
        if (typed.isEmpty() || !(typed.get(0) instanceof LiteralCommandNode)) return "";
        String root = typed.get(0).getName();
        String literal = typed.size() > 1 && typed.get(1) instanceof LiteralCommandNode ? typed.get(1).getName() : null;
        if (literal != null && UsageText.keyPart(root).equals("gamerule")) {
            String key = "gamerule." + literal;
            if (I18n.hasTranslation(key))
                return I18n.translate(key) + (I18n.hasTranslation(key + ".description") ? ": " + I18n.translate(key + ".description") : "");
        }
        for (String key : UsageText.descriptionKeys(root, literal))
            if (I18n.hasTranslation(key)) return I18n.translate(key);
        return "";
    }

    /** Language key suffix of an argument type; "other" for types without their own text. */
    static String kind(ArgumentType<?> type) {
        if (type instanceof BlockPosArgumentType) return "block_pos";
        if (type instanceof Vec3ArgumentType) return "vec3";
        if (type instanceof Vec2ArgumentType) return "vec2";
        if (type instanceof ColumnPosArgumentType) return "column_pos";
        if (type instanceof RotationArgumentType) return "rotation";
        if (type instanceof AngleArgumentType) return "angle";
        if (type instanceof EntityArgumentType) return "entity";
        if (type instanceof GameProfileArgumentType) return "profile";
        if (type instanceof ScoreHolderArgumentType) return "score_holder";
        if (type instanceof BlockStateArgumentType) return "block";
        if (type instanceof BlockPredicateArgumentType) return "block_predicate";
        if (type instanceof ItemStackArgumentType) return "item";
        if (type instanceof ItemPredicateArgumentType) return "item_predicate";
        if (type instanceof StringArgumentType string) return switch (string.getType()) {
            case SINGLE_WORD -> "word";
            case QUOTABLE_PHRASE -> "phrase";
            case GREEDY_PHRASE -> "greedy";
        };
        if (type instanceof IntegerArgumentType) return "int";
        if (type instanceof LongArgumentType) return "long";
        if (type instanceof DoubleArgumentType || type instanceof FloatArgumentType) return "decimal";
        if (type instanceof BoolArgumentType) return "bool";
        if (type instanceof TextArgumentType || type instanceof StyleArgumentType) return "json_text";
        if (type instanceof MessageArgumentType) return "message";
        if (type instanceof NbtCompoundArgumentType) return "nbt";
        if (type instanceof NbtPathArgumentType) return "nbt_path";
        if (type instanceof NbtElementArgumentType) return "nbt_value";
        if (type instanceof IdentifierArgumentType || type instanceof RegistryEntryArgumentType
                || type instanceof RegistryKeyArgumentType || type instanceof RegistryPredicateArgumentType
                || type instanceof RegistryEntryPredicateArgumentType) return "identifier";
        if (type instanceof TimeArgumentType) return "time";
        if (type instanceof DimensionArgumentType) return "dimension";
        if (type instanceof GameModeArgumentType) return "gamemode";
        if (type instanceof ScoreboardObjectiveArgumentType) return "objective";
        if (type instanceof TeamArgumentType) return "team";
        if (type instanceof ColorArgumentType) return "color";
        if (type instanceof NumberRangeArgumentType) return "number_range";
        if (type instanceof UuidArgumentType) return "uuid";
        if (type instanceof EntityAnchorArgumentType) return "anchor";
        if (type instanceof SwizzleArgumentType) return "axes";
        if (type instanceof ItemSlotArgumentType) return "slot";
        if (type instanceof CommandFunctionArgumentType) return "function";
        return "other";
    }

    /** The bounds of a numeric argument as UsageText.range reads them, "" for other types or an unbounded number. */
    private static String range(ArgumentType<?> type) {
        if (type instanceof IntegerArgumentType n)
            return UsageText.range(BigDecimal.valueOf(n.getMinimum()), BigDecimal.valueOf(n.getMaximum()),
                    BigDecimal.valueOf(Integer.MIN_VALUE), BigDecimal.valueOf(Integer.MAX_VALUE));
        if (type instanceof LongArgumentType n)
            return UsageText.range(BigDecimal.valueOf(n.getMinimum()), BigDecimal.valueOf(n.getMaximum()),
                    BigDecimal.valueOf(Long.MIN_VALUE), BigDecimal.valueOf(Long.MAX_VALUE));
        if (type instanceof DoubleArgumentType n)
            return UsageText.range(BigDecimal.valueOf(n.getMinimum()), BigDecimal.valueOf(n.getMaximum()),
                    BigDecimal.valueOf(-Double.MAX_VALUE), BigDecimal.valueOf(Double.MAX_VALUE));
        if (type instanceof FloatArgumentType n)
            return UsageText.range(single(n.getMinimum()), single(n.getMaximum()), single(-Float.MAX_VALUE), single(Float.MAX_VALUE));
        return "";
    }

    /** A float as its shortest decimal text, so 0.1f stays 0.1 and not 0.10000000149011612. */
    private static BigDecimal single(float value) { return new BigDecimal(Float.toString(value)); }
}
