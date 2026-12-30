package io.opencelium.core.trigger.due;

import java.time.Clock;

/// Only for the self-host mode, whose 1 tenant is known at the start. An older version of core kept its schedules
/// without the list, also during an upgrade with more than 1 core instance.
class SelfHostScheduleTimes {

	private final ScheduleTimesRepository entries;

	private final Clock clock;

	SelfHostScheduleTimes(ScheduleTimesRepository entries, Clock clock) {
		this.entries = entries;
		this.clock = clock;
	}

	/// For each start of core, so that the first look calculates the earliest time. A failure must end the start: a
	/// schedule without a time in the list never starts, and nobody sees it.
	void keepTheTenantDue() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
