package io.opencelium.core.dispatch.startdata;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class StartDataRepository {

	private final TenantDocuments documents;

	StartDataRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	void insert(StartDataDocument startData) {
		documents.insert(startData);
	}

	Optional<StartDataDocument> findByRun(String run) {
		return documents.findOne(StartDataDocument.class, where(StartDataDocument.ID).is(run));
	}

	void delete(String run) {
		documents.delete(StartDataDocument.class, where(StartDataDocument.ID).is(run));
	}

}
