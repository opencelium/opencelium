package io.opencelium.core.trigger.due;

import java.time.Clock;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.SelfHostMode;

/// Only for the self-host mode, whose 1 tenant is known at the start. An older version of core kept its schedules
/// without the list, also during an upgrade with more than 1 core instance.
@Component
@Conditional(SelfHostMode.class)
class SelfHostScheduleTimes implements InitializingBean {

	private final ScheduleTimesRepository entries;

	private final Clock clock;

	SelfHostScheduleTimes(ScheduleTimesRepository entries, Clock clock) {
		this.entries = entries;
		this.clock = clock;
	}

	@Override
	public void afterPropertiesSet() {
		keepTheTenantDue();
	}

	/// For each start of core, so that the first look calculates the earliest time. A failure must end the start: a
	/// schedule without a time in the list never starts, and nobody sees it.
	void keepTheTenantDue() {
		entries.keepIfEarlier(TenantId.SELF_HOST, clock.instant());
	}

}
