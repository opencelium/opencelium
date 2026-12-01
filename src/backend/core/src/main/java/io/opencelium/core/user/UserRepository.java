package io.opencelium.core.user;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.tenant.TenantDocuments;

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
	 * Adds the OIDC link to a user that is still not locked and still has the email, in 1 conditional update: a user
	 * locked since the read, or with another email since the read, does not get the link. A link that the user holds
	 * already stays once in the list.
	 *
	 * @param email the email of the user in the form of {@link UserDocument#lowerCaseEmail}
	 * @return 1 if the user exists, is not locked and has the email
	 * @throws org.springframework.dao.DuplicateKeyException when another user of the tenant has the link
	 */
	long addOidcLinkIfUnlocked(String id, String email, UserDocument.OidcLink link) {
		return documents.update(UserDocument.class,
				where(UserDocument.ID).is(id).and(UserDocument.LOCKED).is(false).and(UserDocument.EMAIL).is(email),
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
							.is(UserDocument.TotpState.SETUP.name()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
							.is(replaced.id()));
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id), where(UserDocument.PASSWORD_HASH).ne(null),
						where(UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_ISSUER).exists(false), unchangedTotp),
				new Update().set(UserDocument.TOTP, new UserDocument.Totp(UserDocument.TotpState.SETUP, secret)));
	}

	/**
	 * Turns on TOTP for a user whose TOTP data is still the unconfirmed setup that the caller read, in 1 conditional
	 * update: the state must be {@link UserDocument.TotpState#SETUP} and the TOTP secret must still be the one with the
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
							.is(UserDocument.TotpState.SETUP.name()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
							.is(setupSecret.id())),
				new Update().set(UserDocument.TOTP,
						new UserDocument.Totp(UserDocument.TotpState.ON, setupSecret, recoveryCodes, timeStep)));
	}

	/**
	 * Stores the time step of a TOTP code that the caller accepted, in 1 conditional update: the user must have TOTP on,
	 * the TOTP secret of the user must still be the one that the caller compared the TOTP code with, and the time step
	 * must be later than the last accepted one. Thus of 2 logins with the same TOTP code, or with codes of 2 time steps,
	 * that run at the same time, each time step is accepted once. A TOTP code that is not later than the last accepted
	 * one is a code that core accepted already, and a TOTP code of an old TOTP secret cannot pass after the user got a
	 * new TOTP secret.
	 *
	 * @param comparedSecret the secret reference of the TOTP secret that the caller compared the TOTP code with
	 * @param timeStep       the time step of the TOTP code that the caller accepted
	 * @return 1 if the user exists, has TOTP on with the TOTP secret {@code comparedSecret} and had an older last
	 *         accepted time step, else 0
	 */
	long useTotpTimeStepIfLater(String id, SecretReference comparedSecret, long timeStep) {
		return documents.update(UserDocument.class,
				new Criteria().andOperator(where(UserDocument.ID).is(id),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_STATE).is(UserDocument.TotpState.ON.name()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_SECRET + "." + UserDocument.SECRET_ID)
							.is(comparedSecret.id()),
						where(UserDocument.TOTP + "." + UserDocument.TOTP_LAST_TIME_STEP).lt(timeStep)),
				new Update().set(UserDocument.TOTP + "." + UserDocument.TOTP_LAST_TIME_STEP, timeStep));
	}

	Optional<UserDocument> findById(String id) {
		return documents.findOne(UserDocument.class, where(UserDocument.ID).is(id));
	}

	boolean existsWithRole(String role) {
		return documents.findOne(UserDocument.class, where(UserDocument.ROLES).is(role)).isPresent();
	}

	boolean existsAny() {
		return documents.findOne(UserDocument.class, new Criteria()).isPresent();
	}

	/** Unlocked users whose generated password was issued before {@code cutoff} and is still unchanged. */
	List<UserDocument> findAllGeneratedUnchangedBefore(Instant cutoff) {
		return documents.find(UserDocument.class, generatedUnchangedBefore(cutoff));
	}

	/** Locks the user if its generated password is still the one issued before {@code cutoff}; 1 if locked. */
	long lockIfGeneratedUnchangedBefore(String id, Instant cutoff) {
		return documents.update(UserDocument.class, generatedUnchangedBefore(cutoff).and(UserDocument.ID).is(id),
				new Update().set(UserDocument.LOCKED, true));
	}

	/** Sets a password the user chose, which also unlocks the user; 1 if the user exists. */
	long setChosenPassword(String id, String passwordHash, Instant issuedAt) {
		return documents.update(UserDocument.class, where(UserDocument.ID).is(id),
				new Update().set(UserDocument.PASSWORD_HASH, passwordHash)
						.set(UserDocument.PASSWORD_ISSUED_AT, issuedAt).set(UserDocument.MUST_CHANGE_PASSWORD, false)
						.set(UserDocument.LOCKED, false));
	}

	private static Criteria generatedUnchangedBefore(Instant cutoff) {
		return where(UserDocument.MUST_CHANGE_PASSWORD).is(true).and(UserDocument.LOCKED).is(false)
				.and(UserDocument.PASSWORD_ISSUED_AT).lt(cutoff);
	}

}
