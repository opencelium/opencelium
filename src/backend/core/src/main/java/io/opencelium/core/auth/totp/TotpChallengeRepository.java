package io.opencelium.core.auth.totp;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The challenge records of the TOTP challenges, limited to the challenge records of the current tenant: each operation
 * goes through the tenant-document access.
 */
@Repository
class TotpChallengeRepository {

	private final TenantDocuments documents;

	TotpChallengeRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	/**
	 * @throws IllegalArgumentException when the challenge record is not of the current tenant
	 */
	void insert(TotpChallengeRecord challenge) {
		documents.insert(challenge);
	}

	/** The challenge record with this hash of the TOTP challenge, also one that reached its end. */
	Optional<TotpChallengeRecord> findByHash(String challengeHash) {
		return documents.findOne(TotpChallengeRecord.class,
				where(TotpChallengeRecord.CHALLENGE_HASH).is(challengeHash));
	}

	/**
	 * Deletes the challenge record with this hash in 1 operation of the database: of 2 calls for 1 challenge record, only
	 * 1 deletes it.
	 *
	 * @return whether this call deleted the challenge record
	 */
	boolean deleteByHash(String challengeHash) {
		return documents.delete(TotpChallengeRecord.class,
				where(TotpChallengeRecord.CHALLENGE_HASH).is(challengeHash)) == 1;
	}

}
