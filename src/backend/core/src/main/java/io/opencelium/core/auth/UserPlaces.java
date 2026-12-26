package io.opencelium.core.auth;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.opencelium.common.tenant.TenantId;

/**
 * The places of 1 line of requests: each OpenCelium user has 1, so this process handles 1 request of the line at a time for
 * the user. Another request of the same user waits for the place. A request that waits holds its request thread, so the
 * wait is short, and only a few requests of a user can wait: 1 user must not hold each thread of the server.
 */
final class UserPlaces {

	/** The longest wait of a request for the place of its user. */
	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	private final int maxWaitingRequests;

	private final Duration maxWait;

	/** Only the users with a request that has the place or waits for it, so that the map does not grow with each user. */
	private final ConcurrentMap<User, Place> places = new ConcurrentHashMap<>();

	/**
	 * The places of the application.
	 *
	 * @param maxWaitingRequests how many requests of 1 user can wait for its place at the same time
	 */
	UserPlaces(int maxWaitingRequests) {
		this(maxWaitingRequests, MAX_WAIT);
	}

	UserPlaces(LineLimits limits) {
		this(limits.waitingRequestsOfAUser());
	}

	UserPlaces(LineLimits limits, Duration maxWait) {
		this(limits.waitingRequestsOfAUser(), maxWait);
	}

	/** @param maxWait the longest wait of a request for the place of its user */
	UserPlaces(int maxWaitingRequests, Duration maxWait) {
		this.maxWaitingRequests = maxWaitingRequests;
		this.maxWait = maxWait;
	}

	/**
	 * Takes the place of the OpenCelium user, and waits for it when another request of the user has it.
	 *
	 * @return {@code true} when the request has the place now, and the caller must give it back; {@code false} when the
	 *         place did not get free in time, when too many requests of the user wait already, and when the thread was
	 *         interrupted during the wait
	 */
	boolean take(UserPrincipal principal) {
		User user = User.of(principal);
		AtomicBoolean canWait = new AtomicBoolean();
		Place place = places.compute(user, (_, current) -> {
			Place used = current == null ? new Place() : current;
			canWait.set(used.requests <= maxWaitingRequests);
			used.requests++;
			return used;
		});
		boolean taken = false;
		try {
			taken = place.free.tryAcquire(canWait.get() ? maxWait.toNanos() : 0, TimeUnit.NANOSECONDS);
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

	/** Gives the place back that {@link #take} gave to a request of the OpenCelium user. */
	void giveBack(UserPrincipal principal) {
		User user = User.of(principal);
		places.get(user).free.release();
		leave(user);
	}

	/** @return {@code true} when no request has a place or waits for one */
	boolean isEmpty() {
		return places.isEmpty();
	}

	private void leave(User user) {
		places.computeIfPresent(user, (_, place) -> --place.requests == 0 ? null : place);
	}

	private static final class Place {

		/** The place goes to the request that waits longest. */
		private final Semaphore free = new Semaphore(1, true);

		/** The requests that have the place or wait for it. Only the atomic operations of the map read and change it. */
		private int requests;

	}

	private record User(TenantId tenant, String id) {

		static User of(UserPrincipal principal) {
			return new User(principal.tenantId(), principal.userId());
		}

	}

}
