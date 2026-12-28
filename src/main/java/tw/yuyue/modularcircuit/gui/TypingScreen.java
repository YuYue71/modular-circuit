package tw.yuyue.modularcircuit.gui;

/**
 * A tool screen whose own text fields can have the keyboard while the screen is open (the block data editor's).
 * While typing() holds, ModularCircuit leaves the tool key and the master key to the field: a letter typed into it
 * does not close the screen or switch the mod off, and in hold mode releasing the key keeps the screen open; the
 * next press of the key, once no field has the keyboard, closes it. Used by: ModularCircuit (tool screen handling), ClickGuiScreen.
 */
public interface TypingScreen {
    boolean typing();
}
