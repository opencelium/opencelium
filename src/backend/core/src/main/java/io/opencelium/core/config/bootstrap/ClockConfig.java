package io.opencelium.core.config.bootstrap;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public final class ClockConfig {

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

}
