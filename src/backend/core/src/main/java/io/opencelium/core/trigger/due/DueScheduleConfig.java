package io.opencelium.core.trigger.due;

import java.time.Clock;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.config.SelfHostMode;
import io.opencelium.core.dispatch.RunStartsForTriggers;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.trigger.schedule.DueScheduleService;
import io.opencelium.core.workflow.WorkflowsForTriggers;

/// The timer looks only at the tenant of a self-host installation, and no task can run for it in the cloud mode.
@Configuration(proxyBeanMethods = false)
@Conditional(SelfHostMode.class)
class DueScheduleConfig {

	@Bean
	DueSchedules dueSchedules(DueScheduleService schedules, WorkflowsForTriggers workflows, RunStartsForTriggers runs,
			TenantRunner tenantRunner, Clock clock) {
		return new DueSchedules(schedules, workflows, runs, tenantRunner, clock,
				Thread.ofVirtual().name("schedule-start-", 0).inheritInheritableThreadLocals(false).factory());
	}

	@Bean
	DueScheduleTimer dueScheduleTimer(DueSchedules dueSchedules) {
		return new DueScheduleTimer(dueSchedules,
				() -> new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name("due-schedules").daemon().factory()));
	}

}
