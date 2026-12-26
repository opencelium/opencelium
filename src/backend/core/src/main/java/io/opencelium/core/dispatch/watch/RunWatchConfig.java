package io.opencelium.core.dispatch.watch;

import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.intake.RunIntake;

/** Makes the watch of the open runs of this process, its timer, and the planned stop of these runs. */
@Configuration(proxyBeanMethods = false)
class RunWatchConfig {

	/** The work of a tenant has a virtual thread of its own, because it can wait for the database for a long time. */
	@Bean
	RunWatch runWatch(OpenRunRecords records, TenantRunner tenantRunner, JobMessageTransport transport,
			RunIntake engine) {
		return new RunWatch(records, tenantRunner, transport,
				cutOff -> engine.stopOpenRuns(cutOff::contains, ProcessStopReason.DATABASE_LOST),
				Thread.ofVirtual().name("run-watch-", 0).factory());
	}

	/** The rounds have 1 daemon thread, so the timer never keeps the JVM alive. */
	@Bean
	RunWatchTimer runWatchTimer(RunWatch watch) {
		return new RunWatchTimer(watch, () -> new ScheduledThreadPoolExecutor(1,
				Thread.ofPlatform().name("run-watch").daemon().factory()));
	}

	/** The last writes of a tenant have a virtual thread of their own, as in the watch. It does not keep the JVM alive. */
	@Bean
	PlannedStop plannedStop(RunIntake engine, OpenRunRecords records, TenantRunner tenantRunner) {
		return new PlannedStop(engine, new LastStates(records, tenantRunner,
				Thread.ofVirtual().name("run-last-states-", 0).factory(), System::nanoTime));
	}

}
