package io.opencelium.core.variables.store;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableView;

/**
 * The global variables of a tenant: the make and the read of 1 global variable.
 * <p>
 * A make examines each field of the body, and only a body without an error reaches the database. The unique index of
 * the database decides if the name is in use, so that of 2 makes with the same name at the same time only 1 keeps its
 * global variable.
 * <p>
 * A read finds the global variable with the access condition of the access control, and then asks the access control
 * for the access level, which the read form shows. A key that no global variable of the current tenant has and a global
 * variable without an access level for the reader give the same result.
 */
@Service
class GlobalVariableService {

	private static final long FIRST_REVISION = 1;

	/** The number of random bytes of a global variable key: 128 bits. */
	private static final int KEY_BYTES = 16;

	/**
	 * The source of the keys. The key gives no access and holds no secret, but the next key must not be guessable from
	 * the last one, so that a key shows nothing about another make.
	 */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private final GlobalVariableRepository variables;

	private final UsernameLookup users;

	private final ResourceAccess access;

	GlobalVariableService(GlobalVariableRepository variables, UsernameLookup users, ResourceAccess access) {
		this.variables = variables;
		this.users = users;
		this.access = access;
	}

	/**
	 * Makes a new global variable without an ACL entry.
	 *
	 * @param owner the OpenCelium user who makes the global variable; its owner
	 * @param body  the body of the make, not examined yet
	 * @return what the make did; core keeps nothing for each result other than {@link MakeResult.Made}
	 * @throws IllegalStateException when the owner is no user of the current tenant; core keeps nothing
	 */
	MakeResult make(UserPrincipal owner, GlobalVariableBody body) {
		MakeFields fields = MakeFields.examine(body);
		if (!fields.errors().isEmpty()) {
			return new MakeResult.Invalid(fields.errors());
		}
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		GlobalVariableDocument variable = new GlobalVariableDocument(newKey(), owner.tenantId().value(), owner.userId(),
				fields.name(), GlobalVariableDocument.nameKeyOf(fields.name()), fields.value(), fields.description(),
				List.of(), FIRST_REVISION);
		try {
			variables.insert(variable);
		}
		catch (DuplicateKeyException inUse) {
			return new MakeResult.NameInUse();
		}
		AccessLevel level = access.levelOf(owner.userId(), ruleOf(variable)).orElseThrow();
		return new MakeResult.Made(viewOf(variable, username, level));
	}

	/**
	 * Reads 1 global variable of the current tenant for an OpenCelium user with an access level on it.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param key    the global variable key
	 * @return the read form with the revision number; nothing when no global variable of the current tenant has the key
	 *         and when the reader has no access level on it, so that the caller cannot tell the 2 cases apart
	 * @throws IllegalStateException when a stored ACL entry of the global variable is unreadable
	 */
	Optional<GlobalVariableView> read(UserPrincipal reader, String key) {
		return variables.findWithAccessByKey(reader.userId(), key)
			.flatMap(stored -> access.require(reader.userId(), ruleOf(stored), AccessLevel.VIEW)
				.map(level -> viewOf(stored, usernameOf(stored.owner()), level)));
	}

	private static AccessRule ruleOf(GlobalVariableDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	/** @return the current username; {@code null} when the current tenant has no user with the ID */
	private String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

	private static GlobalVariableView viewOf(GlobalVariableDocument stored, String username, AccessLevel level) {
		return new GlobalVariableView(stored.id(), stored.name(), stored.value(), stored.description(), username, level,
				stored.revision());
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
