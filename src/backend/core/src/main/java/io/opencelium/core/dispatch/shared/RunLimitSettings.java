package io.opencelium.core.dispatch.shared;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The installation settings with the limits of the runs: for the open runs, for the waiting runs, for the wait of a run, for
 * the size of the job messages, for the execution data, for the calculation of an expression, for a script, and for the
 * pages of a list. Many open runs together can need all memory of a process. A trigger can start runs faster than they end,
 * so the run queue could grow without an end. A job message can need much memory and much time of a broker. A path that a
 * node reads can find a large body, or can need much time and memory, and so can an expression on large values. A script can
 * work without an end. A list of an external system can have pages without an end. The memory of each installation has
 * another size, so an installation admin can change each limit through the settings API. The definitions are the only place
 * of the defaults and of the bounds. 1 MB is 1,048,576 bytes.
 * <p>
 * The 2 limits of the open runs apply to each run that waits for its turn. The limits of the waiting runs and the limit of
 * the wait apply at the start of a run, and the limit of the job message at its turn. The job message holds the other limits,
 * and the engine applies them to this run, so a later change of a setting does not change a run that has its job message.
 */
@Configuration(proxyBeanMethods = false)
public class RunLimitSettings {

	/** The setting key of the most open runs of 1 process. */
	public static final String MAX_PARALLEL = "runs.max-parallel";

	/** The setting key of the most open runs of 1 tenant. */
	public static final String MAX_PARALLEL_PER_TENANT = "runs.max-parallel-per-tenant";

	/** The setting key of the most waiting runs of 1 tenant. */
	public static final String MAX_WAITING = "runs.max-waiting";

	/** The setting key of the most waiting runs of 1 workflow. */
	public static final String MAX_WAITING_PER_WORKFLOW = "runs.max-waiting-per-workflow";

	/** The setting key of the longest wait of a run for its start. */
	public static final String MAX_WAIT_MINUTES = "runs.max-wait-minutes";

	/** The setting key of the largest job message of 1 run. */
	public static final String MAX_JOB_MESSAGE_SIZE_MB = "runs.max-job-message-size-mb";

	/** The setting key of the largest body that a path reads. */
	public static final String MAX_RESPONSE_SIZE_MB = "runs.max-response-size-mb";

	/** The setting key of the longest time of the path evaluations. */
	public static final String MAX_PATH_SECONDS = "runs.max-path-seconds";

	/** The setting key of the most memory of the path evaluations. */
	public static final String MAX_PATH_MEMORY_MB = "runs.max-path-memory-mb";

	/** The setting key of the memory of a calculation. */
	public static final String MAX_EXPRESSION_MEMORY_MB = "runs.max-expression-memory-mb";

	/** The setting key of the longest time of a calculation. */
	public static final String MAX_EXPRESSION_SECONDS = "runs.max-expression-seconds";

	/** The setting key of the longest time of a script. */
	public static final String MAX_SCRIPT_SECONDS = "runs.max-script-seconds";

	/** The setting key of the most memory of a script. */
	public static final String MAX_SCRIPT_MEMORY_MB = "runs.max-script-memory-mb";

	/** The setting key of the most pages of a list. */
	public static final String MAX_PAGES = "runs.max-pages";

	/**
	 * The places of each core process: the most runs that are open there at the same time. It has no upper bound of its own,
	 * because only the operator knows the memory of the process and the size of the workflows.
	 */
	@Bean
	SettingDefinition runMaxParallelSetting() {
		return new SettingDefinition(MAX_PARALLEL, SettingType.INTEGER, 20, 1, Integer.MAX_VALUE);
	}

	/**
	 * The most runs of 1 tenant that are open at the same time, in all core instances together. It applies only in the cloud
	 * mode, where the tenants share the places. It has no upper bound of its own: with a value above the number of all places,
	 * only the places limit the open runs of a tenant.
	 */
	@Bean
	SettingDefinition runMaxParallelPerTenantSetting() {
		return new SettingDefinition(MAX_PARALLEL_PER_TENANT, SettingType.INTEGER, 5, 1, Integer.MAX_VALUE);
	}

