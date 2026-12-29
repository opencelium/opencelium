package io.opencelium.core.user.store;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.authz.StoredSender;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.user.TotpBlock;
import io.opencelium.core.user.TotpState;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Each change is 1 update in the database and never a save of a document that was read before: the save would overwrite
 * the change of another request, for example a lock.
 */
@Repository
class UserRepository {

	private final TenantDocuments documents;

	UserRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	UserDocument insert(UserDocument user) {
		return documents.insert(user);
	}

	Optional<UserDocument> findByUsername(String username) {
		return documents.findOne(UserDocument.class, where(UserDocument.USERNAME).is(username));
	}

	Optional<UserDocument> findByEmail(String email) {
		return documents.findOne(UserDocument.class, where(UserDocument.EMAIL).is(email));
	}

	/**
	 * The first 2 conditions let MongoDB use the index, which it does not use for {@code elemMatch} alone. The third
	 * needs both values in the same link.
	 */
	Optional<UserDocument> findByOidcLink(String issuer, String subject) {
		String issuerField = UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_ISSUER;
		String subjectField = UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_SUBJECT;
		return documents.findOne(UserDocument.class, new Criteria().andOperator(where(issuerField).is(issuer),
				where(subjectField).is(subject), where(UserDocument.OIDC_LINKS)
					.elemMatch(where(UserDocument.OIDC_ISSUER).is(issuer).and(UserDocument.OIDC_SUBJECT).is(subject))));
	}

	Optional<UserDocument> findByLdapLink(UserDocument.LdapLink link) {
		return documents.findOne(UserDocument.class,
				where(UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DIRECTORY_ID).is(link.directoryId())
					.and(UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DN)
					.is(link.dn()));
	}

	/**
	 * Repeats the checks of the caller: since its read, the user can be locked, have a delete mark, or have another
	 * email or one that it set itself.
	 */
	long addOidcLinkIfUnlocked(String id, String email, UserDocument.OidcLink link) {
		return documents.update(UserDocument.class,
				where(UserDocument.ID).is(id)
					.and(UserDocument.LOCKED)
					.is(false)
					.and(UserDocument.DELETE_MARK)
					.is(null)
					.and(UserDocument.EMAIL)
					.is(email)
					.and(UserDocument.EMAIL_SET_BY_USER)
					.ne(true),
				new Update().addToSet(UserDocument.OIDC_LINKS, link));
	}

