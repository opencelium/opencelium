package io.opencelium.core.auth.session;

import java.util.Optional;

import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class SessionRepository {

	private final TenantDocuments documents;

	SessionRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	void insert(SessionRecord session) {
		documents.insert(session);
	}

	Optional<SessionRecord> findById(String sessionId) {
		return documents.findOne(SessionRecord.class, where(SessionRecord.ID).is(sessionId));
	}

	/** 1 conditional update: of 2 refreshes with the same refresh token at the same time, only 1 succeeds. */
	boolean replaceTokenId(String sessionId, String currentTokenId, String newTokenId) {
		return documents.update(SessionRecord.class,
				where(SessionRecord.ID).is(sessionId).and(SessionRecord.TOKEN_ID).is(currentTokenId),
				new Update().set(SessionRecord.TOKEN_ID, newTokenId)) == 1;
	}

	/** 1 conditional update: of 2 exchanges of the same login code at the same time, only 1 succeeds. */
	boolean useLoginCode(String sessionId, String codeId) {
		return documents.update(SessionRecord.class,
				where(SessionRecord.ID).is(sessionId).and(SessionRecord.CODE_ID).is(codeId),
				new Update().unset(SessionRecord.CODE_ID)) == 1;
	}

	void delete(String sessionId) {
		documents.delete(SessionRecord.class, where(SessionRecord.ID).is(sessionId));
	}

	void deleteAllOfUser(String userId) {
		documents.delete(SessionRecord.class, where(SessionRecord.USER_ID).is(userId));
	}

	void deleteAllOfUserExcept(String userId, String keptSessionId) {
		documents.delete(SessionRecord.class,
				where(SessionRecord.USER_ID).is(userId).and(SessionRecord.ID).ne(keptSessionId));
	}

}
