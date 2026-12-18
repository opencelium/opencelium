package io.opencelium.core.auth.totp;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.session.SessionService;
import io.opencelium.core.user.UserSessions;

/**
 * Ends the logins of 1 OpenCelium user of the current tenant: each TOTP challenge that a correct password gave and that
 * no TOTP code completed yet, and each session. It implements the contract of the user feature, and it sits in the part
 * of the TOTP, because that part uses the sessions, and the sessions use no other part.
 * <p>
 * The challenges end first. A login with a TOTP challenge uses the challenge record before it starts its session, so
 * after the delete of the challenge records no TOTP challenge that an earlier password gave completes a login, and the
 * delete of the session records that follows also ends each session that such a login started before the delete. A
 * login that used its challenge record before the first delete and starts its session after the second one keeps that
 * session. The end of all sessions but 1 keeps the session of the caller and ends everything else in the same order.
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
