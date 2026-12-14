package io.opencelium.core.invoker.model;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The installation setting of the invokers: the largest size of the XML form of 1 invoker in MB, a whole number from 1
 * to {@value #MAX_SIZE_MB_UPPER_BOUND}, 10 by default. 1 MB is 1,048,576 bytes. An installation admin changes it
 * through the settings API, and the check of an invoker file reads it at each check.
 * <p>
 * It also holds the fixed limits of an upload, of a download and of a delete of a list. The upload reader and the
 * readers of the body of a download and of a delete examine them, and the error responses name them.
 */
@Configuration(proxyBeanMethods = false)
public class InvokerConfig {

	/** The setting key of the largest size of an invoker file. */
	public static final String MAX_SIZE_MB = "invokers.max-size-mb";

	/**
	 * The largest value of the setting in MB. The upload of a ZIP file reads at most this size of 1 entry, so that
	 * the value of the setting and the read of an entry never differ.
	 */
	public static final int MAX_SIZE_MB_UPPER_BOUND = 12;

	/** The largest number of invoker files in 1 upload, also in the ZIP file of an upload. */
	public static final int MAX_UPLOAD_FILES = 100;

	/** The largest number of bytes that all entries of the ZIP file of an upload unpack to, in MB. */
	public static final int MAX_ZIP_UNPACKED_MB = 50;

	/** The largest number of invoker keys in the body of 1 download. */
	public static final int MAX_DOWNLOAD_KEYS = 100;

	/** The largest number of invoker keys in the body of 1 delete of a list. */
	public static final int MAX_DELETE_KEYS = 100;

	@Bean
	SettingDefinition invokerMaxSizeSetting() {
		return new SettingDefinition(MAX_SIZE_MB, SettingType.INTEGER, 10, 1, MAX_SIZE_MB_UPPER_BOUND);
	}

}
