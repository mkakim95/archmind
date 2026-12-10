package kz.kazdream.archmind.linking.domain;

/**
 * How much of one generic fact type a resolver reads, per band.
 *
 * <p>Scope and detail are not independent axes: the same type is usually needed
 * in full for the service being reconciled and only as an identity index for
 * its peers. Declaring a detail level per band expresses that directly, and
 * makes the cost of a declaration visible where it is written.
 */
public record LinkingFactRequirement(LinkingFactDetail own, LinkingFactDetail peers) {

    private static final LinkingFactRequirement NONE =
            new LinkingFactRequirement(LinkingFactDetail.NONE, LinkingFactDetail.NONE);

    public LinkingFactRequirement {
        if (own == null || peers == null) {
            throw new IllegalArgumentException("linking fact detail must not be null");
        }
    }

    public static LinkingFactRequirement of(LinkingFactDetail own, LinkingFactDetail peers) {
        return new LinkingFactRequirement(own, peers);
    }

    /** Reads the reconciled service's own facts only, at the given detail. */
    public static LinkingFactRequirement ownOnly(LinkingFactDetail own) {
        return new LinkingFactRequirement(own, LinkingFactDetail.NONE);
    }

    public static LinkingFactRequirement none() {
        return NONE;
    }

    public LinkingFactDetail detail(LinkingFactBand band) {
        if (band == null) {
            throw new IllegalArgumentException("linking fact band must not be null");
        }
        return band == LinkingFactBand.OWN ? own : peers;
    }

    public boolean reads(LinkingFactBand band) {
        return detail(band).reads();
    }

    public boolean isEmpty() {
        return !own.reads() && !peers.reads();
    }

    /** Per-band union, keeping the widest detail either side asked for. */
    public LinkingFactRequirement widest(LinkingFactRequirement other) {
        if (other == null) {
            throw new IllegalArgumentException("linking fact requirement must not be null");
        }
        return new LinkingFactRequirement(own.widest(other.own()), peers.widest(other.peers()));
    }
}
