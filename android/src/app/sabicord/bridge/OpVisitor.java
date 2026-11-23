package app.sabicord.bridge;

/** Receives the ops of a batch as {@link OpWalker} reads them. Offsets point into {@link Batch#bytes()}. */
public interface OpVisitor {
    default void create(int id, String type, int propsStart) {}

    default void update(int id) {}

    /**
     * A prop value. {@code at} is the first byte after the tag. Values inside arrays carry their array's prop; values
     * inside objects carry their own key. {@code topLevel} is false for both.
     */
    default void value(Batch batch, int node, int prop, int tag, int at, boolean topLevel) {}

    /** The end of a create or update's props block, so the block {@code [propsStart, end)} can be cloned. */
    default void propsEnd(int node, int end) {}

    default void children(int parent, int[] ids) {}

    /** Ids inserted by a childEdits op. */
    default void inserted(int parent, int[] ids) {}

    default void deleted(int[] ids) {}

    /** The whole batch was read. Visitors may append ops here. Not called when parsing stopped early. */
    default void end(Batch batch) {}
}
