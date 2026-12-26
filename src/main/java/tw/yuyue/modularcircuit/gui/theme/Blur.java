package tw.yuyue.modularcircuit.gui.theme;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.PostEffectProcessor;
import net.minecraft.util.Identifier;
import org.slf4j.LoggerFactory;

/**
 * Frosted backdrop: blurs whatever was drawn before the screen (world and HUD) with the vanilla blur
 * program, using assets/modular_circuit/shaders/post/glass.json. Render thread only.
 * Risk: shader packs or a broken resource pack can make the post effect fail. Any failure disables
 * blur for the rest of the session and the theme falls back to an opaque tint.
 */
public final class Blur {
    private static PostEffectProcessor processor;
    private static int width, height;
    private static boolean failed;
    /** Off when the player disabled it in the screen header. */
    public static boolean enabled = true;

    private Blur() {}

    /** Blurs the main framebuffer in place and rebinds it for further GUI drawing. Returns whether it ran. */
    public static boolean apply(float delta) {
        var client = MinecraftClient.getInstance();
        if (!enabled || failed || client.world == null) return false;
        try {
            var main = client.getFramebuffer();
            if (processor == null) {
                processor = new PostEffectProcessor(client.getTextureManager(), client.getResourceManager(), main,
                        new Identifier("modular_circuit", "shaders/post/glass.json"));
                width = height = -1;
            }
            if (width != main.textureWidth || height != main.textureHeight) {
                width = main.textureWidth;
                height = main.textureHeight;
                processor.setupDimensions(width, height);
            }
            processor.render(delta);
            main.beginWrite(true);
            return true;
        } catch (Exception | LinkageError e) {
            failed = true;
            close();
            LoggerFactory.getLogger("Modular Circuit").warn("GUI blur unavailable, using a plain backdrop", e);
            return false;
        }
    }

    public static void close() {
        if (processor != null) processor.close();
        processor = null;
    }
}
