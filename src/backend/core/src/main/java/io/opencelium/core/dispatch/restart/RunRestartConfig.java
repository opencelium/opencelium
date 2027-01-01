package io.opencelium.core.dispatch.restart;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.dispatch.queue.RunPlaces;
import io.opencelium.core.dispatch.queue.TenantsWithRuns;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.intake.RunIntake;

@Configuration(proxyBeanMethods = false)
class RunRestartConfig {

	@Bean
	RunRestart runRestart(RunIntake engine, RunService runs, OpenRunRecords records, RunPlaces places,
			TenantsWithRuns tenantsWithRuns, TenantRunner tenantRunner) {
		return new RunRestart(engine, runs, records, places, tenantsWithRuns, tenantRunner,
				Thread.ofVirtual().name("run-restart-", 0).factory());
	}

}
