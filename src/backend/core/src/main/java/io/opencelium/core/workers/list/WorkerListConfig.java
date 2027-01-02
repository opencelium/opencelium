package io.opencelium.core.workers.list;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class WorkerListConfig {

	@Bean
	HeartbeatReader heartbeatReader(WorkerService workers) {
		return new HeartbeatReader(workers::keep);
	}

}
