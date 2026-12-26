package tw.yuyue.modularcircuit.play.note;

import java.util.List;
import java.util.Locale;

/**
 * The 16 note block instruments of Minecraft 1.20.4, in the order of its Instrument enum, with the MIDI key that note
 * 0 sounds (Minecraft Wiki ranges: harp F#3-F#5, so note 0 of harp is MIDI 54). Percussion has a nominal key only.
 * Mob heads are left out: they ignore the note (NoteBlock.playNote) and cannot be tuned.
 * Pure Java on purpose (no Minecraft classes), so songs parse and fit in unit tests; Notebot maps a voice to the
 * game's Instrument through id(), which equals Instrument.asString().
 * Depends on: nothing.
 */
public enum Voice {
    HARP("harp", 54, true),
    BASEDRUM("basedrum", 30, false),
    SNARE("snare", 53, false),
    HAT("hat", 57, false),
    BASS("bass", 30, true),
    FLUTE("flute", 66, true),
    BELL("bell", 78, true),
    GUITAR("guitar", 42, true),
    CHIME("chime", 78, true),
    XYLOPHONE("xylophone", 78, true),
    IRON_XYLOPHONE("iron_xylophone", 54, true),
    COW_BELL("cow_bell", 66, true),
    DIDGERIDOO("didgeridoo", 30, true),
    BIT("bit", 54, true),
    BANJO("banjo", 54, true),
    PLING("pling", 54, true);

    /** Notes a note block cycles through: 0-24. */
    public static final int NOTES = 25;
    private static final Voice[] NBS = {HARP, BASS, BASEDRUM, SNARE, HAT, GUITAR, FLUTE, BELL, CHIME, XYLOPHONE,
            IRON_XYLOPHONE, COW_BELL, DIDGERIDOO, BIT, BANJO, PLING};

    private final String id;
    private final int base;
    private final boolean pitched;

    Voice(String id, int base, boolean pitched) { this.id = id; this.base = base; this.pitched = pitched; }

    /** The name Minecraft uses (Instrument.asString()) and song files write. */
    public String id() { return id; }
    /** MIDI key of note 0; note n sounds base() + n. Nominal for percussion. */
    public int base() { return base; }
    /** False for the three drums, whose key is not a musical pitch: they are never moved to another voice. */
    public boolean pitched() { return pitched; }
    /** True when the MIDI key lies in this voice's 25 notes. */
    public boolean covers(int midiKey) { return midiKey >= base && midiKey < base + NOTES; }

    /** The voice with this id (case ignored), or null. */
    public static Voice byId(String id) {
        if (id == null) return null;
        String key = id.toLowerCase(Locale.ROOT);
        for (Voice v : values()) if (v.id.equals(key)) return v;
        return null;
    }

    /** Note Block Studio's vanilla instrument index 0-15, or null for a custom instrument. */
    public static Voice nbs(int index) { return index >= 0 && index < NBS.length ? NBS[index] : null; }

    /**
     * Voices to try, in order, when a note of this voice lies outside its range (see Fit): the closest sound first,
     * then the rest by how often they suit a melody. Percussion has none.
     */
    public List<Voice> fallbacks() {
        return switch (this) {
            case HARP, PLING, BANJO -> List.of(GUITAR, FLUTE, BASS, BELL, CHIME, XYLOPHONE, DIDGERIDOO);
            case GUITAR -> List.of(BASS, HARP, FLUTE, BELL);
            case BASS -> List.of(DIDGERIDOO, GUITAR, HARP, FLUTE, BELL);
            case DIDGERIDOO -> List.of(BASS, GUITAR, HARP, FLUTE);
            case FLUTE -> List.of(BIT, HARP, BELL, GUITAR, BASS);
            case BIT -> List.of(FLUTE, HARP, BELL, GUITAR, BASS);
            case COW_BELL -> List.of(BELL, IRON_XYLOPHONE, HARP, GUITAR);
            case IRON_XYLOPHONE -> List.of(XYLOPHONE, BELL, HARP, GUITAR, BASS);
            case BELL, CHIME, XYLOPHONE -> List.of(FLUTE, IRON_XYLOPHONE, HARP, GUITAR, BASS);
            case BASEDRUM, SNARE, HAT -> List.of();
        };
    }
}
