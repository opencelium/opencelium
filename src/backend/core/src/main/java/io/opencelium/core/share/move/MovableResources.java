package io.opencelium.core.share.move;

import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;

/**
 * The stored resources of 1 feature whose names are unique for their owner, for the move to a new owner. The feature of
 * the resources implements it on its own collection, in the current tenant only.
 * <p>
 * No operation has a condition of the access control: only the delete of an OpenCelium user moves resources, and its
 * sender has the access level {@code admin} on each resource of the current tenant.
 */
public interface MovableResources {

	/** @return in the order of the name keys */
	List<NameRevision> findNameRevisionsOfOwner(String ownerId);

	/** @return empty also when another OpenCelium user owns the resource */
	Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key);

	boolean nameKeyInUse(String ownerId, String nameKey);

	/**
	 * Moves the resource in 1 conditional update, only while the old owner owns it. Its name and its revision number
	 * stay. The update also removes the ACL entry for the new owner.
	 *
	 * @return {@code false} when the update matched nothing
	 * @throws DuplicateKeyException when the new owner has a resource with its name key; nothing changes
	 */
	boolean moveToOwner(String key, String ownerId, String newOwnerId);

	/**
	 * Moves the resource with a new name in 1 conditional update, only while the old owner owns it and its stored
	 * revision number is the one that the caller read. The update also adds 1 to the revision number and removes the
	 * ACL entry for the new owner.
	 *
	 * @return {@code false} when the update matched nothing
	 * @throws DuplicateKeyException when the new owner has a resource with the new name key; nothing changes
	 */
	boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
			String nameKey);

	/**
	 * Removes the ACL entry for the OpenCelium user from each resource of the current tenant, of each owner. Each other
	 * entry and each revision number stay.
	 */
	void removeUserEntries(String userId);

}
