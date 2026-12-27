package io.opencelium.core.dispatch.queue;

import java.util.List;
import java.util.Optional;

/** The tenants of 1 look into the run queues, in the sequence in which they get the free places. */
final class TenantSequence {

	/** @param waiting the entry of each tenant with waiting runs, and the tenant that waits longest for a turn comes first */
	TenantSequence(List<RunQueueDocument> waiting) {
		throw new UnsupportedOperationException("not implemented");
	}

	/** @return the entry of the tenant that waits longest for a turn; nothing when no tenant can get one in this look */
	Optional<RunQueueDocument> next() {
		throw new UnsupportedOperationException("not implemented");
	}

	/** Puts a tenant that got a turn behind the others. */
	void putLast(RunQueueDocument tenant) {
		throw new UnsupportedOperationException("not implemented");
	}

	/** Leaves out a tenant that can get no turn, for example at its limit, until the end of this look. */
	void leaveOut(RunQueueDocument tenant) {
		throw new UnsupportedOperationException("not implemented");
	}

}
