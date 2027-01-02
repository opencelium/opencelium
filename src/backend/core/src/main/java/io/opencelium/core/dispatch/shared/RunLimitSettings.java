package io.opencelium.core.dispatch.shared;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The database keeps the values under these keys, so a renamed key loses the value of an installation. The engine names
 * some of the keys in its error texts, and it gets its limits only in the job message.
 */
@Configuration(proxyBeanMethods = false)
public class RunLimitSettings {

	public static final String MAX_PARALLEL = "runs.max-parallel";

	public static final String MAX_PARALLEL_PER_TENANT = "runs.max-parallel-per-tenant";

	public static final String MAX_WAITING = "runs.max-waiting";

	public static final String MAX_WAITING_PER_WORKFLOW = "runs.max-waiting-per-workflow";

	public static final String MAX_WAIT_MINUTES = "runs.max-wait-minutes";

	public static final String MAX_JOB_MESSAGE_SIZE_MB = "runs.max-job-message-size-mb";

	public static final String MAX_RESPONSE_SIZE_MB = "runs.max-response-size-mb";

	public static final String MAX_PATH_SECONDS = "runs.max-path-seconds";

	public static final String MAX_PATH_MEMORY_MB = "runs.max-path-memory-mb";

	public static final String MAX_EXPRESSION_MEMORY_MB = "runs.max-expression-memory-mb";

	public static final String MAX_EXPRESSION_SECONDS = "runs.max-expression-seconds";

	public static final String MAX_SCRIPT_SECONDS = "runs.max-script-seconds";

	public static final String MAX_SCRIPT_MEMORY_MB = "runs.max-script-memory-mb";

	public static final String MAX_PAGES = "runs.max-pages";

	public static final String MAX_DOWNTIME_HOURS = "runs.max-downtime-hours";

	public static final String MAX_CRASHES = "runs.max-crashes";

	@Bean
	SettingDefinition runMaxParallelSetting() {
		return new SettingDefinition(MAX_PARALLEL, SettingType.INTEGER, 20, 1, Integer.MAX_VALUE);
	}

	/**
	 * The owner must stay the installation, as for each limit here: in the cloud mode, a tenant admin could raise a
	 * limit that protects the other tenants.
	 */
	@Bean
	SettingDefinition runMaxParallelPerTenantSetting() {
		return new SettingDefinition(MAX_PARALLEL_PER_TENANT, SettingType.INTEGER, 5, 1, Integer.MAX_VALUE);
	}

	@Bean
	SettingDefinition runMaxWaitingSetting() {
		return new SettingDefinition(MAX_WAITING, SettingType.INTEGER, 1000, 1, Integer.MAX_VALUE);
	}

	@Bean
	SettingDefinition runMaxWaitingPerWorkflowSetting() {
		return new SettingDefinition(MAX_WAITING_PER_WORKFLOW, SettingType.INTEGER, 500, 1, Integer.MAX_VALUE);
	}

	@Bean
	SettingDefinition runMaxWaitMinutesSetting() {
		return new SettingDefinition(MAX_WAIT_MINUTES, SettingType.INTEGER, 60, 1, 10_080);
	}

	@Bean
	SettingDefinition runMaxJobMessageSizeSetting() {
		return new SettingDefinition(MAX_JOB_MESSAGE_SIZE_MB, SettingType.INTEGER, 15, 1, 100);
	}

	@Bean
	SettingDefinition runMaxResponseSizeSetting() {
		return new SettingDefinition(MAX_RESPONSE_SIZE_MB, SettingType.INTEGER, 20, 1, 100);
	}

	@Bean
	SettingDefinition runMaxPathSecondsSetting() {
		return new SettingDefinition(MAX_PATH_SECONDS, SettingType.INTEGER, 5, 1, 60);
	}

	@Bean
	SettingDefinition runMaxPathMemorySetting() {
		return new SettingDefinition(MAX_PATH_MEMORY_MB, SettingType.INTEGER, 1000, 128, 10_000);
	}

	@Bean
	SettingDefinition runMaxExpressionMemorySetting() {
		return new SettingDefinition(MAX_EXPRESSION_MEMORY_MB, SettingType.INTEGER, 500, 10, 10_000);
	}

	@Bean
	SettingDefinition runMaxExpressionSecondsSetting() {
		return new SettingDefinition(MAX_EXPRESSION_SECONDS, SettingType.INTEGER, 5, 1, 60);
	}

	@Bean
	SettingDefinition runMaxScriptSecondsSetting() {
		return new SettingDefinition(MAX_SCRIPT_SECONDS, SettingType.INTEGER, 5, 1, 60);
	}

	@Bean
	SettingDefinition runMaxScriptMemorySetting() {
		return new SettingDefinition(MAX_SCRIPT_MEMORY_MB, SettingType.INTEGER, 128, 32, 1000);
	}

	@Bean
	SettingDefinition runMaxPagesSetting() {
		return new SettingDefinition(MAX_PAGES, SettingType.INTEGER, 10_000, 1, 100_000);
	}

	@Bean
	SettingDefinition runMaxDowntimeSetting() {
		return new SettingDefinition(MAX_DOWNTIME_HOURS, SettingType.INTEGER, 24, 1, Integer.MAX_VALUE);
	}

	@Bean
	SettingDefinition runMaxCrashesSetting() {
		return new SettingDefinition(MAX_CRASHES, SettingType.INTEGER, 3, 1, Integer.MAX_VALUE);
	}

}
