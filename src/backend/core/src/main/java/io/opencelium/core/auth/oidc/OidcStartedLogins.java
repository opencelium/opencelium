package io.opencelium.core.auth.oidc;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * Keeps the login records of the started OIDC logins and limits their number, so that they use only a small part of the
 * database. A new login always starts: above the limit, the login record of the oldest login goes. An answer of the IdP
 * for that login then finds no login record, and the person starts the login again.
 * <p>
 * Each process counts the logins that it started itself, only in memory, so a start needs no count in the database and
 * the count starts at 0 after a restart of core. A login counts until its end, also when the IdP answered it already: the
 * delete of a login record that is not there changes nothing. The number is a value of the code and not a setting. It is
 * far above the logins that the persons of an installation start in the life of a login record.
 */
final class OidcStartedLogins {

	private static final int MAX_LOGINS = 100_000;

	private final OidcLoginRepository logins;

	private final Clock clock;

	private final int maxLogins;

	/** The oldest login is the first. Each access holds the lock of this object. */
	private final Deque<StartedLogin> started = new ArrayDeque<>();

	/** The started logins with the limit of the application. */
	OidcStartedLogins(OidcLoginRepository logins, Clock clock) {
		this(logins, clock, MAX_LOGINS);
	}

	/**
	 * @param logins    the login records in the database
	 * @param clock     the clock of core, for the end of a login
	 * @param maxLogins how many logins that did not end keep their login record
	 */
	OidcStartedLogins(OidcLoginRepository logins, Clock clock, int maxLogins) {
		this.logins = logins;
		this.clock = clock;
		this.maxLogins = maxLogins;
	}

	/**
	 * Keeps the login record of a new login. When too many logins started, it also deletes the login record of the oldest
	 * one.
	 *
	 * @throws IllegalArgumentException when the login record is not of the current tenant
	 */
	void keep(OidcLoginRecord login) {
		String id = logins.insert(login);
		// Outside the lock, so that a slow database does not hold up the other starts.
		add(new StartedLogin(id, login.expiresAt())).ifPresent(oldest -> logins.delete(oldest.recordId()));
	}

	/** @return the oldest login, which does not count any more, when there are too many with the new one */
	private synchronized Optional<StartedLogin> add(StartedLogin login) {
		Instant now = clock.instant();
		while (!started.isEmpty() && !now.isBefore(started.getFirst().end())) {
			started.removeFirst();
		}
		started.addLast(login);
		return started.size() > maxLogins ? Optional.of(started.removeFirst()) : Optional.empty();
	}

	/**
	 * @param recordId the ID of the login record
	 * @param end      the end of the login: the database removes the login record after it
	 */
	private record StartedLogin(String recordId, Instant end) {

	}

}
