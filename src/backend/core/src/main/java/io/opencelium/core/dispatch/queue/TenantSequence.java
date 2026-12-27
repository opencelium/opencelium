package io.opencelium.core.dispatch.queue;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/** The tenants of 1 look into the run queues, in the sequence in which they get the free places. */
final class TenantSequence {

	private final Deque<RunQueueDocument> tenants;

	/** @param waiting the entry of each tenant with waiting runs, and the tenant that waits longest for a turn comes first */
	TenantSequence(List<RunQueueDocument> waiting) {
		tenants = new ArrayDeque<>(waiting);
	}

	/** @return the entry of the tenant that waits longest for a turn; nothing when no tenant can get one in this look */
	Optional<RunQueueDocument> next() {
		return Optional.ofNullable(tenants.peekFirst());
	}

	/** Puts a tenant that got a turn behind the others. */
	void putLast(RunQueueDocument tenant) {
		tenants.remove(tenant);
		tenants.addLast(tenant);
	}

	/** Leaves out a tenant that can get no turn, for example at its limit, until the end of this look. */
	void leaveOut(RunQueueDocument tenant) {
		tenants.remove(tenant);
	}

}
