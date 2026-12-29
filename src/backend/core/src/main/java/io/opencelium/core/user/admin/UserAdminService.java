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
import io.opencelium.core.authz.StoredTenantAdmin;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.user.EmailForm;
import io.opencelium.core.user.UserSessions;
import io.opencelium.core.user.store.ManagedUser;
import io.opencelium.core.user.store.ManagedUsers;
import io.opencelium.core.user.store.NewUser;
import io.opencelium.core.user.store.UserChange;
import io.opencelium.core.user.store.UserChangeResult;
import io.opencelium.core.user.store.UserMakeResult;
import io.opencelium.core.user.store.UserPasswordResult;
import io.opencelium.core.user.store.UserTotpResult;

@Service
final class UserAdminService {

	private static final Set<String> DEFAULT_ROLES = Set.of(Roles.MEMBER);

	private static final Comparator<ManagedUser> BY_USERNAME = Comparator
		.comparing(ManagedUser::username, String.CASE_INSENSITIVE_ORDER)
		.thenComparing(ManagedUser::username);

	private static final Log log = LogFactory.getLog(UserAdminService.class);

	private final ManagedUsers users;

	private final SubjectIconService icons;

	private final UserSessions sessions;

	private final PasswordEncoder passwordEncoder;

	private final RemovedTotpSecrets totpSecrets;

	private final StoredTenantAdmin tenantAdmin;

	private final SecureRandom random = new SecureRandom();

	UserAdminService(ManagedUsers users, SubjectIconService icons, UserSessions sessions,
			PasswordEncoder passwordEncoder, RemovedTotpSecrets totpSecrets, StoredTenantAdmin tenantAdmin) {
		this.users = users;
		this.icons = icons;
		this.sessions = sessions;
		this.passwordEncoder = passwordEncoder;
		this.totpSecrets = totpSecrets;
		this.tenantAdmin = tenantAdmin;
	}

	List<UserData> list() {
		List<ManagedUser> all = users.readAll();
		Map<String, String> fingerprints = icons.fingerprintsOf(IconKind.USERS,
				all.stream().map(ManagedUser::id).toList());
		return all.stream().sorted(BY_USERNAME).map(user -> new UserData(user, fingerprints.get(user.id()))).toList();
	}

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
			// Asked again, also in change(): the body can arrive a long time after the method security ran.
			tenantAdmin.require();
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

	ChangeResult change(String adminId, String userId, ChangeCommand command) {
		List<FieldError> errors = new ArrayList<>();
		UserChange change = changeOf(command, errors);
		if (!errors.isEmpty()) {
			return new ChangeResult.Invalid(errors);
		}
		tenantAdmin.require();
		return switch (users.change(userId, change)) {
			case UserChangeResult.Changed changed -> {
				ManagedUser user = changed.user();
				if (!change.isEmpty()) {
					log.info("The OpenCelium user " + adminId + " changed the OpenCelium user " + user.id() + ": "
							+ changedFields(change) + ".");
					// Also for a locked user: the end of its sessions can have failed at the first lock.
					if (Boolean.TRUE.equals(change.locked())) {
						sessions.endAll(user.id());
					}
				}
				yield new ChangeResult.Changed(
						new UserData(user, icons.fingerprintOf(IconKind.USERS, user.id()).orElse(null)));
			}
			case UserChangeResult.NotFound _ -> new ChangeResult.NotFound();
			case UserChangeResult.EmailTaken _ -> new ChangeResult.EmailTaken();
			case UserChangeResult.RolesSetByLogin _ -> new ChangeResult.RolesSetByLogin();
			case UserChangeResult.LastAdmin _ -> new ChangeResult.LastAdmin();
		};
	}

	PasswordResetResult resetPassword(String adminId, String userId) {
		GeneratedPassword password = GeneratedPassword.generate(random);
		try {
			String hash = passwordEncoder.encode(CharBuffer.wrap(password.characters()));
			return switch (users.replacePassword(userId, hash)) {
				case UserPasswordResult.Replaced replaced -> {
					log.info("The OpenCelium user " + adminId + " changed the OpenCelium user " + replaced.userId()
							+ ": password.");
					endSessions(replaced.userId());
					yield new PasswordResetResult.Reset(password);
				}
				case UserPasswordResult.NotFound _ -> {
					password.erase();
					yield new PasswordResetResult.NotFound();
				}
				case UserPasswordResult.NotLocal _ -> {
					password.erase();
					yield new PasswordResetResult.NotLocalUser();
				}
			};
		}
		catch (RuntimeException failure) {
			password.erase();
			throw failure;
		}
	}

	boolean resetTotp(String adminId, String userId) {
		return switch (users.removeTotp(userId)) {
			case UserTotpResult.Removed removed -> {
				log.info("The OpenCelium user " + adminId + " changed the OpenCelium user " + removed.userId()
						+ ": totp.");
				totpSecrets.deleteAll(removed);
				yield true;
			}
			case UserTotpResult.NoTotpData _ -> true;
			case UserTotpResult.NotFound _ -> false;
		};
	}

	/** The failure also goes to the admin: the sessions that the old password started can still be open. */
	private void endSessions(String userId) {
		try {
			sessions.endAll(userId);
		}
		catch (RuntimeException failure) {
			log.warn("The sessions of the OpenCelium user " + userId + " did not end after its password changed;"
					+ " a second reset of the password ends them.", failure);
			throw failure;
		}
	}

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

	/** For the log, so without the new email. */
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

	private static String emailOf(MakeCommand command, List<FieldError> errors) {
		return command.email() == null ? null : checkedEmail(command.email(), errors);
	}

	private static Set<String> rolesOf(MakeCommand command, List<FieldError> errors) {
		return command.roles() == null ? DEFAULT_ROLES : checkedRoles(command.roles(), errors);
	}

	private static String checkedEmail(String email, List<FieldError> errors) {
		if (!EmailForm.hasForm(email)) {
			errors.add(new FieldError(MakeCommand.EMAIL, FieldProblem.WRONG_FORM));
			return null;
		}
		return email;
	}

	private static Set<String> checkedRoles(List<String> roles, List<FieldError> errors) {
		if (!roles.stream().allMatch(role -> role != null && Roles.ALL.contains(role))) {
			errors.add(new FieldError(MakeCommand.ROLES, FieldProblem.UNKNOWN_ROLE));
			return null;
		}
		return Set.copyOf(roles);
	}

}
