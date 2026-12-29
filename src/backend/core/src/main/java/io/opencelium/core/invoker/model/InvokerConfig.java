package io.opencelium.core.invoker.model;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

@Configuration(proxyBeanMethods = false)
public class InvokerConfig {

	public static final String MAX_SIZE_MB = "invokers.max-size-mb";

	public static final int MAX_SIZE_MB_UPPER_BOUND = 12;

	public static final int MAX_UPLOAD_FILES = 100;

	public static final int MAX_ZIP_UNPACKED_MB = 50;

	public static final int MAX_DOWNLOAD_KEYS = 100;

	public static final int MAX_DELETE_KEYS = 100;

	@Bean
	SettingDefinition invokerMaxSizeSetting() {
		return new SettingDefinition(MAX_SIZE_MB, SettingType.INTEGER, 10, 1, MAX_SIZE_MB_UPPER_BOUND);
	}

}
