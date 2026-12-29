package io.opencelium.core.config;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.opencelium.common.tenant.TenantId;

public final class UserPlaces {

	/** Short, because a request that waits holds its request thread. */
	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	private final LineLimits limits;

	private final Duration maxWait;

	private final Semaphore freeForAllUsers;

	private final ConcurrentMap<User, Places> places = new ConcurrentHashMap<>();

	public UserPlaces(LineLimits limits) {
		this(limits, MAX_WAIT);
	}

	UserPlaces(LineLimits limits, Duration maxWait) {
		this.limits = limits;
		this.freeForAllUsers = new Semaphore(limits.requestsOfAllUsers());
		this.maxWait = maxWait;
	}

	/** After {@code true}, the caller must call {@link #giveBack} exactly 1 time, also after an error. */
	public boolean take(TenantId tenant, String userId) {
		User user = new User(tenant, userId);
		AtomicBoolean canWait = new AtomicBoolean();
		Places own = places.compute(user, (_, current) -> {
			Places used = current == null ? new Places(limits.requestsOfAUser()) : current;
			canWait.set(used.requests < limits.requestsOfAUser() + limits.waitingRequestsOfAUser());
			used.requests++;
			return used;
		});
		boolean taken = false;
		try {
			taken = own.free.tryAcquire(canWait.get() ? maxWait.toNanos() : 0, TimeUnit.NANOSECONDS)
					&& countsForAllUsers(own);
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
		finally {
			if (!taken) {
				leave(user);
			}
		}
		return taken;
	}

	private boolean countsForAllUsers(Places own) {
		if (freeForAllUsers.tryAcquire()) {
			return true;
		}
		own.free.release();
		return false;
	}

	public void giveBack(TenantId tenant, String userId) {
		// First for all users: a waiting request of this user takes the place at once and then needs a free one of all
		// users too. Nothing can fail before it, because a lost place would be lost for all users.
		freeForAllUsers.release();
		User user = new User(tenant, userId);
		places.get(user).free.release();
		leave(user);
	}

	boolean isEmpty() {
		return places.isEmpty();
	}

	private void leave(User user) {
		places.computeIfPresent(user, (_, own) -> --own.requests == 0 ? null : own);
	}

	private static final class Places {

		private final Semaphore free;

		/** Only the atomic operations of the map read and change it. */
		private int requests;

		Places(int number) {
			this.free = new Semaphore(number, true);
		}

	}

	private record User(TenantId tenant, String id) {

	}

}
