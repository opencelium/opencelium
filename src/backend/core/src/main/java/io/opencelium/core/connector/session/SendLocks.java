package io.opencelium.core.connector.session;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import io.opencelium.common.tenant.TenantId;

/**
 * The locks that let 1 send of the authentication steps at a time run for 1 connector in this core instance. A lock
 * belongs to a tenant and a connector key, not to an OpenCelium user: each OpenCelium user with access to the connector
 * uses the same connector session, so their sends must not overlap either. A connector key of another tenant and another
 * connector key have their own locks.
 * <p>
 * An entry exists only while a thread holds its lock or waits for it. The last thread that leaves removes the entry, so
 * the number of entries is at most the number of threads in a send, and it does not grow with the number of connectors
 * that tests have used. A thread that waits for a lock is blocked, and core serves a request on a platform thread of the
 * web server, so each wait has a limit: a thread that does not get the lock in that time runs its action without it.
 * The lock is per core instance: another core instance has its own locks.
 */
final class SendLocks {

	private final ConcurrentHashMap<Key, Entry> entries = new ConcurrentHashMap<>();

	/**
	 * Runs the action while the thread holds the lock of the tenant and the connector key, and releases the lock when the
	 * action ends, also with an exception. A thread that calls it while another thread holds the same lock waits until
	 * that thread released it, but not longer than the longest wait. When the wait ends without the lock, the action runs
	 * without the lock, so it can overlap with the action of the thread that holds the lock, and the thread releases no
	 * lock that it does not hold.
	 *
	 * @param tenant       the tenant of the connector
	 * @param connectorKey the connector key
	 * @param longestWait  the longest time that the thread waits for the lock; zero or less means no wait; the time is at
	 *                     most a few minutes
	 * @param action       the action that must not overlap with the action of another call for the same tenant and
	 *                     connector key, unless that call held the lock for longer than the longest wait
	 * @param <T>          what the action gives back
	 * @return what the action gives back
	 * @throws IllegalStateException when the thread is interrupted while it waits; the action does not run, the interrupt
	 *                               flag of the thread stays set, and the message holds no value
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

	/** @return the number of locks that a thread holds or waits for; the test of the clean-up of the entries reads it */
	int size() {
		return entries.size();
	}

	/**
	 * The identity of a lock.
	 *
	 * @param tenant       the tenant of the connector
	 * @param connectorKey the connector key
	 */
	private record Key(TenantId tenant, String connectorKey) {

	}

	/** A lock with the number of threads that hold it or wait for it; the map changes the number inside its atomic update. */
	private static final class Entry {

		private final ReentrantLock lock = new ReentrantLock();

		private int users;

	}

}
