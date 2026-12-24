package tw.yuyue.modularcircuit.net;

import java.util.List;
import net.minecraft.util.Identifier;

/** Shared by the client JAR and the optional server JAR. Keep ids stable. */
public final class Protocol {
    private Protocol() {}
    /** Server to client: granted capability ids, one string each. */
    public static final Identifier CAPS = new Identifier("modular_circuit", "caps");
    /** Client to server: capability id, enabled flag, one numeric parameter. */
    public static final Identifier STATE = new Identifier("modular_circuit", "state");
    public static final int VERSION = 1;
    public static final List<String> CAPABILITIES =
            List.of("flight", "elytra_cruise", "trident_boost", "dry_riptide", "velocity");
}
