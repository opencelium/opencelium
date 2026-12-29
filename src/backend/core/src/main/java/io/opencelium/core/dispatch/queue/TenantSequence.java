package io.opencelium.core.dispatch.queue;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

final class TenantSequence {

	private final Deque<RunQueueDocument> tenants;

	TenantSequence(List<RunQueueDocument> waiting) {
		tenants = new ArrayDeque<>(waiting);
	}

	Optional<RunQueueDocument> next() {
		return Optional.ofNullable(tenants.peekFirst());
	}

	void putLast(RunQueueDocument tenant) {
		tenants.remove(tenant);
		tenants.addLast(tenant);
	}

	void leaveOut(RunQueueDocument tenant) {
		tenants.remove(tenant);
	}

}
