package io.opencelium.core.trigger.schedule;

import org.springframework.stereotype.Service;

import io.opencelium.core.settings.SettingReader;

@Service
class SchedulePause {

	private final SettingReader settings;

	SchedulePause(SettingReader settings) {
		this.settings = settings;
	}

	/// Each call reads the database, so ask 1 time for many schedules. For a write, ask before it: after it, a failed
	/// read would give an error for a write that core did.
	boolean isActive() {
		return settings.truthValue(ScheduleConfig.SCHEDULES_PAUSED);
	}

}
