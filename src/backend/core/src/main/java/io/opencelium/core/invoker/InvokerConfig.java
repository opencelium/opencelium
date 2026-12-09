package io.opencelium.core.invoker;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The installation setting of the invokers: the largest size of the XML form of 1 invoker in MB, a whole number from 1
 * to {@value #MAX_SIZE_MB_UPPER_BOUND}, 10 by default. 1 MB is 1,048,576 bytes. An installation admin changes it
 * through the settings API, and the check of an invoker file reads it at each check.
 */
@Configuration(proxyBeanMethods = false)
class InvokerConfig {

	/** The setting key of the largest size of an invoker file. */
	static final String MAX_SIZE_MB = "invokers.max-size-mb";

	/**
	 * The largest value of the setting in MB. The upload of a ZIP file reads at most this size of 1 entry, so that
	 * the value of the setting and the read of an entry never differ.
	 */
	static final int MAX_SIZE_MB_UPPER_BOUND = 12;

	@Bean
	SettingDefinition invokerMaxSizeSetting() {
		return new SettingDefinition(MAX_SIZE_MB, SettingType.INTEGER, 10, 1, MAX_SIZE_MB_UPPER_BOUND);
	}

}
