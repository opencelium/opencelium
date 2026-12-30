package io.opencelium.core.trigger.schedule;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/// No method examines an access level, so only the timer may call them.
@Service
public class DueScheduleService {

	private final ScheduleRepository schedules;

	private final SchedulePause pause;

	DueScheduleService(ScheduleRepository schedules, SchedulePause pause) {
		this.schedules = schedules;
		this.pause = pause;
	}

	public boolean isPaused() {
		return pause.isActive();
	}

	/// The schedule that waits longest comes first.
	public List<DueSchedule> findDue(Instant at) {
		return schedules.findDue(at)
			.stream()
			.map(stored -> new DueSchedule(stored.id(), stored.workflowKey(), stored.name(), stored.cron(),
					stored.nextRunAt()))
			.sorted(Comparator.comparing(DueSchedule::nextRunAt))
			.toList();
	}

	/// Empty when no schedule has a next time.
	public Optional<Instant> findEarliestNextTime() {
		return schedules.findEarliestNextTime();
	}

	/// Changes nothing when another write changed the cron rule, the switch or the next time after the read. The next
	/// time is null when the rule has no more time in the next 10 years.
	public void keepNextTime(DueSchedule read, @Nullable Instant nextRunAt) {
		schedules.keepNextTime(read, nextRunAt);
	}

	/// Must be 1 write with the next time, under the condition of [#keepNextTime]: else 2 core instances count 1 time 2
	/// times.
	public void countSkippedStart(DueSchedule read, @Nullable Instant nextRunAt, SkippedStart skipped) {
		schedules.countSkippedStart(read, nextRunAt, skipped);
	}

	public void delete(String key) {
		schedules.delete(key);
	}

}
