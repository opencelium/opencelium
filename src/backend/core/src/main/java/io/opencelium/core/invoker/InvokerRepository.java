package io.opencelium.core.invoker;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The invokers collection, limited to the invokers of the current tenant: each operation goes through the
 * tenant-document access, so an invoker of another tenant looks like an invoker that does not exist. A read gives an
 * invoker only to its owner: the condition on the owner is part of the method, and no caller can leave it out.
 */
@Repository
class InvokerRepository {

	private final TenantDocuments documents;

	InvokerRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	/**
	 * @throws IllegalArgumentException when the invoker is not of the current tenant
	 */
	void insert(InvokerDocument invoker) {
		documents.insert(invoker);
	}

	/**
	 * @param key     the invoker key
	 * @param ownerId the ID of the OpenCelium user who reads
	 * @return the invoker with the key when the OpenCelium user is its owner; nothing for a key that no invoker has and
	 *         for the invoker of another owner
	 */
	Optional<InvokerDocument> findOfOwner(String key, String ownerId) {
		return documents.findOne(InvokerDocument.class,
				where(InvokerDocument.ID).is(key).and(InvokerDocument.OWNER).is(ownerId));
	}

}
