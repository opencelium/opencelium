package io.opencelium.core.trigger.due;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadFactory;

import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.trigger.schedule.DueScheduleService;

class DueTenants {

	private final ScheduleTimesRepository entries;

	private final DueScheduleService schedules;

	private final DueSchedules dueSchedules;

	private final TenantRunner tenantRunner;

	private final Clock clock;

	private final ThreadFactory threads;

	DueTenants(ScheduleTimesRepository entries, DueScheduleService schedules, DueSchedules dueSchedules,
			TenantRunner tenantRunner, Clock clock, ThreadFactory threads) {
		this.entries = entries;
		this.schedules = schedules;
		this.dueSchedules = dueSchedules;
		this.tenantRunner = tenantRunner;
		this.clock = clock;
		this.threads = threads;
	}

	/// Starts a look at each tenant with a due schedule, on a thread of its own, and does not wait for its end. A tenant
	/// with an open look gets no second one.
	void look() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/// Interrupts each open look at a tenant, and waits up to the limit for the end of all of them together. A [#look]
	/// from before the stop that still reads the list starts no look after it. A later [#look] works again.
	void stop(Duration limit) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
