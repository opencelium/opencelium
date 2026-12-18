package io.opencelium.core.user.admin;

import java.nio.CharBuffer;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.tenant.NoCurrentTenantException;
import io.opencelium.core.user.UserSessions;
import io.opencelium.core.user.store.ManagedUser;
import io.opencelium.core.user.store.ManagedUsers;
import io.opencelium.core.user.store.NewUser;
import io.opencelium.core.user.store.UserChange;
import io.opencelium.core.user.store.UserChangeResult;
import io.opencelium.core.user.store.UserMakeResult;

/**
 * The management of the OpenCelium users of the current tenant by an admin: the list, the make and the change. The
 * permission rule of the endpoint decides who may call it, so this service holds the rules of the data only. It writes
 * 1 log line for each change. The line names the admin and the OpenCelium user by user ID and the changed fields, and
 * holds no username, no email, no password and no password hash.
 */
@Service
final class UserAdminService {

	/** The role of an OpenCelium user that an admin makes without naming a role. */
	private static final Set<String> DEFAULT_ROLES = Set.of(Roles.MEMBER);

	/** The usernames without a difference between upper case and lower case; the case-sensitive order breaks a tie. */
	private static final Comparator<ManagedUser> BY_USERNAME = Comparator
		.comparing(ManagedUser::username, String.CASE_INSENSITIVE_ORDER)
		.thenComparing(ManagedUser::username);

	private static final Log log = LogFactory.getLog(UserAdminService.class);

	private final ManagedUsers users;

	private final SubjectIconService icons;

	private final UserSessions sessions;

	private final PasswordEncoder passwordEncoder;

	private final SecureRandom random = new SecureRandom();

	UserAdminService(ManagedUsers users, SubjectIconService icons, UserSessions sessions,
			PasswordEncoder passwordEncoder) {
		this.users = users;
		this.icons = icons;
		this.sessions = sessions;
		this.passwordEncoder = passwordEncoder;
	}

	/**
	 * Reads the user data of each OpenCelium user of the current tenant with 1 query, and the icon fingerprints with 1
	 * more. An admin sees each OpenCelium user of the tenant, also a locked one and one without a password.
	 *
	 * @return 1 item for each OpenCelium user of the current tenant, sorted by username for the screens; the order is
	 *         not part of the contract of the endpoint
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	List<UserData> list() {
		List<ManagedUser> all = users.readAll();
		Map<String, String> fingerprints = icons.fingerprintsOf(IconKind.USERS,
				all.stream().map(ManagedUser::id).toList());
		return all.stream().sorted(BY_USERNAME).map(user -> new UserData(user, fingerprints.get(user.id()))).toList();
	}

	/**
	 * Makes a local OpenCelium user with a generated password. The make examines each field of the command and reports
	 * each one that breaks a rule, and then it makes the OpenCelium user only when no other user has its username or its
	 * email. The service holds the password only as its characters, and core keeps only its hash. The service zeroes the
	 * characters when it makes no user, also when the make fails; the caller of a made user zeroes them after the
	 * response.
	 *
	 * @param adminId the user ID of the admin who makes the OpenCelium user, for the log line
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	MakeResult make(String adminId, MakeCommand command) {
		List<FieldError> errors = new ArrayList<>();
		String username = usernameOf(command, errors);
		String email = emailOf(command, errors);
		Set<String> roles = rolesOf(command, errors);
		if (!errors.isEmpty()) {
			return new MakeResult.Invalid(errors);
		}
		GeneratedPassword password = GeneratedPassword.generate(random);
		try {
			String hash = passwordEncoder.encode(CharBuffer.wrap(password.characters()));
			UserMakeResult stored = users.make(new NewUser(username, email, roles, hash));
			return switch (stored) {
				case UserMakeResult.Made made -> {
					log.info("The OpenCelium user " + adminId + " made the OpenCelium user " + made.user().id()
							+ " with the roles " + made.user().roles() + ".");
					yield new MakeResult.Made(new UserData(made.user(), null), password);
				}
				case UserMakeResult.UsernameTaken _ -> {
					password.erase();
					yield new MakeResult.UsernameTaken();
				}
				case UserMakeResult.EmailTaken _ -> {
					password.erase();
					yield new MakeResult.EmailTaken();
				}
			};
		}
		catch (RuntimeException failure) {
			password.erase();
			throw failure;
		}
	}

	/**
	 * Changes the email, the roles and the lock state of an OpenCelium user of the current tenant. The change examines
	 * each field that the command names and reports each one that breaks a rule, and then it changes the OpenCelium user
	 * only when no other user has the new email and the last admin rule holds. A field that the command does not name
	 * keeps its value; a command without a field changes nothing, writes no log line and gives the user as it is.
	 * <p>
	 * A lock ends each session of the OpenCelium user after the store kept it, also for a user that is locked already,
	 * so that a second lock ends the sessions when the end of the first one failed. When the end fails, the user keeps the
	 * lock, and the next refresh of the user stops, because a refresh refuses a locked user. A changed role applies to the
	 * session JWT of the user at its next refresh.
	 *
	 * @param adminId the user ID of the admin who makes the change, for the log line
	 * @param userId  the user ID of the OpenCelium user to change, also a text that is no user ID
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	ChangeResult change(String adminId, String userId, ChangeCommand command) {
		List<FieldError> errors = new ArrayList<>();
		UserChange change = changeOf(command, errors);
		if (!errors.isEmpty()) {
			return new ChangeResult.Invalid(errors);
		}
		return switch (users.change(userId, change)) {
			case UserChangeResult.Changed changed -> {
				ManagedUser user = changed.user();
				if (!change.isEmpty()) {
					log.info("The OpenCelium user " + adminId + " changed the OpenCelium user " + user.id() + ": "
							+ changedFields(change) + ".");
					if (Boolean.TRUE.equals(change.locked())) {
						sessions.endAll(user.id());
					}
				}
				yield new ChangeResult.Changed(
						new UserData(user, icons.fingerprintOf(IconKind.USERS, user.id()).orElse(null)));
			}
			case UserChangeResult.NotFound _ -> new ChangeResult.NotFound();
			case UserChangeResult.EmailTaken _ -> new ChangeResult.EmailTaken();
			case UserChangeResult.LastAdmin _ -> new ChangeResult.LastAdmin();
		};
	}

	/**
	 * @return the change of the command; its content is valid only when {@code errors} stays empty. The email and the
	 *         roles follow the rules of the make. Only the email has a value that removes it: the roles and the lock state
	 *         with the value {@code null} are an error.
	 */
	private static UserChange changeOf(ChangeCommand command, List<FieldError> errors) {
		String email = command.email() == null ? null : checkedEmail(command.email(), errors);
		Set<String> roles = null;
		if (command.names(ChangeCommand.ROLES)) {
			if (command.roles() == null) {
				errors.add(new FieldError(ChangeCommand.ROLES, FieldProblem.MISSING_FIELD));
			}
			else {
				roles = checkedRoles(command.roles(), errors);
			}
		}
		Boolean locked = null;
		if (command.names(ChangeCommand.LOCKED)) {
			if (command.locked() == null) {
				errors.add(new FieldError(ChangeCommand.LOCKED, FieldProblem.MISSING_FIELD));
			}
			else {
				locked = command.locked();
			}
		}
		return new UserChange(command.names(ChangeCommand.EMAIL), email, roles, locked);
	}

