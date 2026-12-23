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

	/**
	 * @param ownerId the user ID of the owner
	 * @return the fields of each resource of the owner, in the order of the name keys; empty when the owner has none
	 */
	List<NameRevision> findNameRevisionsOfOwner(String ownerId);

	/**
	 * @param ownerId the user ID of the owner
	 * @param key     the key of the resource
	 * @return the fields of the resource; nothing when no resource of the current tenant has the key or another
	 *         OpenCelium user owns it
	 */
	Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key);

	/**
	 * @param ownerId the user ID of the owner
	 * @param nameKey the name key of a name
	 * @return {@code true} when a resource of the owner has the name key
	 */
	boolean nameKeyInUse(String ownerId, String nameKey);

	/**
	 * Gives the resource to the new owner with its name and its revision number, in 1 conditional update: only while the
	 * old owner owns it. The update also removes the ACL entry for the new owner.
	 *
	 * @param key        the key of the resource
	 * @param ownerId    the user ID of the old owner
	 * @param newOwnerId the user ID of the new owner
	 * @return {@code true} when the resource moved; {@code false} when no resource of the current tenant has the key or
	 *         the old owner does not own it any more
	 * @throws DuplicateKeyException when the new owner has a resource with its name key; nothing changes
	 */
	boolean moveToOwner(String key, String ownerId, String newOwnerId);

	/**
	 * Gives the resource to the new owner with a new name, in 1 conditional update: only while the old owner owns it and
	 * its stored revision number is the one that the caller read. The update also adds 1 to the revision number and
	 * removes the ACL entry for the new owner.
	 *
	 * @param key        the key of the resource
	 * @param ownerId    the user ID of the old owner
	 * @param revision   the revision number that the caller read; the resource gets the next one
	 * @param newOwnerId the user ID of the new owner
	 * @param name       the new name
	 * @param nameKey    the name key of the new name
	 * @return {@code true} when the resource moved; {@code false} when no resource of the current tenant has the key,
	 *         the old owner does not own it any more, or its stored revision number is not the one that the caller read
	 * @throws DuplicateKeyException when the new owner has a resource with the new name key; nothing changes
	 */
	boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
			String nameKey);

	/**
	 * Removes the ACL entry for the OpenCelium user from each resource of the current tenant that has one, of each
	 * owner. Each other entry and each revision number stay.
	 *
	 * @param userId the user ID of the OpenCelium user
	 */
	void removeUserEntries(String userId);

}
