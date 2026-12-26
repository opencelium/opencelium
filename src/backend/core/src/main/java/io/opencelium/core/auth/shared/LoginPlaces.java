package io.opencelium.core.auth.shared;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * The places of the logins that wait for an external login server.
 */
public final class LoginPlaces {

	/** The places of the application. */
	public LoginPlaces() {
		this(0, 0, Duration.ZERO);
	}

	/**
	 * @param logins        how many logins can have a place at the same time
	 * @param waitingLogins how many more logins can wait for a place at the same time
	 * @param maxWait       the longest wait of a login for a place
	 */
	LoginPlaces(int logins, int waitingLogins, Duration maxWait) {
	}

	/**
	 * Does the part of a login that waits for the external login server in a place.
	 *
	 * @return the result of that part
	 */
	public <T> T inAPlace(Supplier<T> login) {
		return login.get();
	}

}
