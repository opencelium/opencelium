package io.opencelium.core.dispatch.queue;

import java.util.OptionalInt;

import org.springframework.stereotype.Component;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.settings.SettingReader;

/**
 * Knows how many open runs 1 tenant can have in all core instances together, from the setting
 * {@value RunLimitSettings#MAX_PARALLEL_PER_TENANT}. In the cloud mode, the tenants share the places of core, and without a
 * limit, 1 tenant could use all of them. Each question reads the setting, so a change applies without a restart.
 */
@Component
final class TenantLimit {

	private final DeploymentMode mode;

	private final RunJobs jobs;

	private final SettingReader settings;

	TenantLimit(OpenCeliumProperties properties, RunJobs jobs, SettingReader settings) {
		this.mode = properties.deploymentMode();
		this.jobs = jobs;
		this.settings = settings;
	}

	/**
	 * @return the most open runs of each tenant; empty when no limit applies: in the self-host mode, whose 1 tenant can use all
	 *         places, and while no engine can get a job message, because a run then fails at its turn
	 * @throws IllegalStateException when the stored value of a setting is unreadable
	 */
	OptionalInt mostOpenRuns() {
		return mode == DeploymentMode.CLOUD && jobs.reachesAnEngine()
				? OptionalInt.of(settings.integer(RunLimitSettings.MAX_PARALLEL_PER_TENANT)) : OptionalInt.empty();
	}

}
