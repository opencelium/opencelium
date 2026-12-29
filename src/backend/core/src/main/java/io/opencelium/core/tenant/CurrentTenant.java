package io.opencelium.core.tenant;

import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;

@Component
public final class CurrentTenant {

	/** A scoped value, so that a thread of a pool cannot keep the tenant for its next task. */
	static final ScopedValue<TenantId> BOUND = ScopedValue.newInstance();

	public TenantId get() {
		return BOUND.orElseThrow(NoCurrentTenantException::new);
	}

}
