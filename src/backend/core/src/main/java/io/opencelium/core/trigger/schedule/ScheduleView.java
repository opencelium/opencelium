package io.opencelium.core.trigger.schedule;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.RefusedStarts;
import io.opencelium.core.workflow.WorkflowForTrigger;

/// `nextRunAt` is null when the schedule is off, and when its rule has no time in the next 10 years any more.
record ScheduleView(String key, WorkflowForTrigger workflow, String name, String cron, boolean enabled,
		@Nullable Instant nextRunAt, RefusedStarts skipped) {

	static ScheduleView of(ScheduleDocument stored, WorkflowForTrigger workflow) {
		return new ScheduleView(stored.id(), workflow, stored.name(), stored.cron(), stored.enabled(),
				stored.nextRunAt(), stored.skipped() == null ? RefusedStarts.NONE : stored.skipped());
	}

	/// Then `nextRunAt` and `skipped` are also correct for these 2 values.
	boolean hasRuleAndSwitch(String cron, boolean enabled) {
		return this.cron.equals(cron) && this.enabled == enabled;
	}

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "ScheduleView[key=" + key + ", workflow=" + workflow + ", enabled=" + enabled + ", nextRunAt="
				+ nextRunAt + "]";
	}

}
