package io.opencelium.core.trigger.schedule;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/// No method examines an access level, so only the timer may call them.
@Service
public class DueScheduleService {

	private final ScheduleRepository schedules;

	DueScheduleService(ScheduleRepository schedules) {
		this.schedules = schedules;
	}

	public List<DueSchedule> findDue(Instant at) {
		throw new UnsupportedOperationException();
	}

	/// Changes nothing when another write changed the cron rule, the switch or the next time after the read. The next
	/// time is null when the rule has no more time in the next 10 years.
	public void keepNextTime(DueSchedule read, @Nullable Instant nextRunAt) {
		throw new UnsupportedOperationException();
	}

	public void delete(String key) {
		throw new UnsupportedOperationException();
	}

}
