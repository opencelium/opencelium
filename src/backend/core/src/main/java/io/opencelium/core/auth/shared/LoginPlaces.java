package io.opencelium.core.auth.shared;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Limits the logins that wait for an external login server at the same time in this process, so that they do not delay
 * the other requests. The limit is for all logins of the server together. Another login waits for a place for a short
 * time, and only a few logins can wait.
 * <p>
 * The numbers are values of the code and not settings: they fit the number of requests that core handles at the same
 * time.
 */
public final class LoginPlaces {

	private static final int LOGINS = 20;

	private static final int WAITING_LOGINS = 20;

	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	/** The logins that can have a place or wait for one. A login above this number is busy at once. */
	private final Semaphore admitted;

	/** The free places. A place goes to the login that waits longest. */
	private final Semaphore free;

	private final Duration maxWait;

	/** The places of the application for 1 kind of external login server. */
	public LoginPlaces() {
		this(LOGINS, WAITING_LOGINS, MAX_WAIT);
	}

	/**
	 * @param logins        how many logins can have a place at the same time
	 * @param waitingLogins how many more logins can wait for a place at the same time
	 * @param maxWait       the longest wait of a login for a place
	 */
	LoginPlaces(int logins, int waitingLogins, Duration maxWait) {
		this.admitted = new Semaphore(logins + waitingLogins);
		this.free = new Semaphore(logins, true);
		this.maxWait = maxWait;
	}

	/**
	 * Does the part of a login that waits for the external login server in a place, and gives the place back at the end of
	 * that part, also after an exception. That part must not ask for a second place: it would wait for the logins that wait
	 * for it.
	 *
	 * @return the result of that part
	 * @throws LoginPlacesBusyException when no place got free in time, when too many logins wait already, or when the
	 *                                  thread was interrupted during the wait; that part of the login did not run
	 */
	public <T> T inAPlace(Supplier<T> login) {
		if (!admitted.tryAcquire()) {
			throw new LoginPlacesBusyException();
		}
		try {
			if (!takeAPlace()) {
				throw new LoginPlacesBusyException();
			}
			try {
				return login.get();
			}
			finally {
				free.release();
			}
		}
		finally {
			admitted.release();
		}
	}

	private boolean takeAPlace() {
		try {
			return free.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

}
