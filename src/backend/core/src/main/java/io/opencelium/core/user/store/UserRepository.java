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
 * The users collection, limited to the users of the current tenant: each operation goes through the tenant-document
 * access, so a user of another tenant looks like a user that does not exist. Changes to existing users are single
 * conditional updates rather than read-modify-save, so the lock job and a password change running at the same time
 * cannot overwrite each other.
 */
@Repository
class UserRepository {

	private final TenantDocuments documents;

	UserRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	/**
	 * @return the stored user with its new ID
	 * @throws IllegalArgumentException when the user is not of the current tenant
	 */
	UserDocument insert(UserDocument user) {
		return documents.insert(user);
	}

	/** The user with exactly this username: the comparison respects upper case and lower case. */
	Optional<UserDocument> findByUsername(String username) {
		return documents.findOne(UserDocument.class, where(UserDocument.USERNAME).is(username));
	}

	/** The user with this email; the caller gives the email in the form of {@link UserDocument#lowerCaseEmail}. */
	Optional<UserDocument> findByEmail(String email) {
		return documents.findOne(UserDocument.class, where(UserDocument.EMAIL).is(email));
	}

	/**
	 * The user with the OIDC link of this issuer and this subject. The condition on the 2 fields of the links gives
	 * MongoDB the index of the OIDC links ({@link UserIndexes}); the condition on 1 link makes sure that both values are
	 * in the same link, not 1 in a link and 1 in another link of the user.
	 */
	Optional<UserDocument> findByOidcLink(String issuer, String subject) {
		String issuerField = UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_ISSUER;
		String subjectField = UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_SUBJECT;
		return documents.findOne(UserDocument.class, new Criteria().andOperator(where(issuerField).is(issuer),
				where(subjectField).is(subject), where(UserDocument.OIDC_LINKS)
					.elemMatch(where(UserDocument.OIDC_ISSUER).is(issuer).and(UserDocument.OIDC_SUBJECT).is(subject))));
	}

	/**
	 * The user with the LDAP link of this directory ID and this DN: the same DN in another LDAP directory is another
	 * LDAP account. The link holds the DN in its standard form, so the query gives MongoDB the index of the LDAP links
	 * ({@link UserIndexes}).
	 */
	Optional<UserDocument> findByLdapLink(UserDocument.LdapLink link) {
		return documents.findOne(UserDocument.class,
				where(UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DIRECTORY_ID).is(link.directoryId())
					.and(UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DN)
					.is(link.dn()));
	}

	/**
	 * Adds the OIDC link to a user that is still not locked, has no delete mark and still has the email, in 1 conditional
	 * update: a user locked since the read, a user whose delete started since the read, or a user with another email since
	 * the read, does not get the link, so a login that read the user before the mark starts no session after the delete
	 * ended the sessions. The user must also have the email from an admin, an IdP or an LDAP directory: an email that
	 * the user set itself since the read does not give the link. A link that the user holds already stays once in the
	 * list.
	 *
	 * @param email the email of the user in the form of {@link UserDocument#lowerCaseEmail}
	 * @return 1 if the user exists, is not locked, has no delete mark, has the email and did not set it itself
	 * @throws org.springframework.dao.DuplicateKeyException when another user of the tenant has the link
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

	/**
	 * Starts a TOTP setup with a new TOTP secret in 1 conditional update. The user must still be a local user, and its
	 * TOTP data must still be the data that the caller read: no TOTP data, or an unconfirmed setup with the secret
	 * reference {@code replaced}. Thus of 2 setups that run at the same time, only 1 replaces the secret that both
	 * read, and no secret stays without a reference.
	 *
	 * @param replaced the secret reference of the unconfirmed setup that the caller read, or {@code null} when the user
	 *                 had no TOTP data
	 * @param secret   the secret reference of the new TOTP secret
	 * @return 1 if the user exists, is a local user and has the TOTP data that the caller read, else 0
	 */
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

