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

/**
 * The change of the own password and of the own email of a local OpenCelium user, with its current password. The user
 * feature holds the rules of the stored data: the lock, the comparison of the current password, the email in use and
 * the write. This service holds the rules of the request: the deployment mode, the form of the new value, and the end
 * of the other sessions after a new password.
 * <p>
 * Each operation gives a result, and a refusal is a result too: it names its cause and carries a reason for the log. A
 * reason holds the ID of the user when core knows it, and never a password, an email or a token. The steps of each
 * operation run in the order of its comment, and the order is a part of the rule. Each operation zeroes the arrays of
 * the passwords that it gets, also when it refuses or fails. The user feature zeroes them too after its own use, which
 * is harmless; this service must do it for the refusals that come before that call.
 */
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

	/**
	 * Changes the password of the user of the session. The steps run in this order, and each refusal changes nothing:
	 * <ol>
	 * <li>The cloud mode refuses each call with {@link Refusal#NOT_LOCAL_USER}, before it reads a user: the Service
	 * Portal holds the password of each user of a tenant.</li>
	 * <li>A new password that breaks a password rule gets {@link Refusal#INVALID_PASSWORD}, before the compare of the
	 * current password.</li>
	 * <li>The user feature examines the user and writes the new password hash: a user that does not exist any more
	 * gets {@link Refusal#USER_DELETED}, a user with an LDAP link, an OIDC link or no password hash gets
	 * {@link Refusal#NOT_LOCAL_USER}, a locked user gets {@link Refusal#USER_LOCKED}, and a current password that is
	 * not the password of the user gets {@link Refusal#WRONG_PASSWORD}.</li>
	 * <li>After the write, core ends each other session of the user and each open TOTP login of it, and keeps the
	 * session of the request. When that end fails, the user keeps the new password, the service writes a warning, and
	 * the failure leaves the service: a second change of the password ends the sessions.</li>
	 * </ol>
	 *
	 * @param principal       the user of the session
	 * @param currentPassword the current password; zeroed
	 * @param newPassword     the new password; zeroed
	 */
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
			erase(currentPassword);
			erase(newPassword);
		}
	}

	/**
	 * Changes the email of the user of the session. The steps run in this order, and each refusal changes nothing:
	 * <ol>
	 * <li>The cloud mode refuses each call with {@link Refusal#NOT_LOCAL_USER}, before it reads a user: the Service
	 * Portal holds the email of each user of a tenant.</li>
	 * <li>An email without the form of an email gets {@link Refusal#INVALID_EMAIL}, before the compare of the current
	 * password.</li>
	 * <li>The user feature examines the user and writes the email, in the order of the password change, and then
	 * examines the email: the compare of the current password comes before the search for another user with the
	 * email, so that a request without the password finds out no email in use. Another user with the email, or with
	 * the email as its username, gets {@link Refusal#EMAIL_TAKEN}.</li>
	 * </ol>
	 * The change ends no session: a session holds no email.
	 *
	 * @param principal       the user of the session
	 * @param currentPassword the current password; zeroed
	 * @param email           the new email
	 */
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

	/**
	 * Ends each other session and each open TOTP login of the user and keeps the session of the request. A failure
	 * writes a warning with the user ID and leaves the method: the password of the user changed already, and a second
	 * change of the password ends the sessions.
	 */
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

	/** Zeroes the characters of a password. */
	private static void erase(char[] password) {
		Arrays.fill(password, '\0');
	}

}
