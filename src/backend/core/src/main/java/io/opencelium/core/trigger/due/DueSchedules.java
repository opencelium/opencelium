package io.opencelium.core.trigger.due;

import java.time.Clock;
import java.util.concurrent.ThreadFactory;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.RunStartsForTriggers;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.trigger.schedule.DueScheduleService;
import io.opencelium.core.workflow.WorkflowsForTriggers;

class DueSchedules {

	private final DueScheduleService schedules;

	private final WorkflowsForTriggers workflows;

	private final RunStartsForTriggers runs;

	private final TenantRunner tenantRunner;

	private final Clock clock;

	private final ThreadFactory threads;

	DueSchedules(DueScheduleService schedules, WorkflowsForTriggers workflows, RunStartsForTriggers runs,
			TenantRunner tenantRunner, Clock clock, ThreadFactory threads) {
		this.schedules = schedules;
		this.workflows = workflows;
		this.runs = runs;
		this.tenantRunner = tenantRunner;
		this.clock = clock;
		this.threads = threads;
	}

	/// Returns after the last start of the look, so that the caller can give a tenant only 1 look at a time.
	void look(TenantId tenant) {
		throw new UnsupportedOperationException();
	}

}