	/**
	 * The names of the changed fields for the log line, and the new roles and lock state, which name no person. The new
	 * email is not in the line.
	 */
	private static String changedFields(UserChange change) {
		List<String> fields = new ArrayList<>();
		if (change.changesEmail()) {
			fields.add(ChangeCommand.EMAIL);
		}
		if (change.roles() != null) {
			fields.add(ChangeCommand.ROLES + " " + new TreeSet<>(change.roles()));
		}
		if (change.locked() != null) {
			fields.add(ChangeCommand.LOCKED + " " + change.locked());
		}
		return String.join(", ", fields);
	}

	/** @return the username, or {@code null} after an error for the field {@value MakeCommand#USERNAME} */
	private static String usernameOf(MakeCommand command, List<FieldError> errors) {
		if (command.username() == null) {
			errors.add(new FieldError(MakeCommand.USERNAME, FieldProblem.MISSING_FIELD));
			return null;
		}
		try {
			return new Username(command.username()).value();
		}
		catch (InvalidUsernameException ex) {
			errors.add(new FieldError(MakeCommand.USERNAME, FieldProblem.of(ex.problem())));
			return null;
		}
	}

	/** @return the email as the command gives it, or {@code null} without an email or after an error */
	private static String emailOf(MakeCommand command, List<FieldError> errors) {
		return command.email() == null ? null : checkedEmail(command.email(), errors);
	}

	/**
	 * @return the roles of the command, the default role for a command without roles, or {@code null} after an error for
	 *         the field {@value MakeCommand#ROLES}
	 */
	private static Set<String> rolesOf(MakeCommand command, List<FieldError> errors) {
		return command.roles() == null ? DEFAULT_ROLES : checkedRoles(command.roles(), errors);
	}

	/** @return the email, or {@code null} after an error for the field {@value MakeCommand#EMAIL} */
	private static String checkedEmail(String email, List<FieldError> errors) {
		if (!hasEmailForm(email)) {
			errors.add(new FieldError(MakeCommand.EMAIL, FieldProblem.WRONG_FORM));
			return null;
		}
		return email;
	}

	/**
	 * @param roles the roles of the body, in which a role that is no text is {@code null}
	 * @return the roles, or {@code null} after an error for the field {@value MakeCommand#ROLES}
	 */
	private static Set<String> checkedRoles(List<String> roles, List<FieldError> errors) {
		if (!roles.stream().allMatch(role -> role != null && Roles.ALL.contains(role))) {
			errors.add(new FieldError(MakeCommand.ROLES, FieldProblem.UNKNOWN_ROLE));
			return null;
		}
		return Set.copyOf(roles);
	}

	/**
	 * The form of an email: 1 character {@code @} with at least 1 character before it and 1 after it, and no whitespace
	 * and no control character. The make does not examine more: only a message to the address shows that it exists.
	 */
	private static boolean hasEmailForm(String email) {
		int at = email.indexOf('@');
		return at > 0 && at < email.length() - 1 && email.indexOf('@', at + 1) < 0 && email.codePoints()
			.noneMatch(codePoint -> Username.isWhitespace(codePoint) || Character.isISOControl(codePoint));
	}

}
