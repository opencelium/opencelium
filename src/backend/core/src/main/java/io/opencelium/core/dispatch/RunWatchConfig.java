package io.opencelium.core.dispatch;

import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.TenantRunner;

/** Makes the watch of the open runs of this process, and its timer. */
@Configuration(proxyBeanMethods = false)
class RunWatchConfig {

	/** The work of a tenant has a virtual thread of its own, because it can wait for the database for a long time. */
	@Bean
	RunWatch runWatch(OpenRunRecords records, TenantRunner tenantRunner, JobMessageTransport transport) {
		return new RunWatch(records, tenantRunner, transport, Thread.ofVirtual().name("run-watch-", 0).factory());
	}

	/** The rounds have 1 daemon thread, so the timer never keeps the JVM alive. */
	@Bean
	RunWatchTimer runWatchTimer(RunWatch watch) {
		return new RunWatchTimer(watch, () -> new ScheduledThreadPoolExecutor(1,
				Thread.ofPlatform().name("run-watch").daemon().factory()));
	}

}
