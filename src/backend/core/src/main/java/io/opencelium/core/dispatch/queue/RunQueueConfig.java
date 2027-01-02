package io.opencelium.core.dispatch.queue;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.intake.RunIntake;

@Configuration(proxyBeanMethods = false)
class RunQueueConfig {

	/** The threads must not keep the JVM alive, and a turn must take no value of the thread that starts it. */
	@Bean
	RunQueue runQueue(RunQueuesRepository runQueues, SecondStartRule rule, RunJobs jobs, RunPlaces places, RunTurn turn,
			QueueSignal signal, TenantRunner tenantRunner, RunIntake engine) {
		return new RunQueue(runQueues, rule, jobs, places, engine::canWrite, turn, signal, tenantRunner,
				Thread.ofVirtual().name("run-queue-", 0).inheritInheritableThreadLocals(false).factory());
	}

}