	/**
	 * Turns on TOTP for a user whose TOTP data is still the unconfirmed setup that the caller read, in 1 conditional
	 * update: the state must be {@link TotpState#SETUP} and the TOTP secret must still be the one with the
	 * secret reference {@code setupSecret}. Thus of 2 confirmations, or of a confirmation and a new setup, that run at
	 * the same time, only 1 changes the user, and the TOTP code that the caller accepted belongs to the TOTP secret
	 * that the user keeps. The update keeps the TOTP secret and writes the recovery codes and the accepted time step
	 * with the new state.
	 *
	 * @param setupSecret   the secret reference of the TOTP secret of the unconfirmed setup that the caller read
	 * @param recoveryCodes the secret references of the new recovery codes
	 * @param timeStep      the time step of the TOTP code that the caller accepted
	 * @return 1 if the user exists and has the unconfirmed setup with that TOTP secret, else 0
	 */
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
	 * Stores the time step of a TOTP code that the caller accepted, and sets the wrong-code count of the TOTP block to 0,
	 * in 1 conditional update: the user must have TOTP on, the TOTP secret of the user must still be the one that the
	 * caller compared the TOTP code with, the time step must be later than the last accepted one, and no TOTP block may
	 * be on at the instant. Thus of 2 logins with the same TOTP code, or with codes of 2 time steps, that run at the same
	 * time, each time step is accepted once. A TOTP code that is not later than the last accepted one is a code that core
	 * accepted already, a TOTP code of an old TOTP secret cannot pass after the user got a new TOTP secret, and a TOTP
	 * code cannot pass after a block started since the caller read the user.
	 *
	 * @param comparedSecret the secret reference of the TOTP secret that the caller compared the TOTP code with
	 * @param timeStep       the time step of the TOTP code that the caller accepted
	 * @param now            the instant of the TOTP code
	 * @return 1 if the user exists, has TOTP on with the TOTP secret {@code comparedSecret}, had an older last accepted
	 *         time step and has no TOTP block on at the instant, else 0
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

	/**
	 * Removes the secret reference of a recovery code from the user and sets the wrong-code count of the TOTP block to 0,
	 * in 1 conditional update: the user must have TOTP on, the recovery code must still be one of the unused recovery
	 * codes, and no TOTP block may be on at the instant. Thus of 2 logins with the same recovery code that run at the same
	 * time, only 1 uses it, and a recovery code cannot pass after a block started since the caller read the user.
	 *
	 * @param used the secret reference of the recovery code that the caller compared the code with
	 * @param now  the instant of the code
	 * @return 1 if the user exists, has TOTP on, still holds the secret reference and has no TOTP block on at the
	 *         instant, else 0
	 */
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

	/**
	 * Deletes the TOTP data of a user in 1 conditional update, for a TOTP code that the caller accepted: the user must
	 * have TOTP on, the TOTP secret must still be the one that the caller compared the TOTP code with, the time step must
	 * be later than the last accepted one, and no TOTP block may be on at the instant. Thus a TOTP code that core
	 * accepted before, a TOTP code of an old TOTP secret and a TOTP code after a block started since the caller read the
	 * user turn off nothing, and of 2 requests at the same time, only 1 changes the user.
	 *
	 * @param comparedSecret the secret reference of the TOTP secret that the caller compared the TOTP code with
	 * @param timeStep       the time step of the TOTP code that the caller accepted
	 * @param now            the instant of the TOTP code
	 * @return 1 if the user exists, has TOTP on with the TOTP secret {@code comparedSecret}, had an older last accepted
	 *         time step and has no TOTP block on at the instant, else 0
	 */
	long unsetTotpIfTimeStepLater(String id, SecretReference comparedSecret, long timeStep, Instant now) {
		return documents.update(UserDocument.class,
				totpOnWithoutBlock(id, comparedSecret, now,
						where(UserDocument.TOTP + "." + UserDocument.TOTP_LAST_TIME_STEP).lt(timeStep)),
				new Update().unset(UserDocument.TOTP));
	}

