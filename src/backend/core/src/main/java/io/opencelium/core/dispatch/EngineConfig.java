package io.opencelium.core.dispatch;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.engine.RunIntake;
import io.opencelium.execution.engine.RunPreparation;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.transport.LocalTransport;

/**
 * The engine that runs in the process of core, and the transport to it. Core makes these objects itself, because it
 * implements their 2 contracts: the keys of the engine, and the reports of the runs.
 */
@Configuration(proxyBeanMethods = false)
class EngineConfig {

	@Bean
	JobMessageOpen jobMessageOpen(EngineKeys keys) {
		return new JobMessageOpen(keys);
	}

	/**
	 * Each run has a virtual thread of its own, so the start of a workflow does not wait for the examination of it. The
	 * reports go to the run records through {@link WaitingRunReports}, so that a run gives back its space at its end.
	 */
	@Bean
	RunIntake runIntake(JobMessageOpen jobMessages, RunReports runRecords, WaitingRuns waitingRuns, Clock clock,
			RunPreparation preparation) {
		return new RunIntake(jobMessages, new WaitingRunReports(waitingRuns, runRecords), clock, preparation,
				Thread.ofVirtual().name("run-", 0).factory());
	}

	@Bean
	JobMessageTransport jobMessageTransport(RunIntake intake) {
		return new LocalTransport(intake);
	}

}
