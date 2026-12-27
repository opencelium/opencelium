package io.opencelium.core.dispatch.queue;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.tenant.TenantRunner;

/** Makes the queue of the waiting runs with its threads. */
@Configuration(proxyBeanMethods = false)
class RunQueueConfig {

	/**
	 * The looks and each turn have a virtual thread of their own, because they can wait for the database for a long time. A
	 * virtual thread does not keep the JVM alive, and it takes no value of the thread that starts it.
	 */
	@Bean
	RunQueue runQueue(RunService runs, RunJobs jobs, RunPlaces places, RunTurn turn, QueueSignal signal,
			TenantRunner tenantRunner, OpenCeliumProperties properties) {
		return new RunQueue(runs, jobs, places, turn, signal, tenantRunner, properties.deploymentMode(),
				Thread.ofVirtual().name("run-queue-", 0).inheritInheritableThreadLocals(false).factory());
	}

}
