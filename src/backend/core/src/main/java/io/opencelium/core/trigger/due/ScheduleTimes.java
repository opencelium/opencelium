package io.opencelium.core.trigger.due;

import java.time.Instant;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.trigger.schedule.EarliestNextTimes;

@Service
class ScheduleTimes implements EarliestNextTimes {

	private static final Log log = LogFactory.getLog(ScheduleTimes.class);

	private final ScheduleTimesRepository entries;

	private final CurrentTenant currentTenant;

	ScheduleTimes(ScheduleTimesRepository entries, CurrentTenant currentTenant) {
		this.entries = entries;
		this.currentTenant = currentTenant;
	}

	@Override
	public <T> T keepAround(Instant nextRunAt, Supplier<T> write) {
		TenantId tenant = currentTenant.get();
		entries.keepIfEarlier(tenant, nextRunAt);
		try {
			return write.get();
		}
		finally {
			keepAgain(tenant, nextRunAt);
		}
	}

	/// Throws nothing: the write of the schedule is over, and the caller must get its result or its failure.
	private void keepAgain(TenantId tenant, Instant nextRunAt) {
		try {
			entries.keepIfEarlier(tenant, nextRunAt);
		}
		catch (RuntimeException | Error failure) {
			// Only the class: the text of the exception can hold a value of the database.
			log.warn("Core could not keep the next time " + nextRunAt + " of a schedule after the write of the schedule,"
					+ " because of an exception of the class " + failure.getClass().getName()
					+ ". The schedule can stay without a start until its next change.");
		}
	}

}
