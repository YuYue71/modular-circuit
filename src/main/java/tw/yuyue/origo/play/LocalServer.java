package tw.yuyue.origo.play;

import net.minecraft.client.MinecraftClient;
import net.minecraft.server.MinecraftServer;

/**
 * The game's own integrated server (singleplayer, or a LAN world it hosts), for features that ask it where the
 * client alone knows less: the data editors, container search and player names. The mod has no server component:
 * every feature works from the client alone, and on a remote server these lookups answer that there is none.
 * Depends on: MinecraftClient. Used by: BlockDataSession, EntityDataSession, EntityRiding,
 * ContainerSearch, PlayerNames, ServerOwners.
 */
public final class LocalServer {
    private LocalServer() {}

    /** Whether the client plays on its own integrated server. */
    public static boolean available() {
        var client = MinecraftClient.getInstance();
        return client.player != null && client.isIntegratedServerRunning();
    }

    /**
     * The integrated server the client plays on, or null on a remote server. Helpers such as the container search,
     * which only reads, and editor.LocalEntities, which also changes entities, post work to it with MinecraftServer.execute and hand the answer back with
     * MinecraftClient.execute; nothing outside the server thread may touch its worlds directly.
     */
    public static MinecraftServer integrated() {
        var client = MinecraftClient.getInstance();
        return client.player != null && client.isIntegratedServerRunning() ? client.getServer() : null;
    }
}
