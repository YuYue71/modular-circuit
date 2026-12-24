package tw.yuyue.modularcircuit.visual;

import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;

/** Passive microTiming text adapter. A matching line is not proof of server time or origin. */
final class TisLog {
    private static final int LIMIT=2048;
    private static final Pattern HEADER=Pattern.compile("\\[[^\\]]{1,64} -?[0-9]{1,19} @ [^\\]]{1,128}\\] ------------");
    private static final Pattern EVENT=Pattern.compile("(?:  ){0,10}# \\[[^\\]]{1,128}\\] .+ \\$(?: \\+[0-9]{1,10}x)?");
    private static final Pattern UNSAFE=Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\u00a7]");

    static void install() {
        ClientReceiveMessageEvents.GAME.register((message,overlay)->{
            if(overlay || !EventTrace.receiving()) return;
            // Drop hover data, click actions and styling before handing text to the timeline.
            var line=parse(message.asTruncatedString(LIMIT+1));
            if(line!=null) EventTrace.tis(line);
        });
    }

    static String parse(String text) {
        if(text==null || text.isEmpty() || text.length()>LIMIT) return null;
        if(!text.startsWith("[") && !text.startsWith("#") && !text.startsWith("  ")) return null;
        if(UNSAFE.matcher(text).find()) return null;
        if(!HEADER.matcher(text).matches() && !EVENT.matcher(text).matches()) return null;
        if(text.length()<=240) return text;
        int end=Character.isHighSurrogate(text.charAt(236))?236:237;
        return text.substring(0,end)+"...";
    }
}
