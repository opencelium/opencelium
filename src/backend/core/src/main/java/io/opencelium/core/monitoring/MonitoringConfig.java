package io.opencelium.core.monitoring;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.transport.RunReports;
import io.opencelium.core.tenant.TenantRunner;

/** Makes the object that takes the reports of the engine. */
@Configuration(proxyBeanMethods = false)
class MonitoringConfig {

	/** Each write of a run record has a virtual thread of its own, because it can wait for the database for a long time. */
	@Bean
	RunReports runReports(RunRepository runs, OpenRuns openRuns, TenantRunner tenantRunner, Clock clock) {
		return new EngineReports(runs, openRuns, tenantRunner, clock,
				Thread.ofVirtual().name("run-record-", 0).factory());
	}

}
