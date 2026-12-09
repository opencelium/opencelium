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
	 * @throws IllegalArgumentException                      when the invoker is not of the current tenant
	 * @throws org.springframework.dao.DuplicateKeyException when the owner has an invoker with the name key already,
	 *                                                       also one that another upload kept a moment before
	 */
	void insert(InvokerDocument invoker) {
		documents.insert(invoker);
	}

	/**
	 * @param ownerId the ID of the OpenCelium user
	 * @param nameKey the name key of an invoker name
	 * @return {@code true} when an invoker of the owner has the name key
	 */
	boolean nameKeyInUse(String ownerId, String nameKey) {
		throw new UnsupportedOperationException("not implemented");
	}

	/**
	 * @param ownerId the ID of the OpenCelium user
	 * @param nameKey the name key of an invoker name
	 * @return the invoker of the owner with the name key; nothing when the owner has none
	 */
	Optional<InvokerDocument> findOfOwnerByNameKey(String ownerId, String nameKey) {
		throw new UnsupportedOperationException("not implemented");
	}

	/**
	 * Replaces the invoker name, the name key, the revision and the parts of the invoker with the key of the
	 * replacement, in 1 conditional update: only when the owner of the replacement is its owner and its stored revision
	 * is 1 less than the revision of the replacement.
	 *
	 * @param replacement the invoker with the key of the stored invoker and the next revision
	 * @return {@code true} when the invoker is replaced; {@code false} when no invoker matches the condition, for
	 *         example after another replace of the same invoker
	 */
	boolean replace(InvokerDocument replacement) {
		throw new UnsupportedOperationException("not implemented");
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