	/**
	 * Deletes the TOTP data of a user in 1 conditional update, for a recovery code that the caller accepted: the user must
	 * have TOTP on, the TOTP secret must still be the one that the caller read, the recovery code must still be one of the
	 * unused recovery codes, and no TOTP block may be on at the instant. Thus of 2 requests with the same recovery code,
	 * or with a recovery code and a TOTP code, that run at the same time, only 1 changes the user.
	 *
	 * @param comparedSecret the secret reference of the TOTP secret of the TOTP data that the caller read
	 * @param used           the secret reference of the recovery code that the caller compared the code with
	 * @param now            the instant of the code
	 * @return 1 if the user exists, has TOTP on with the TOTP secret {@code comparedSecret}, still holds the secret
	 *         reference of the recovery code and has no TOTP block on at the instant, else 0
	 */
	long unsetTotpIfRecoveryCodeUnused(String id, SecretReference comparedSecret, SecretReference used, Instant now) {
		return documents.update(UserDocument.class,
				totpOnWithoutBlock(id, comparedSecret, now,
						where(UserDocument.TOTP + "." + UserDocument.TOTP_RECOVERY_CODES + "." + UserDocument.SECRET_ID)
							.is(used.id())),
				new Update().unset(UserDocument.TOTP));
	}

	/**
	 * Replaces the TOTP block of a user that has TOTP on and whose TOTP block is still the one that the caller read, in
	 * 1 conditional update. Thus of requests that take an attempt at the same time, each one gets its own count, 1 after
	 * the other, and only the requests that the limit allows get an attempt. A user document without a TOTP block holds
	 * the count 0 and no end.
	 *
	 * @param read    the TOTP block that the caller read
	 * @param changed the new TOTP block
	 * @return 1 if the user exists, has TOTP on and has the TOTP block that the caller read, else 0
	 */
	long replaceTotpBlockIfUnchanged(String id, TotpBlock read, TotpBlock changed) {
		Criteria wrongCodes = where(blockField(UserDocument.BLOCK_WRONG_CODES));
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name()),
						read.wrongCodes() == 0 ? wrongCodes.in(0, null) : wrongCodes.is(read.wrongCodes()),
						where(blockField(UserDocument.BLOCK_END)).is(read.end())),
				new Update().set(UserDocument.TOTP + "." + UserDocument.TOTP_BLOCK, changed));
	}

	/**
	 * Replaces the TOTP block of a user that has TOTP on, whatever the TOTP block holds now. It writes the start of a
	 * block after a wrong code that reached the limit. It can overwrite a newer TOTP block, for example the count 0 of a
	 * correct code that came in between.
	 *
	 * @return 1 if the user exists and has TOTP on, else 0
	 */
	long replaceTotpBlock(String id, TotpBlock changed) {
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name())),
				new Update().set(UserDocument.TOTP + "." + UserDocument.TOTP_BLOCK, changed));
	}

	/**
	 * Sets the wrong-code count of the TOTP block of a user to 0, in 1 conditional update: the user must have TOTP on and
	 * no TOTP block may be on at the instant.
	 *
	 * @return 1 if the user exists, has TOTP on and has no TOTP block on at the instant, else 0
	 */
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

	/**
	 * Reads only the ID and the username of the user with this ID, also a user with the delete mark, so that the other
	 * fields of the user, for example the password hash, stay in the database. The database compares an ID that is no valid
	 * ID of the database as a text, so it finds no user for it and raises no error.
	 *
	 * @return the user ID and the username; nothing when the current tenant has no user with this ID
	 */
	Optional<NamedUser> findNamedById(String id) {
		return findNamed(where(UserDocument.ID).is(id));
	}

	/**
	 * Reads only the ID and the username of the user with this ID, like {@link #findNamedById}, but not a user with the
	 * delete mark: such a user counts as a deleted user.
	 *
	 * @return the user ID and the username; nothing when the current tenant has no user with this ID, or the user has the
	 *         delete mark
	 */
	Optional<NamedUser> findNamedWithoutDeleteMarkById(String id) {
		return findNamed(where(UserDocument.ID).is(id).and(UserDocument.DELETE_MARK).is(null));
	}

	private Optional<NamedUser> findNamed(Criteria condition) {
		List<Document> found = documents.findFields(UserDocument.class, condition, Sort.unsorted(), UserDocument.USERNAME);
		return found.stream()
			.findFirst()
			.map(fields -> new NamedUser(fields.get(UserDocument.ID).toString(), fields.getString(UserDocument.USERNAME)));
	}

	/**
	 * Puts the delete mark on a user that has none, in 1 conditional update: of 2 deletes of the same user at the same time,
	 * only 1 puts its mark, and the mark of a delete that stopped stays.
	 *
	 * @param senderId the user ID of the OpenCelium user that deletes the user
	 * @return 1 if the user exists and had no delete mark, else 0
	 */
	long putDeleteMark(String id, String senderId) {
		return documents.update(UserDocument.class, where(UserDocument.ID).is(id).and(UserDocument.DELETE_MARK).is(null),
				new Update().set(UserDocument.DELETE_MARK, senderId));
	}

	/**
	 * Sets the delete mark of the user to the sender, whatever the user document holds now, also no mark. A refusal of
	 * another delete that put its mark earlier then removes nothing, because the mark holds another user ID.
	 *
	 * @param senderId the user ID of the OpenCelium user that deletes the user
	 * @return 1 if the user exists, else 0
	 */
	long setDeleteMark(String id, String senderId) {
		return documents.update(UserDocument.class, where(UserDocument.ID).is(id),
				new Update().set(UserDocument.DELETE_MARK, senderId));
	}

	/**
	 * Removes the delete mark that the sender put, in 1 conditional update, and writes no other field: the document is
	 * the same as before the mark, also with the field order. A mark of another sender stays.
	 *
	 * @param senderId the user ID that the mark holds
	 * @return 1 if the user exists and its delete mark holds this user ID, else 0
	 */
	long removeDeleteMark(String id, String senderId) {
		return documents.update(UserDocument.class,
				where(UserDocument.ID).is(id).and(UserDocument.DELETE_MARK).is(senderId),
				new Update().unset(UserDocument.DELETE_MARK));
	}

	/** Deletes the user document; 1 if the user existed. The caller deletes the data of the user before. */
	long deleteById(String id) {
		return documents.delete(UserDocument.class, where(UserDocument.ID).is(id));
	}

	/**
	 * Reads only the ID and the username of each user with one of the IDs, in 1 query, so that the other fields of the
	 * users, for example the password hash, stay in the database. The database compares an ID that is no valid ID of the
	 * database as a text, so it finds no user for it and raises no error.
	 *
	 * @param ids the user IDs
	 * @return the username of each user among the IDs, by its user ID; an ID without a user of the current tenant has no
	 *         entry
	 */
	Map<String, String> findUsernamesByIds(Collection<String> ids) {
		Map<String, String> usernames = new HashMap<>();
		for (Document fields : documents.findFields(UserDocument.class, where(UserDocument.ID).in(ids), Sort.unsorted(),
				UserDocument.USERNAME)) {
			usernames.put(fields.get(UserDocument.ID).toString(), fields.getString(UserDocument.USERNAME));
		}
		return usernames;
	}

	/**
	 * Reads only the ID and the username of each user of the current tenant, in 1 query, so that the other fields of
	 * the users, for example the password hash and the email, stay in the database.
	 *
	 * @return the user ID and the username of each user of the current tenant, in no defined order
	 */
	List<NamedUser> findAllNamed() {
		List<NamedUser> users = new ArrayList<>();
		for (Document fields : documents.findFields(UserDocument.class, new Criteria(), Sort.unsorted(),
				UserDocument.USERNAME)) {
			users.add(new NamedUser(fields.get(UserDocument.ID).toString(), fields.getString(UserDocument.USERNAME)));
		}
		return users;
	}

	/**
	 * Reads only the ID and the username of the users whose username is the username, compared case-sensitively, or
	 * whose email is the email, in 1 query, so that the other fields of the users, for example the password hash, stay
	 * in the database. A username and an email are each unique in a tenant, so the result has the ID of 1 user, or the
	 * IDs of 2 users when the username of 1 user is the email of another.
	 *
	 * @param username the text that a user has as its username
	 * @param email    the text that a user has as its email, in the form of {@link UserDocument#lowerCaseEmail}
	 * @return the user IDs of the users of the current tenant that match; empty when no user matches
	 */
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

	/** Each user of the current tenant, in no defined order. */
	List<UserDocument> findAll() {
		return documents.find(UserDocument.class, new Criteria());
	}

	/**
	 * Reads only the lock state and the roles of the user with this ID, so that the other fields of the user, for example
	 * the password hash, stay in the database. Each request of a permission rule with the stored sender reads them, so
	 * the read is small. The database compares an ID that is no valid ID of the database as a text, so it finds no user
	 * for it and raises no error. A user with the delete mark is a deleted user here, so its requests get the answer to a
	 * sender that the database does not hold.
	 *
	 * @return the lock state and the roles of the user; nothing when the current tenant has no user with this ID, or the
	 *         user has the delete mark
	 */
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

	/**
	 * Writes each field that the change names to the user, and only these fields, in 1 conditional update, and gives the
	 * user as it was before the write, from the same operation of the database: the user that the caller gets is exactly
	 * the user that this write changed, also when another write changes the same user at the same time. A removed email
	 * leaves the field out of the document, so that the unique index of the emails does not hold the user. A change of
	 * the email by an admin also clears the mark of an email that the user set itself.
	 *
	 * @return the user before the change; nothing when the current tenant has no user with this ID
	 * @throws org.springframework.dao.DuplicateKeyException when another user of the tenant has the new email
	 */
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

	/**
	 * Writes the roles of a user that has no password, in 1 conditional update that writes no other field, and gives the
	 * user as it was before the write, from the same operation of the database. A user with a password keeps its roles:
	 * the condition does not match it, also when it got the password after the caller read it.
	 *
	 * @return the user before the write; nothing when the current tenant has no user with this ID, or the user has a
	 *         password
	 */
	Optional<UserDocument> replaceRolesOfUserWithoutPassword(String id, Set<String> roles) {
		return documents.findAndModify(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.PASSWORD_HASH).is(null)),
				new Update().set(UserDocument.ROLES, sorted(roles)));
	}

	/**
	 * Writes the values of the user before a change back to the fields that the change wrote, in 1 conditional update,
	 * with the mark of an email that the user set itself when the change wrote the email:
	 * each of these fields must still hold the value that the change wrote. A field that another write changed since then
	 * keeps that write, and so does the document as a whole, because the condition then does not match.
	 *
	 * @param written the change that the caller wrote
	 * @param before  the user as it was before that write
	 * @return 1 if the user still holds each value that the change wrote, else 0
	 */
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

	/**
	 * The number of users of the current tenant with the role that are not locked. A user document without the lock
	 * state counts as not locked, as the read of the stored sender does. A user with the delete mark counts as locked.
	 */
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

	/** Sets a password the user chose, which also unlocks the user; 1 if the user exists. */
	long setChosenPassword(String id, String passwordHash) {
		return documents.update(UserDocument.class, where(UserDocument.ID).is(id),
				new Update().set(UserDocument.PASSWORD_HASH, passwordHash).set(UserDocument.LOCKED, false));
	}

	/**
	 * Replaces the password hash of a local user in 1 conditional update, and gives the user as it was before the write:
	 * the user must have a password hash, no OIDC link and no LDAP link. It writes no other field, so the lock state of
	 * the user stays, in contrast to {@link #setChosenPassword}. The conditional update applies the condition and the
	 * write in 1 operation of the database, so a user that is not local never gets a password hash.
	 *
	 * @param passwordHash the new password hash
	 * @return the user before the write; nothing when the current tenant has no user with this ID, or the user is not
	 *         local
	 */
	Optional<UserDocument> replacePasswordHashIfLocal(String id, String passwordHash) {
		return documents.findAndModify(UserDocument.class, localUser(id),
				new Update().set(UserDocument.PASSWORD_HASH, passwordHash));
	}

	/**
	 * Replaces the password hash of the user for the user who changes its own password, in 1 conditional update: the
	 * user must still be local (a password hash, no OIDC link, no LDAP link), must not be locked, and must still have
	 * the password hash that the caller compared the current password with. It writes no other field. Thus a request
	 * that compared the old password cannot write after an admin replaced the password or locked the user since the
	 * read, and the condition and the write are 1 operation of the database. In contrast to
	 * {@link #replacePasswordHashIfLocal}, which the reset of an admin uses, it refuses a locked user.
	 *
	 * @param comparedHash the password hash that the caller compared the current password with
	 * @param passwordHash the new password hash
	 * @return 1 if the current tenant has the user and it is local, not locked and still has the compared password hash,
	 *         else 0
	 */
	long replaceOwnPasswordHash(String id, String comparedHash, String passwordHash) {
		return documents.update(UserDocument.class, ownAccount(id, comparedHash),
				new Update().set(UserDocument.PASSWORD_HASH, passwordHash));
	}

	/**
	 * Replaces the email of the user for the user who changes its own email, in 1 conditional update with the condition
	 * of {@link #replaceOwnPasswordHash}: the user must still be local, must not be locked, and must still have the
	 * password hash that the caller compared the current password with. It also marks the email as an email that the user
	 * set itself, which the email link of an OIDC login does not trust, and it writes no other field.
	 *
	 * @param comparedHash the password hash that the caller compared the current password with
	 * @param email        the new email in the form of {@link UserDocument#lowerCaseEmail}
	 * @return 1 if the current tenant has the user and it is local, not locked and still has the compared password hash,
	 *         also when it held the email already, else 0
	 * @throws org.springframework.dao.DuplicateKeyException when another user of the tenant has the email
	 */
	long replaceOwnEmail(String id, String comparedHash, String email) {
		return documents.update(UserDocument.class, ownAccount(id, comparedHash),
				new Update().set(UserDocument.EMAIL, email).set(UserDocument.EMAIL_SET_BY_USER, true));
	}

	/**
	 * Removes the TOTP data of a user in 1 conditional update, and gives the user as it was before the write: the user
	 * must have TOTP data, in any state. The user that the caller gets holds exactly the TOTP data that this write
	 * removed, also when another write changes the TOTP data at the same time. A setup or a confirmation that read the
	 * TOTP data earlier then finds no matching data, and its own conditional update changes nothing.
	 *
	 * @return the user before the write; nothing when the current tenant has no user with this ID, or the user has no
	 *         TOTP data
	 */
	Optional<UserDocument> unsetTotp(String id) {
		return documents.findAndModify(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.TOTP).ne(null)),
				new Update().unset(UserDocument.TOTP));
	}

	/** The condition of the user with this ID that is local: it has a password hash, no OIDC link and no LDAP link. */
	private static Criteria localUser(String id) {
		return new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.PASSWORD_HASH).ne(null),
				where(UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_ISSUER).exists(false),
				where(UserDocument.LDAP_LINK).is(null));
	}

	/**
	 * The condition of the user with this ID for a change of its own account: it is local, it is not locked, and it has
	 * exactly the password hash that the caller compared the current password with. A user document without the lock
	 * state counts as not locked, as the count of the unlocked users does.
	 */
	private static Criteria ownAccount(String id, String comparedHash) {
		return new Criteria().andOperator(localUser(id), where(UserDocument.LOCKED).ne(true),
				where(UserDocument.PASSWORD_HASH).is(comparedHash));
	}

	/**
	 * The condition of the user with this ID that has TOTP on with this TOTP secret and no TOTP block on at the instant,
	 * and that also meets the condition of the code that the caller accepted.
	 */
	private static Criteria totpOnWithoutBlock(String id, SecretReference secret, Instant at, Criteria codeCondition) {
		return new Criteria().andOperator(where(UserDocument.ID).is(id),
				where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(TotpState.ON.name()),
				where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
					.is(secret.id()),
				noBlockAt(at), codeCondition);
	}

	/** The condition that no TOTP block is on at the instant: the block never started, or its end is not later. */
	private static Criteria noBlockAt(Instant at) {
		return new Criteria().orOperator(where(blockField(UserDocument.BLOCK_END)).is(null),
				where(blockField(UserDocument.BLOCK_END)).lte(at));
	}

	/** The path of a field of the TOTP block in the user document. */
	private static String blockField(String field) {
		return UserDocument.TOTP + "." + UserDocument.TOTP_BLOCK + "." + field;
	}

	/**
	 * The roles as the list that the database stores. The same set always gives the same list, so a condition on the
	 * stored array finds the roles that a write stored, whichever set instance the caller holds.
	 */
	private static List<String> sorted(Set<String> roles) {
		return roles.stream().sorted().toList();
	}

}