	/**
	 * The most runs of 1 tenant that wait for their turn at the same time, in all core instances together. It has no upper
	 * bound of its own, because a waiting run is only a small run record, and the operator knows the load of the installation.
	 */
	@Bean
	SettingDefinition runMaxWaitingSetting() {
		return new SettingDefinition(MAX_WAITING, SettingType.INTEGER, 1000, 1, Integer.MAX_VALUE);
	}

	/**
	 * The most runs of 1 workflow that wait for their turn at the same time, in all core instances together. The default is
	 * half of the one of the tenant, so 1 workflow alone does not fill the run queue. A value above the limit of the tenant
	 * has no effect of its own.
	 */
	@Bean
	SettingDefinition runMaxWaitingPerWorkflowSetting() {
		return new SettingDefinition(MAX_WAITING_PER_WORKFLOW, SettingType.INTEGER, 500, 1, Integer.MAX_VALUE);
	}

	/** The longest time between the request of a start and the latest start time of the run, in minutes. */
	@Bean
	SettingDefinition runMaxWaitMinutesSetting() {
		return new SettingDefinition(MAX_WAIT_MINUTES, SettingType.INTEGER, 60, 1, 10_080);
	}

	/** The largest size of 1 job message as the transport gets it, after the compression and the encryption, in MB. */
	@Bean
	SettingDefinition runMaxJobMessageSizeSetting() {
		return new SettingDefinition(MAX_JOB_MESSAGE_SIZE_MB, SettingType.INTEGER, 15, 1, 100);
	}

	/** The largest size of a body that a path reads, in MB. */
	@Bean
	SettingDefinition runMaxResponseSizeSetting() {
		return new SettingDefinition(MAX_RESPONSE_SIZE_MB, SettingType.INTEGER, 20, 1, 100);
	}

	/** The longest time of all path evaluations of 1 answer together, in seconds. */
	@Bean
	SettingDefinition runMaxPathSecondsSetting() {
		return new SettingDefinition(MAX_PATH_SECONDS, SettingType.INTEGER, 5, 1, 60);
	}

	/** The most memory that all path evaluations of 1 answer or of 1 kept value can use together, in MB. */
	@Bean
	SettingDefinition runMaxPathMemorySetting() {
		return new SettingDefinition(MAX_PATH_MEMORY_MB, SettingType.INTEGER, 1000, 128, 10_000);
	}

	/** The approximate memory of all values that 1 calculation of an expression reads and makes, in MB. */
	@Bean
	SettingDefinition runMaxExpressionMemorySetting() {
		return new SettingDefinition(MAX_EXPRESSION_MEMORY_MB, SettingType.INTEGER, 500, 10, 10_000);
	}

	/** The longest time of 1 calculation of an expression, in seconds. */
	@Bean
	SettingDefinition runMaxExpressionSecondsSetting() {
		return new SettingDefinition(MAX_EXPRESSION_SECONDS, SettingType.INTEGER, 5, 1, 60);
	}

	/** The longest time of 1 script, in seconds. Its waits for memory and for a free thread do not count. */
	@Bean
	SettingDefinition runMaxScriptSecondsSetting() {
		return new SettingDefinition(MAX_SCRIPT_SECONDS, SettingType.INTEGER, 5, 1, 60);
	}

	/**
	 * The most memory of 1 script, in MB, with its inputs and its result. A process with less memory for all of its scripts
	 * gives 1 script only that memory.
	 */
	@Bean
	SettingDefinition runMaxScriptMemorySetting() {
		return new SettingDefinition(MAX_SCRIPT_MEMORY_MB, SettingType.INTEGER, 128, 32, 1000);
	}

	/** The most pages of a list that 1 node reads in 1 execution. The repeat of a page does not count. */
	@Bean
	SettingDefinition runMaxPagesSetting() {
		return new SettingDefinition(MAX_PAGES, SettingType.INTEGER, 10_000, 1, 100_000);
	}

}
