package io.opencelium.core.tenant;

import org.springframework.core.task.TaskDecorator;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

/**
 * Spring Boot applies this bean to the application task executor and to the task scheduler only. A thread that core
 * starts in another way has no tenant.
 */
@Component
final class TenantTaskDecorator implements TaskDecorator {

	private final TenantRunner tenantRunner;

	TenantTaskDecorator(TenantRunner tenantRunner) {
		this.tenantRunner = tenantRunner;
	}

	@Override
	public Runnable decorate(Runnable task) {
		if (!CurrentTenant.BOUND.isBound()) {
			return task;
		}
		TenantId tenant = CurrentTenant.BOUND.get();
		return () -> tenantRunner.run(tenant, task);
	}

}
