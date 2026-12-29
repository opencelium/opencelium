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

@Configuration(proxyBeanMethods = false)
class EngineConfig {

	@Bean
	JobMessageOpen jobMessageOpen(EngineKeys keys) {
		return new JobMessageOpen(keys);
	}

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
