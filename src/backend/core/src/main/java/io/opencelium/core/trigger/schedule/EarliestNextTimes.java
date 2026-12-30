package io.opencelium.core.trigger.schedule;

import java.time.Instant;
import java.util.function.Supplier;

/// Keeps the earliest next time of each tenant. The timer looks for the due schedules of a tenant only at this time, so
/// a schedule with an earlier next time that is not kept here never starts.
public interface EarliestNextTimes {

	/// Does the write of a schedule of the current tenant with this next time, and keeps the time before and after it:
	/// before it for a crash after the write, and after it, also when it fails, for a look of the timer in between.
	<T> T keepAround(Instant nextRunAt, Supplier<T> write);

}
