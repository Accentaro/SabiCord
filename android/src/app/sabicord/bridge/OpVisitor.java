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

    /** A complete top-level prop. Batch-local word references cannot be replayed in another batch. */
    default void valueEnd(Batch batch, int node, int prop, int tag, int at, int end, boolean portable) {}

    /** The end of a create or update's props block, so the block {@code [propsStart, end)} can be cloned. */
    default void propsEnd(int node, int end) {}

    default void children(int parent, int[] ids) {}

    default void childEditsStart(int parent, int at) {}

    default void childEdit(int parent, int keep, int delete, int[] ids) {}

    default void childEditsEnd(Batch batch, int parent, int start, int end) {}

    /** Ids inserted by a childEdits op. */
    default void inserted(int parent, int[] ids) {}

    default void deleted(int[] ids) {}

    default void root(int id) {}

    default void motion(Batch batch, int start, int end) {}

    /** The whole batch was read. Visitors may append ops here. Not called when parsing stopped early. */
    default void end(Batch batch) {}
}
