package kz.kazdream.archmind.linking.application.port.in;

/** The startup scan has finished checking the stored projection contract. */
@FunctionalInterface
public interface ProjectionStartupPort {
    boolean startupScanCompleted();
}
