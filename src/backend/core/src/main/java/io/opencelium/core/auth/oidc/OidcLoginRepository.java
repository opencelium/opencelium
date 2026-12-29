package io.opencelium.core.auth.oidc;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class OidcLoginRepository {

	private final TenantDocuments documents;

	OidcLoginRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	String insert(OidcLoginRecord login) {
		return documents.insert(login).id();
	}

	void delete(String id) {
		documents.delete(OidcLoginRecord.class, where(OidcLoginRecord.ID).is(id));
	}

	/**
	 * 1 operation of the database: of 2 answers with the same state, only 1 gets the login record. An answer at the
	 * redirect URI of another OIDC provider must not get it.
	 */
	Optional<OidcLoginRecord> take(String providerId, String state) {
		return documents.findAndDelete(OidcLoginRecord.class,
				where(OidcLoginRecord.STATE).is(state).and(OidcLoginRecord.PROVIDER_ID).is(providerId));
	}

}
