package io.opencelium.core.trigger.due;

import java.time.Clock;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.dispatch.RunStartsForTriggers;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.trigger.schedule.DueScheduleService;
import io.opencelium.core.workflow.WorkflowsForTriggers;

@Configuration(proxyBeanMethods = false)
class DueScheduleConfig {

	@Bean
	DueSchedules dueSchedules(DueScheduleService schedules, WorkflowsForTriggers workflows, RunStartsForTriggers runs,
			TenantRunner tenantRunner, Clock clock) {
		return new DueSchedules(schedules, workflows, runs, tenantRunner, clock,
				Thread.ofVirtual().name("schedule-start-", 0).inheritInheritableThreadLocals(false).factory());
	}

	@Bean
	DueTenants dueTenants(ScheduleTimesRepository entries, DueScheduleService schedules, DueSchedules dueSchedules,
			TenantRunner tenantRunner, Clock clock) {
		return new DueTenants(entries, schedules, dueSchedules, tenantRunner, clock,
				Thread.ofVirtual().name("schedule-look-", 0).inheritInheritableThreadLocals(false).factory());
	}

	@Bean
	DueScheduleTimer dueScheduleTimer(DueTenants dueTenants) {
		return new DueScheduleTimer(dueTenants,
				() -> new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name("due-schedules").daemon().factory()));
	}

}
