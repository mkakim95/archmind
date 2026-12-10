package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.util.List;
import kz.kazdream.archmind.linking.LinkingContract;
import kz.kazdream.archmind.linking.application.ArchitectureResolverRegistry;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ArchitectureProjectionStartup {

    private static final Logger LOGGER = LoggerFactory.getLogger(ArchitectureProjectionStartup.class);

    private final JdbcClient jdbc;
    private final ArchitectureResolverRegistry registry;
    private final ArchitectureReconciliationJobStore jobs;
    private final ArchitectureReconciliationRequestPort requests;
    private final CanonicalResourceOrphanCleaner orphanCleaner;

    public ArchitectureProjectionStartup(
            JdbcClient jdbc,
            ArchitectureResolverRegistry registry,
            ArchitectureReconciliationJobStore jobs,
            ArchitectureReconciliationRequestPort requests,
            CanonicalResourceOrphanCleaner orphanCleaner) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.jobs = jobs;
        this.requests = requests;
        this.orphanCleaner = orphanCleaner;
    }

    /**
     * Runs once before any reconciliation job is claimed. Scheduling and the
     * readiness gate are the caller's concern, see
     * {@code ScheduledArchitectureProjectionStartup}.
     */
    @Transactional
    public void run() {
        synchronizeContract();
        int sweptResources = orphanCleaner.deleteAllOrphans();
        if (sweptResources > 0) {
            LOGGER.info(
                    "Removed {} canonical architecture resources left without interactions",
                    sweptResources);
        }
        int recovered = jobs.recoverLostRequests(java.time.Instant.now());
        if (recovered > 0) {
            LOGGER.warn("Recovered {} architecture reconciliation jobs", recovered);
        }
        List<ArchitectureReconciliationJobStore.RefreshCandidate> candidates =
                jobs.findResolverRefreshCandidates(LinkingContract.ANALYSIS_VERSION, registry.version());
        for (ArchitectureReconciliationJobStore.RefreshCandidate candidate : candidates) {
            requests.request(
                    candidate.serviceId(), candidate.indexedCommitId(), "RESOLVER_SET_CHANGED");
        }
    }

    private void synchronizeContract() {
        ContractRow database = jdbc.sql("""
                        SELECT analysis_contract_version, resolver_set_version
                        FROM architecture_projection_contract
                        WHERE id = 1
                        FOR UPDATE
                        """)
                .query((rs, rowNumber) -> new ContractRow(
                        rs.getInt("analysis_contract_version"),
                        rs.getString("resolver_set_version")))
                .single();
        if (database.analysisVersion() > LinkingContract.ANALYSIS_VERSION) {
            throw new IllegalStateException(
                    "architecture projection schema is newer than this application: database="
                            + database.analysisVersion()
                            + ", code=" + LinkingContract.ANALYSIS_VERSION);
        }
        if (database.analysisVersion() < LinkingContract.ANALYSIS_VERSION) {
            LOGGER.error(
                    "Architecture analysis contract changed from {} to {}; full repository reindex is required",
                    database.analysisVersion(), LinkingContract.ANALYSIS_VERSION);
            jdbc.sql("""
                            UPDATE architecture_projection_frontier
                            SET status = 'REINDEX_REQUIRED',
                                last_error = NULL,
                                updated_at = CURRENT_TIMESTAMP
                            """)
                    .update();
        }
        if (database.analysisVersion() != LinkingContract.ANALYSIS_VERSION
                || !database.resolverSetVersion().equals(registry.version())) {
            jdbc.sql("""
                            UPDATE architecture_projection_contract
                            SET analysis_contract_version = :analysisVersion,
                                resolver_set_version = :resolverVersion,
                                updated_at = CURRENT_TIMESTAMP
                            WHERE id = 1
                            """)
                    .param("analysisVersion", LinkingContract.ANALYSIS_VERSION)
                    .param("resolverVersion", registry.version())
                    .update();
        }
    }

    private record ContractRow(int analysisVersion, String resolverSetVersion) {}
}
