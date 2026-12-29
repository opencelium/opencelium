package io.opencelium.core.auth.totp;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.session.SessionService;
import io.opencelium.core.user.UserSessions;

/**
 * The TOTP challenges end first: after that, no earlier password completes a login with TOTP, and the end of the
 * sessions also ends a session that such a login started just before. A login that starts its session only after both
 * steps keeps it.
 */
@Service
final class UserLoginsEnd implements UserSessions {

	private final TotpChallenges challenges;

	private final SessionService sessions;

	UserLoginsEnd(TotpChallenges challenges, SessionService sessions) {
		this.challenges = challenges;
		this.sessions = sessions;
	}

	@Override
	public void endAll(String userId) {
		challenges.endAllOfUser(userId);
		sessions.endAll(userId);
	}

	@Override
	public void endAllExcept(String userId, String keptSessionId) {
		challenges.endAllOfUser(userId);
		sessions.endAllExcept(userId, keptSessionId);
	}

}
