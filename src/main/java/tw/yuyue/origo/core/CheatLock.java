package tw.yuyue.origo.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * The password lock on the cheat restriction (user decision): only a chat command with the right password turns the
 * restriction off or on. Depends on: the JDK's PBKDF2 and SHA-256 only. Used by: FeatureManager (the saved state)
 * and Origo (the chat command).
 * The source is public, so nothing here may reveal the password or the command: the command is kept as a SHA-256
 * fingerprint, and the password as a salted PBKDF2-HMAC-SHA256 key (600,000 rounds) of which only the SHA-256 is kept.
 * The derived key itself is what the config stores once the restriction is off, so editing the config cannot lift it
 * and the password never touches the disk.
 * Risk: this guards against reading the source, the JAR and the config, not against someone who changes the code and
 * builds the mod again; no check that runs only on the player's computer can stop that. A short or common password
 * can be guessed offline from the fingerprint, which is why the owner's tool asks for a long one.
 */
public final class CheatLock {
    // The two lines below are written by the owner's private password tool (it finds them by the names SALT and
    // VERIFIER); empty values mean no password is set and nothing unlocks.
    static final String SALT = "2c4b05545a9f86bc9f9620476d30894a";
    static final String VERIFIER = "ead750d23eee41143f382c2db7df0acea40192e8a39e0f0e288ab60cb09abd23";
    static final int ROUNDS = 600_000;
    /** SHA-256 of the command words in lower case, one space between them and no slash. */
    static final String PHRASE = "29bfd33e918e0fc2d2afb969dc62b56d89a508485daed3351be6c823863917b9";
    private static final int KEY_BYTES = 32;

    /** The lock the mod ships with. */
    public static final CheatLock PRODUCT = new CheatLock(hex(SALT), hex(VERIFIER), ROUNDS);

    private final byte[] salt, verifier;
    private final int rounds;

    /** A lock from its salt, the SHA-256 of the derived key, and the PBKDF2 round count; tests make their own. */
    public CheatLock(byte[] salt, byte[] verifier, int rounds) {
        this.salt = salt.clone();
        this.verifier = verifier.clone();
        this.rounds = rounds;
    }

    /** Whether a password is set; without one no key proves and the restriction stays on. */
    public boolean set() { return salt.length >= 16 && verifier.length == KEY_BYTES && rounds > 0; }

    /**
     * The key for a password when it is the right one, else null. Slow on purpose (hundreds of milliseconds), so
     * callers run it off the render thread. The password's characters are wiped before returning.
     */
    public byte[] open(char[] password) {
        try {
            if (!set() || password.length == 0) return null;
            byte[] key = derive(password, salt, rounds);
            return proves(key) ? key : null;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    /** Whether a key, as open returned it, belongs to this lock. Compares in constant time. */
    public boolean proves(byte[] key) {
        return set() && key != null && key.length == KEY_BYTES && MessageDigest.isEqual(sha256(key), verifier);
    }

    /**
     * The command words of a chat line when they are the lock's command: the line split on spaces, the first two
     * words (slash removed, case ignored) checked against the fingerprint. Null for any other line.
     */
    public static String[] command(String line) {
        if (line == null || !line.startsWith("/")) return null;
        String[] words = line.substring(1).trim().split("\\s+");
        if (words.length < 2) return null;
        byte[] typed = sha256((words[0] + " " + words[1]).toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        return MessageDigest.isEqual(typed, hex(PHRASE)) ? words : null;
    }

    /**
     * Whether a line (with its slash) is the lock's command, with or without its arguments. Used where the command
     * must not be treated as an unknown one: the chat box's suggestions, macro steps, ranges and usage hints.
     */
    public static boolean isCommand(String line) {
        return command(line) != null;
    }

    /** PBKDF2-HMAC-SHA256 of a password (encoded as UTF-8 by the JDK) into a 32 byte key. */
    static byte[] derive(char[] password, byte[] salt, int rounds) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, rounds, KEY_BYTES * 8);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2WithHmacSHA256 is part of every Java runtime", e);
        } finally {
            spec.clearPassword();
        }
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }

    private static byte[] hex(String text) { return HexFormat.of().parseHex(text); }
}
