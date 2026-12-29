package io.opencelium.core.auth.shared;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class LoginPlaces {

	/**
	 * The LDAP logins and the OIDC logins each have their own places, and a login in a place and a login that waits
	 * each hold a request thread. The sum must stay far below the 200 threads that Tomcat has by default.
	 */
	private static final int LOGINS = 20;

	private static final int WAITING_LOGINS = 20;

	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	private final Semaphore admitted;

	private final Semaphore free;

	private final Duration maxWait;

	public LoginPlaces() {
		this(LOGINS, WAITING_LOGINS, MAX_WAIT);
	}

	LoginPlaces(int logins, int waitingLogins, Duration maxWait) {
		this.admitted = new Semaphore(logins + waitingLogins);
		this.free = new Semaphore(logins, true);
		this.maxWait = maxWait;
	}

	/** {@code login} must not ask for a second place: it would wait for the logins that wait for it. */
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
