package kz.kazdream.archmind.linking.infrastructure.scheduling;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
class LinkingSchedulingConfiguration {

    static final String SCHEDULER = "linkingTaskScheduler";

    /**
     * One poll drains up to {@code archmind.linking.max-jobs-per-poll} jobs
     * synchronously, so on the shared application scheduler a long reconciliation
     * queue would hold that thread and stall indexing and embedding polling behind
     * it. Linking runs on its own scheduler instead.
     *
     * <p>The pool is fixed at one thread on purpose: the worker claims a single job
     * at a time and rejects concurrent entry, so a second thread would only spin on
     * an empty claim. The one-time startup scan shares the thread, which is the
     * intended order because the poll claims nothing until that scan has run.
     *
     * <p>{@code defaultCandidate = false} keeps this scheduler out of by-type
     * resolution. Spring Boot backs off its own {@code taskScheduler} as soon as any
     * {@code TaskScheduler} bean is a default candidate, which would push every other
     * scheduled task onto this single linking thread and silently ignore
     * {@code spring.task.scheduling.pool.size} — the opposite of the intent here.
     */
    @Bean(name = SCHEDULER, defaultCandidate = false)
    ThreadPoolTaskScheduler linkingTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("archmind-linking-");
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        return scheduler;
    }
}
