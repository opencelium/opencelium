package io.opencelium.core.monitoring.record;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.monitoring.RunEndListener;
import io.opencelium.core.tenant.TenantRunner;

@Configuration(proxyBeanMethods = false)
class MonitoringConfig {

	@Bean
	EngineReports runReports(RunRepository runs, OpenRuns openRuns, TenantRunner tenantRunner, Clock clock,
			RunEndListener ends) {
		return new EngineReports(runs, openRuns, tenantRunner, clock,
				Thread.ofVirtual().name("run-record-", 0).factory(), ends);
	}

}
