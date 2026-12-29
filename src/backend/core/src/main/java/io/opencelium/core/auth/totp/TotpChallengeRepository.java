package io.opencelium.core.auth.totp;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class TotpChallengeRepository {

	private final TenantDocuments documents;

	TotpChallengeRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	void insert(TotpChallengeRecord challenge) {
		documents.insert(challenge);
	}

	Optional<TotpChallengeRecord> findByHash(String challengeHash) {
		return documents.findOne(TotpChallengeRecord.class,
				where(TotpChallengeRecord.CHALLENGE_HASH).is(challengeHash));
	}

	/** 1 operation of the database: of 2 calls for the same challenge record, only 1 deletes it. */
	boolean deleteByHash(String challengeHash) {
		return documents.delete(TotpChallengeRecord.class,
				where(TotpChallengeRecord.CHALLENGE_HASH).is(challengeHash)) == 1;
	}

	void deleteAllOfUser(String userId) {
		documents.delete(TotpChallengeRecord.class, where(TotpChallengeRecord.USER_ID).is(userId));
	}

}
