package io.opencelium.core.trigger.due;

import java.time.Instant;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.trigger.schedule.EarliestNextTimes;

@Service
class ScheduleTimes implements EarliestNextTimes {

	private final ScheduleTimesRepository entries;

	private final CurrentTenant currentTenant;

	ScheduleTimes(ScheduleTimesRepository entries, CurrentTenant currentTenant) {
		this.entries = entries;
		this.currentTenant = currentTenant;
	}

	@Override
	public <T> T keepAround(Instant nextRunAt, Supplier<T> write) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
