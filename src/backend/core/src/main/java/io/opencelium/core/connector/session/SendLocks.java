package io.opencelium.core.connector.session;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import io.opencelium.common.tenant.TenantId;

/** Only for this core instance: tests in 2 core instances can send the same authentication step at the same time. */
final class SendLocks {

	private final ConcurrentHashMap<Key, Entry> entries = new ConcurrentHashMap<>();

	/**
	 * After the longest wait, the action runs without the lock, so that a send that hangs blocks the next tests for a
	 * limited time only. 2 sends can then overlap, so the write of the connector session must stay conditional.
	 */
	<T> T hold(TenantId tenant, String connectorKey, Duration longestWait, Supplier<T> action) {
		Key key = new Key(tenant, connectorKey);
		Entry entry = entries.compute(key, (ignored, existing) -> {
			Entry current = existing == null ? new Entry() : existing;
			current.users++;
			return current;
		});
		boolean holdsTheLock = false;
		try {
			holdsTheLock = entry.lock.tryLock(longestWait.toNanos(), TimeUnit.NANOSECONDS);
			return action.get();
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The wait for the send of the authentication steps was interrupted.",
					interrupted);
		}
		finally {
			if (holdsTheLock) {
				entry.lock.unlock();
			}
			entries.compute(key, (ignored, existing) -> --existing.users == 0 ? null : existing);
		}
	}

	int size() {
		return entries.size();
	}

	/** Without the OpenCelium user: all users of a connector share its connector session. */
	private record Key(TenantId tenant, String connectorKey) {

	}

	private static final class Entry {

		private final ReentrantLock lock = new ReentrantLock();

		/** Changed only inside {@code entries.compute}, which is atomic for each key. */
		private int users;

	}

}
