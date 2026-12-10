package kz.kazdream.archmind.linking.domain;

/**
 * Breadth a stored fact family is read at during one reconciliation.
 *
 * <p>The two bands are independent: a resolver declares how much it needs of
 * its own service's facts and how much it needs of other services' facts
 * separately, because linking across repositories usually needs only enough of
 * a peer to recognize it, not everything the peer knows.
 */
public enum LinkingFactBand {

    /** Facts owned by the service being reconciled. */
    OWN,

    /** Facts owned by any other published service. */
    PEERS
}
