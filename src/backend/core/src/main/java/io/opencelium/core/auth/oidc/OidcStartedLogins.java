package io.opencelium.core.auth.oidc;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * The start of a login is open to each caller: without a limit, the login records could fill the database. Each process
 * counts only the logins that it started itself, and from 0 after a restart.
 */
final class OidcStartedLogins {

	private static final int MAX_LOGINS = 100_000;

	private final OidcLoginRepository logins;

	private final Clock clock;

	private final int maxLogins;

	private final Deque<StartedLogin> started = new ArrayDeque<>();

	OidcStartedLogins(OidcLoginRepository logins, Clock clock) {
		this(logins, clock, MAX_LOGINS);
	}

	OidcStartedLogins(OidcLoginRepository logins, Clock clock, int maxLogins) {
		this.logins = logins;
		this.clock = clock;
		this.maxLogins = maxLogins;
	}

	void keep(OidcLoginRecord login) {
		String id = logins.insert(login);
		// Outside the lock, so that a slow database does not hold up the other starts.
		add(new StartedLogin(id, login.expiresAt())).ifPresent(oldest -> logins.delete(oldest.recordId()));
	}

	private synchronized Optional<StartedLogin> add(StartedLogin login) {
		Instant now = clock.instant();
		while (!started.isEmpty() && !now.isBefore(started.getFirst().end())) {
			started.removeFirst();
		}
		started.addLast(login);
		return started.size() > maxLogins ? Optional.of(started.removeFirst()) : Optional.empty();
	}

	private record StartedLogin(String recordId, Instant end) {

	}

}
