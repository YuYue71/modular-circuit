package tw.yuyue.modularcircuit.editor;

import tw.yuyue.modularcircuit.api.FeatureRegistrar;

/**
 * Where a data editor's panel sits once the player moved it (user decision: all three editors drag like the quick
 * panels), and how tall the player pulled it (user decision: longer to show more at once). A left press on the
 * panel's title row grabs it, the pointer moves it, the release keeps the place for later sessions (FeatureManager,
 * general.editorPlaces); a right press on the title row puts it back in the editor's own place. The bottom edge works
 * the same way for the height (general.editorHeights); a right press there gives the panel back its own height,
 * which shrinks to its rows. A kept place is clamped into the window every frame, so a smaller window or a larger
 * GUI scale never leaves the panel out of reach; the panel clamps a kept height to the window itself.
 * Depends on: FeatureRegistrar (place, setPlace, height, setHeight). Used by: BlockDataEditor, EntityDataEditor,
 * ItemDataEditor. Render thread only.
 */
final class PanelPlace {
    /** Least of the panel kept inside the window below its top edge, so the title row can always be grabbed. */
    static final int KEEP = 30;

    private final FeatureRegistrar registrar;
    private final String id;
    /** Lowest height a pull leaves: the header, three rows and the footer. */
    static final int MIN_HEIGHT = 100;

    /** The place while a move runs, saved only on release; null when none runs. */
    private int[] moving;
    private double grabX, grabY;
    /** The height while a pull runs, saved only on release; 0 when none runs. */
    private int sizing;
    private double grabBottom;

    PanelPlace(FeatureRegistrar registrar, String id) {
        this.registrar = registrar;
        this.id = id;
    }

    /** The moved place, the one being dragged first; null for the editor's own place. */
    private int[] at() { return moving != null ? moving : registrar.place(id); }

    boolean custom() { return at() != null; }

    /** The panel's left edge: the moved place kept in the window, or auto. */
    int x(int auto, int w, int sw) {
        int[] at = at();
        return at == null ? auto : Math.max(0, Math.min(at[0], sw - w));
    }

    /** The panel's top edge: the moved place kept in the window, or auto. */
    int y(int auto, int sh) {
        int[] at = at();
        return at == null ? auto : Math.max(0, Math.min(at[1], sh - KEEP));
    }

    /** A press on the title row at the panel's current corner: left grabs, right puts the panel back. */
    void press(double mx, double my, int button, int px, int py) {
        if (button == 0) {
            moving = new int[] {px, py};
            grabX = mx - px;
            grabY = my - py;
        } else if (button == 1) {
            moving = null;
            registrar.setPlace(id, null);
        }
    }

    boolean moving() { return moving != null; }

    /** The pointer during a move: the corner follows it. */
    void drag(double mx, double my) {
        if (moving == null) return;
        moving[0] = (int) Math.round(mx - grabX);
        moving[1] = (int) Math.round(my - grabY);
    }

    /** The end of a move: the place is kept, clamped as it was last drawn. */
    void release(int px, int py) {
        if (moving == null) return;
        moving = null;
        registrar.setPlace(id, new int[] {Math.max(0, px), Math.max(0, py)});
    }

    /** The height the player pulled the panel to, the one being pulled first; 0 for the panel's own. */
    int height() { return sizing > 0 ? sizing : registrar.height(id); }

    /** A press on the bottom edge of a panel at py, ph tall: left starts a pull, right gives it back its own height. */
    void pressEdge(double my, int button, int py, int ph) {
        if (button == 0) {
            sizing = Math.max(MIN_HEIGHT, ph);
            grabBottom = py + ph - my;
        } else if (button == 1) {
            sizing = 0;
            registrar.setHeight(id, 0);
        }
    }

    boolean sizing() { return sizing > 0; }

    /** The pointer during a pull: the bottom edge follows it. */
    void pull(double my, int py) {
        if (sizing > 0) sizing = Math.max(MIN_HEIGHT, (int) Math.round(my + grabBottom - py));
    }

    /** The end of a pull: the height is kept as the panel was last drawn. */
    void endPull(int ph) {
        if (sizing <= 0) return;
        sizing = 0;
        registrar.setHeight(id, Math.max(MIN_HEIGHT, ph));
    }

    /** A move or pull cut off (screen closed, feature off): nothing is kept. */
    void cancel() {
        moving = null;
        sizing = 0;
    }
}
