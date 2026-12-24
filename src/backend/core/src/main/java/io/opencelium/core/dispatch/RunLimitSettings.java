package io.opencelium.core.dispatch;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The installation settings with the limits of a run: for the execution data, and for the calculation of an expression.
 * A path that a node reads can find a large body, or can need much time and memory, and so can an expression on large
 * values. The memory of each installation has another size, so an installation admin can change each limit through the
 * settings API. The definitions are the only place of the defaults and of the bounds. 1 MB is 1,048,576 bytes. The
 * limits have no effect yet, because core cannot start a run.
 */
@Configuration(proxyBeanMethods = false)
class RunLimitSettings {

	/** The largest size of a body that a path reads, in MB. */
	@Bean
	SettingDefinition runMaxResponseSizeSetting() {
		return new SettingDefinition("runs.max-response-size-mb", SettingType.INTEGER, 20, 1, 100);
	}

	/** The longest time of all path evaluations of 1 answer together, in seconds. */
	@Bean
	SettingDefinition runMaxPathSecondsSetting() {
		return new SettingDefinition("runs.max-path-seconds", SettingType.INTEGER, 5, 1, 60);
	}

	/** The most memory that all path evaluations of 1 answer or of 1 kept value can use together, in MB. */
	@Bean
	SettingDefinition runMaxPathMemorySetting() {
		return new SettingDefinition("runs.max-path-memory-mb", SettingType.INTEGER, 1000, 128, 10_000);
	}

	/** The approximate memory of all values that 1 calculation of an expression reads and makes, in MB. */
	@Bean
	SettingDefinition runMaxExpressionMemorySetting() {
		return new SettingDefinition("runs.max-expression-memory-mb", SettingType.INTEGER, 500, 10, 10_000);
	}

	/** The longest time of 1 calculation of an expression, in seconds. */
	@Bean
	SettingDefinition runMaxExpressionSecondsSetting() {
		return new SettingDefinition("runs.max-expression-seconds", SettingType.INTEGER, 5, 1, 60);
	}

}