	long startTotpSetupIfUnchanged(String id, SecretReference replaced, SecretReference secret) {
		Criteria unchangedTotp = replaced == null ? where(UserDocument.TOTP).is(null)
				: new Criteria().andOperator(
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE)
							.is(TotpState.SETUP.name()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
							.is(replaced.id()));
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.PASSWORD_HASH).ne(null),
						where(UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_ISSUER).exists(false),
						where(UserDocument.DELETE_MARK).is(null), unchangedTotp),
				new Update().set(UserDocument.TOTP, new UserDocument.Totp(TotpState.SETUP, secret)));
	}

	long turnOnTotpIfSetupUnchanged(String id, SecretReference setupSecret, List<SecretReference> recoveryCodes,
			long timeStep) {
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE)
							.is(TotpState.SETUP.name()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
							.is(setupSecret.id())),
				new Update().set(UserDocument.TOTP,
						new UserDocument.Totp(TotpState.ON, setupSecret, recoveryCodes, timeStep)));
	}

	/**
	 * Accepts each code 1 time, also for 2 requests at the same time, and no code of a TOTP secret that the user
	 * replaced since the comparison.
	 */
	long useTotpTimeStepIfLater(String id, SecretReference comparedSecret, long timeStep, Instant now) {
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
							.is(comparedSecret.id()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_LAST_TIME_STEP).lt(timeStep),
						noBlockAt(now)),
				new Update().set(UserDocument.TOTP + "." + UserDocument.TOTP_LAST_TIME_STEP, timeStep)
					.set(blockField(UserDocument.BLOCK_WRONG_CODES), 0));
	}

	long useRecoveryCodeIfUnused(String id, SecretReference used, Instant now) {
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_RECOVERY_CODES + "." + UserDocument.SECRET_ID)
							.is(used.id()),
						noBlockAt(now)),
				new Update().pull(UserDocument.TOTP + "." + UserDocument.TOTP_RECOVERY_CODES, used)
					.set(blockField(UserDocument.BLOCK_WRONG_CODES), 0));
	}

	long unsetTotpIfTimeStepLater(String id, SecretReference comparedSecret, long timeStep, Instant now) {
		return documents.update(UserDocument.class,
				totpOnWithoutBlock(id, comparedSecret, now,
						where(UserDocument.TOTP + "." + UserDocument.TOTP_LAST_TIME_STEP).lt(timeStep)),
				new Update().unset(UserDocument.TOTP));
	}

	long unsetTotpIfRecoveryCodeUnused(String id, SecretReference comparedSecret, SecretReference used, Instant now) {
		return documents.update(UserDocument.class,
				totpOnWithoutBlock(id, comparedSecret, now,
						where(UserDocument.TOTP + "." + UserDocument.TOTP_RECOVERY_CODES + "." + UserDocument.SECRET_ID)
							.is(used.id())),
				new Update().unset(UserDocument.TOTP));
	}

	long replaceTotpBlockIfUnchanged(String id, TotpBlock read, TotpBlock changed) {
		Criteria wrongCodes = where(blockField(UserDocument.BLOCK_WRONG_CODES));
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name()),
						// A user document without a TOTP block has no count.
						read.wrongCodes() == 0 ? wrongCodes.in(0, null) : wrongCodes.is(read.wrongCodes()),
						where(blockField(UserDocument.BLOCK_END)).is(read.end())),
				new Update().set(UserDocument.TOTP + "." + UserDocument.TOTP_BLOCK, changed));
	}

	long replaceTotpBlock(String id, TotpBlock changed) {
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name())),
				new Update().set(UserDocument.TOTP + "." + UserDocument.TOTP_BLOCK, changed));
	}

	long resetWrongCodesIfNoBlock(String id, Instant now) {
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name()),
						noBlockAt(now)),
				new Update().set(blockField(UserDocument.BLOCK_WRONG_CODES), 0));
	}

	Optional<UserDocument> findById(String id) {
		return documents.findOne(UserDocument.class, where(UserDocument.ID).is(id));
	}

	Optional<NamedUser> findNamedById(String id) {
		return findNamed(where(UserDocument.ID).is(id));
	}

	Optional<NamedUser> findNamedWithoutDeleteMarkById(String id) {
		return findNamed(where(UserDocument.ID).is(id).and(UserDocument.DELETE_MARK).is(null));
	}

	private Optional<NamedUser> findNamed(Criteria condition) {
		List<Document> found = documents.findFields(UserDocument.class, condition, Sort.unsorted(), UserDocument.USERNAME);
		return found.stream()
			.findFirst()
			.map(fields -> new NamedUser(fields.get(UserDocument.ID).toString(), fields.getString(UserDocument.USERNAME)));
	}

	long putDeleteMark(String id, String senderId) {
		return documents.update(UserDocument.class, where(UserDocument.ID).is(id).and(UserDocument.DELETE_MARK).is(null),
				new Update().set(UserDocument.DELETE_MARK, senderId));
	}

	long setDeleteMark(String id, String senderId) {
		return documents.update(UserDocument.class, where(UserDocument.ID).is(id),
				new Update().set(UserDocument.DELETE_MARK, senderId));
	}

	long removeDeleteMark(String id, String senderId) {
		return documents.update(UserDocument.class,
				where(UserDocument.ID).is(id).and(UserDocument.DELETE_MARK).is(senderId),
				new Update().unset(UserDocument.DELETE_MARK));
	}

	long deleteById(String id) {
		return documents.delete(UserDocument.class, where(UserDocument.ID).is(id));
	}

	Map<String, String> findUsernamesByIds(Collection<String> ids) {
		Map<String, String> usernames = new HashMap<>();
		for (Document fields : documents.findFields(UserDocument.class, where(UserDocument.ID).in(ids), Sort.unsorted(),
				UserDocument.USERNAME)) {
			usernames.put(fields.get(UserDocument.ID).toString(), fields.getString(UserDocument.USERNAME));
		}
		return usernames;
	}

	List<NamedUser> findAllNamed() {
		List<NamedUser> users = new ArrayList<>();
		for (Document fields : documents.findFields(UserDocument.class, new Criteria(), Sort.unsorted(),
				UserDocument.USERNAME)) {
			users.add(new NamedUser(fields.get(UserDocument.ID).toString(), fields.getString(UserDocument.USERNAME)));
		}
		return users;
	}

	Set<String> findIdsByUsernameOrEmail(String username, String email) {
		Set<String> ids = new HashSet<>();
		for (Document fields : documents.findFields(UserDocument.class,
				new Criteria().orOperator(where(UserDocument.USERNAME).is(username),
						where(UserDocument.EMAIL).is(email)),
				Sort.unsorted(), UserDocument.USERNAME)) {
			ids.add(fields.get(UserDocument.ID).toString());
		}
		return ids;
	}

	List<UserDocument> findAll() {
		return documents.find(UserDocument.class, new Criteria());
	}

	Optional<StoredSender> findStoredSender(String id) {
		List<Document> found = documents.findFields(UserDocument.class,
				where(UserDocument.ID).is(id).and(UserDocument.DELETE_MARK).is(null), Sort.unsorted(), UserDocument.LOCKED,
				UserDocument.ROLES);
		if (found.isEmpty()) {
			return Optional.empty();
		}
		Document fields = found.get(0);
		return Optional.of(new StoredSender(fields.getBoolean(UserDocument.LOCKED, false),
				Set.copyOf(fields.getList(UserDocument.ROLES, String.class, List.of()))));
	}

	/** Gives the user as it was before exactly this write: the undo of the last admin rule needs these values. */
	Optional<UserDocument> changeFields(String id, UserChange change) {
		Update update = new Update();
		if (change.changesEmail()) {
			if (change.email() == null) {
				update.unset(UserDocument.EMAIL);
			}
			else {
				update.set(UserDocument.EMAIL, change.email());
			}
			update.set(UserDocument.EMAIL_SET_BY_USER, false);
		}
		if (change.roles() != null) {
			update.set(UserDocument.ROLES, sorted(change.roles()));
		}
		if (change.locked() != null) {
			update.set(UserDocument.LOCKED, change.locked());
		}
		return documents.findAndModify(UserDocument.class, where(UserDocument.ID).is(id), update);
	}

	Optional<UserDocument> replaceRolesOfUserWithoutPassword(String id, Set<String> roles) {
		return documents.findAndModify(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.PASSWORD_HASH).is(null)),
				new Update().set(UserDocument.ROLES, sorted(roles)));
	}

	long restoreFieldsIfUnchanged(String id, UserChange written, UserDocument before) {
		List<Criteria> conditions = new ArrayList<>();
		conditions.add(where(UserDocument.ID).is(id));
		Update restore = new Update();
		if (written.changesEmail()) {
			conditions.add(where(UserDocument.EMAIL).is(written.email()));
			if (before.email() == null) {
				restore.unset(UserDocument.EMAIL);
			}
			else {
				restore.set(UserDocument.EMAIL, before.email());
			}
			restore.set(UserDocument.EMAIL_SET_BY_USER, before.emailSetByUser());
		}
		if (written.roles() != null) {
			conditions.add(where(UserDocument.ROLES).is(sorted(written.roles())));
			restore.set(UserDocument.ROLES, sorted(before.roles()));
		}
		if (written.locked() != null) {
			conditions.add(where(UserDocument.LOCKED).is(written.locked()));
			restore.set(UserDocument.LOCKED, before.locked());
		}
		return documents.update(UserDocument.class, new Criteria().andOperator(conditions), restore);
	}

	long countUnlockedWithRole(String role) {
		return documents.count(UserDocument.class,
				where(UserDocument.ROLES).is(role).and(UserDocument.LOCKED).ne(true).and(UserDocument.DELETE_MARK).is(null));
	}

	boolean existsWithRole(String role) {
		return documents.findOne(UserDocument.class, where(UserDocument.ROLES).is(role)).isPresent();
	}

	boolean existsAny() {
		return documents.findOne(UserDocument.class, new Criteria()).isPresent();
	}

	long setChosenPassword(String id, String passwordHash) {
		return documents.update(UserDocument.class, where(UserDocument.ID).is(id),
				new Update().set(UserDocument.PASSWORD_HASH, passwordHash).set(UserDocument.LOCKED, false));
	}

	Optional<UserDocument> replacePasswordHashIfLocal(String id, String passwordHash) {
		return documents.findAndModify(UserDocument.class, localUser(id),
				new Update().set(UserDocument.PASSWORD_HASH, passwordHash));
	}

	long replaceOwnPasswordHash(String id, String comparedHash, String passwordHash) {
		return documents.update(UserDocument.class, ownAccount(id, comparedHash),
				new Update().set(UserDocument.PASSWORD_HASH, passwordHash));
	}

	long replaceOwnEmail(String id, String comparedHash, String email) {
		return documents.update(UserDocument.class, ownAccount(id, comparedHash),
				new Update().set(UserDocument.EMAIL, email).set(UserDocument.EMAIL_SET_BY_USER, true));
	}

	/**
	 * Gives the user with exactly the TOTP data that this write removed: the caller deletes their secrets, and an
	 * earlier read can be old.
	 */
	Optional<UserDocument> unsetTotp(String id) {
		return documents.findAndModify(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.TOTP).ne(null)),
				new Update().unset(UserDocument.TOTP));
	}

	private static Criteria localUser(String id) {
		return new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.PASSWORD_HASH).ne(null),
				where(UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_ISSUER).exists(false),
				where(UserDocument.LDAP_LINK).is(null));
	}

	/**
	 * With the hash that the caller compared: a request with the old password must not write after a new one is set.
	 */
	private static Criteria ownAccount(String id, String comparedHash) {
		return new Criteria().andOperator(localUser(id), where(UserDocument.LOCKED).ne(true),
				where(UserDocument.PASSWORD_HASH).is(comparedHash));
	}

	private static Criteria totpOnWithoutBlock(String id, SecretReference secret, Instant at, Criteria codeCondition) {
		return new Criteria().andOperator(where(UserDocument.ID).is(id),
				where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name()),
				where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
					.is(secret.id()),
				noBlockAt(at), codeCondition);
	}

	private static Criteria noBlockAt(Instant at) {
		return new Criteria().orOperator(where(blockField(UserDocument.BLOCK_END)).is(null),
				where(blockField(UserDocument.BLOCK_END)).lte(at));
	}

	private static String blockField(String field) {
		return UserDocument.TOTP + "." + UserDocument.TOTP_BLOCK + "." + field;
	}

	/** MongoDB compares an array with its order, so the condition of the undo needs the order of the write. */
	private static List<String> sorted(Set<String> roles) {
		return roles.stream().sorted().toList();
	}

}
