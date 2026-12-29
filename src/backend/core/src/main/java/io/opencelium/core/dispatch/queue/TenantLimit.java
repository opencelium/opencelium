package io.opencelium.core.dispatch.queue;

import java.util.OptionalInt;

import org.springframework.stereotype.Component;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.settings.SettingReader;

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
	 * In the cloud mode, the tenants share the places of core, and 1 tenant must not use all of them. No limit while no
	 * engine can get a job message: a run then fails at its turn and needs no place.
	 */
	OptionalInt mostOpenRuns() {
		return mode == DeploymentMode.CLOUD && jobs.reachesAnEngine()
				? OptionalInt.of(settings.integer(RunLimitSettings.MAX_PARALLEL_PER_TENANT)) : OptionalInt.empty();
	}

}
