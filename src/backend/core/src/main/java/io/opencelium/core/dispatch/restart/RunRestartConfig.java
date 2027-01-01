package io.opencelium.core.dispatch.restart;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.dispatch.queue.RunPlaces;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.intake.RunIntake;

@Configuration(proxyBeanMethods = false)
class RunRestartConfig {

	@Bean
	RunRestart runRestart(RunIntake engine, RunService runs, RunPlaces places, TenantRunner tenantRunner) {
		return new RunRestart(engine, runs, places, tenantRunner,
				Thread.ofVirtual().name("run-restart-", 0).factory());
	}

}
