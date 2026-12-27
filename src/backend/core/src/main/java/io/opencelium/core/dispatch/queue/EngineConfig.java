package io.opencelium.core.dispatch.queue;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.engine.intake.RunExecution;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.engine.intake.RunPreparation;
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
	 * Each run has a virtual thread of its own, so the turn of a run does not wait for the examination by the engine or for
	 * the run. Each branch of a Parallel has one too. The reports of the engine also give the places of the runs back.
	 */
	@Bean
	RunIntake runIntake(JobMessageOpen jobMessages, RunReports runRecords, RunPlaces places, QueueSignal signal,
			Clock clock, RunPreparation preparation, RunExecution execution) {
		return new RunIntake(jobMessages, new ReportsWithPlaces(runRecords, places, signal), clock, preparation, execution,
				Thread.ofVirtual().name("run-", 0).factory());
	}

	@Bean
	JobMessageTransport jobMessageTransport(RunIntake intake) {
		return new LocalTransport(intake);
	}

}
