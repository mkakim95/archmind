package kz.kazdream.archmind.linking.domain;

/**
 * How much of a stored fact is read: nothing, its identity and attributes, or
 * its identity together with every evidence source that supports it.
 *
 * <p>Evidence is the dominant cost of a fact query and the only part that is
 * needed just for the facts an interaction is actually built from. Declaring
 * {@link #IDENTITY} keeps a lookup index affordable across an installation;
 * evidence for the confirmed subset is loaded afterwards by identifier.
 */
public enum LinkingFactDetail {

    /** Not read at all. */
    NONE,

    /** Identity and attributes only, without evidence. */
    IDENTITY,

    /** Identity, attributes, and every supporting evidence source. */
    FULL;

    public boolean reads() {
        return this != NONE;
    }

    public boolean carriesEvidence() {
        return this == FULL;
    }

    public LinkingFactDetail widest(LinkingFactDetail other) {
        if (other == null) {
            throw new IllegalArgumentException("linking fact detail must not be null");
        }
        return compareTo(other) >= 0 ? this : other;
    }
}
