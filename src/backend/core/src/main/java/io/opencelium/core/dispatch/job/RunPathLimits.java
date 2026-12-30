package io.opencelium.core.dispatch.job;

import org.springframework.stereotype.Service;

import io.opencelium.core.dispatch.PathLimitsForTriggers;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.execution.path.PathLimits;

/// The same 3 settings as in the job message, so that a node can read each value that a trigger accepted.
@Service
class RunPathLimits implements PathLimitsForTriggers {

	private final SettingReader settings;

	RunPathLimits(SettingReader settings) {
		this.settings = settings;
	}

	@Override
	public PathLimits read() {
		return new PathLimits(settings.integer(RunLimitSettings.MAX_RESPONSE_SIZE_MB),
				settings.integer(RunLimitSettings.MAX_PATH_SECONDS),
				settings.integer(RunLimitSettings.MAX_PATH_MEMORY_MB));
	}

}
