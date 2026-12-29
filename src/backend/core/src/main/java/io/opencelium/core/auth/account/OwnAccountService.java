package io.opencelium.core.auth.account;

import java.util.Arrays;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.auth.account.OwnAccountResult.Refusal;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.user.EmailForm;
import io.opencelium.core.user.OwnEmailResult;
import io.opencelium.core.user.OwnPasswordResult;
import io.opencelium.core.user.PasswordProblem;
import io.opencelium.core.user.PasswordRules;
import io.opencelium.core.user.UserService;
import io.opencelium.core.user.UserSessions;

@Service
final class OwnAccountService {

	private static final Log log = LogFactory.getLog(OwnAccountService.class);

	private final DeploymentMode mode;

	private final UserService users;

	private final UserSessions sessions;

	OwnAccountService(OpenCeliumProperties properties, UserService users, UserSessions sessions) {
		this.mode = properties.deploymentMode();
		this.users = users;
		this.sessions = sessions;
	}

	OwnAccountResult changePassword(UserPrincipal principal, char[] currentPassword, char[] newPassword) {
		try {
			if (mode == DeploymentMode.CLOUD) {
				return cloudRefusal();
			}
			Optional<PasswordProblem> problem = PasswordRules.problemOf(newPassword);
			if (problem.isPresent()) {
				return new OwnAccountResult.Refused(Refusal.INVALID_PASSWORD,
						"the new password of the OpenCelium user " + principal.userId() + " breaks the password rule "
								+ problem.get());
			}
			return switch (users.changeOwnPassword(principal.userId(), currentPassword, newPassword)) {
				case OwnPasswordResult.Changed _ -> {
					log.info("The OpenCelium user " + principal.userId() + " changed its own password.");
					endOtherSessions(principal);
					yield new OwnAccountResult.Changed();
				}
				case OwnPasswordResult.UserNotFound _ -> userDeleted(principal);
				case OwnPasswordResult.NotLocal _ -> notLocal(principal);
				case OwnPasswordResult.Locked _ -> locked(principal);
				case OwnPasswordResult.WrongPassword _ -> wrongPassword(principal);
			};
		}
		finally {
			// The user service zeroes only the arrays that it gets, and the refusals above come before its call.
			erase(currentPassword);
			erase(newPassword);
		}
	}

	OwnAccountResult changeEmail(UserPrincipal principal, char[] currentPassword, String email) {
		try {
			if (mode == DeploymentMode.CLOUD) {
				return cloudRefusal();
			}
			if (!EmailForm.hasForm(email)) {
				return new OwnAccountResult.Refused(Refusal.INVALID_EMAIL,
						"the new email of the OpenCelium user " + principal.userId() + " has not the form of an email");
			}
			return switch (users.changeOwnEmail(principal.userId(), currentPassword, email)) {
				case OwnEmailResult.Changed _ -> {
					log.info("The OpenCelium user " + principal.userId() + " changed its own email.");
					yield new OwnAccountResult.Changed();
				}
				case OwnEmailResult.UserNotFound _ -> userDeleted(principal);
				case OwnEmailResult.NotLocal _ -> notLocal(principal);
				case OwnEmailResult.Locked _ -> locked(principal);
				case OwnEmailResult.WrongPassword _ -> wrongPassword(principal);
				case OwnEmailResult.EmailTaken _ -> new OwnAccountResult.Refused(Refusal.EMAIL_TAKEN,
						"another OpenCelium user has the new email of the OpenCelium user " + principal.userId());
			};
		}
		finally {
			erase(currentPassword);
		}
	}

	/** The failure also goes to the user: the other sessions that the old password started can still be open. */
	private void endOtherSessions(UserPrincipal principal) {
		try {
			sessions.endAllExcept(principal.userId(), principal.sessionId());
		}
		catch (RuntimeException failure) {
			log.warn("The other sessions of the OpenCelium user " + principal.userId() + " did not end after its"
					+ " password changed; a second change of the password ends them.", failure);
			throw failure;
		}
	}

	private static OwnAccountResult.Refused cloudRefusal() {
		return new OwnAccountResult.Refused(Refusal.NOT_LOCAL_USER, "the deployment mode is cloud");
	}

	private static OwnAccountResult.Refused userDeleted(UserPrincipal principal) {
		return new OwnAccountResult.Refused(Refusal.USER_DELETED, "the OpenCelium user " + principal.userId()
				+ " of the session " + principal.sessionId() + " does not exist");
	}

	private static OwnAccountResult.Refused notLocal(UserPrincipal principal) {
		return new OwnAccountResult.Refused(Refusal.NOT_LOCAL_USER, "the OpenCelium user " + principal.userId()
				+ " has an LDAP link, an OIDC link or no password in core");
	}

	private static OwnAccountResult.Refused locked(UserPrincipal principal) {
		return new OwnAccountResult.Refused(Refusal.USER_LOCKED, "the OpenCelium user " + principal.userId()
				+ " is locked");
	}

	private static OwnAccountResult.Refused wrongPassword(UserPrincipal principal) {
		return new OwnAccountResult.Refused(Refusal.WRONG_PASSWORD, "the current password of the OpenCelium user "
				+ principal.userId() + " is not correct");
	}

	private static void erase(char[] password) {
		Arrays.fill(password, '\0');
	}

}
