package tw.yuyue.origo.sequence;

/** Client-thread view of the vanilla block prediction sequence in this world. */
public interface ActionReceipt {
    int origo$sent();
    int origo$acknowledged();
}
