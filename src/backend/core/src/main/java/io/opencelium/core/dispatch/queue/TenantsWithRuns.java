package io.opencelium.core.dispatch.queue;

import java.util.List;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;

/// The tenants in the list of the run queue: each one with a waiting or an open run.
@Service
public class TenantsWithRuns {

	private final RunQueuesRepository runQueues;

	TenantsWithRuns(RunQueuesRepository runQueues) {
		this.runQueues = runQueues;
	}

	public List<TenantId> find() {
		return runQueues.findAll().stream().map(entry -> TenantId.of(entry.tenantId())).toList();
	}

}
