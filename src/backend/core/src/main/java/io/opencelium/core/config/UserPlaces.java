package io.opencelium.core.config;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.opencelium.common.tenant.TenantId;

/**
 * The places of 1 line of requests: each OpenCelium user has the same small number of them, so this process handles only so
 * many requests of the line at the same time for the user. Another request of the same user waits for a place. A request
 * that waits holds its request thread, so the wait is short, and only a few requests of a user can wait: 1 user must not
 * hold each thread of the server. A line can also have a limit for the requests of all users together that have a place. A
 * request above that limit does not wait for the end of another one.
 */
public final class UserPlaces {

	/** The longest wait of a request for a place of its user. */
	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	private final LineLimits limits;

	private final Duration maxWait;

	/** The places that all users together can still take. */
	private final Semaphore freeForAllUsers;

	/** Only the users with a request that has a place or waits for one, so that the map does not grow with each user. */
	private final ConcurrentMap<User, Places> places = new ConcurrentHashMap<>();

	/**
	 * The places of the application.
	 *
	 * @param limits the limits of the line
	 */
	public UserPlaces(LineLimits limits) {
		this(limits, MAX_WAIT);
	}

	/** @param maxWait the longest wait of a request for a place of its user */
	UserPlaces(LineLimits limits, Duration maxWait) {
		this.limits = limits;
		this.freeForAllUsers = new Semaphore(limits.requestsOfAllUsers());
		this.maxWait = maxWait;
	}

	/**
	 * Takes a place of the OpenCelium user, and waits for it when other requests of the user have each of them. Then the
	 * place counts for all users together.
	 *
	 * @param tenant the tenant of the user
	 * @param userId the ID of the user
	 * @return {@code true} when the request has a place now, and the caller must give it back; {@code false} when no
	 *         place got free in time, when too many requests of the user wait already, when all users together have as
	 *         many places as they can have, and when the thread was interrupted during the wait
	 */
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

	/** Counts a taken place for all users together, or gives it back when they have as many places as they can have. */
	private boolean countsForAllUsers(Places own) {
		if (freeForAllUsers.tryAcquire()) {
			return true;
		}
		own.free.release();
		return false;
	}

	/** Gives the place back that {@link #take} gave to a request of the OpenCelium user. */
	public void giveBack(TenantId tenant, String userId) {
		// First for all users: a waiting request of this user takes its place at once, and it must count then. Nothing can
		// fail before it, because a lost place would be lost for all users.
		freeForAllUsers.release();
		User user = new User(tenant, userId);
		places.get(user).free.release();
		leave(user);
	}

	/** @return {@code true} when no request has a place or waits for one */
	boolean isEmpty() {
		return places.isEmpty();
	}

	private void leave(User user) {
		places.computeIfPresent(user, (_, own) -> --own.requests == 0 ? null : own);
	}

	private static final class Places {

		/** A free place goes to the request that waits longest. */
		private final Semaphore free;

		/** The requests that have a place or wait for one. Only the atomic operations of the map read and change it. */
		private int requests;

		Places(int number) {
			this.free = new Semaphore(number, true);
		}

	}

	private record User(TenantId tenant, String id) {

	}

}
