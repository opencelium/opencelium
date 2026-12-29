package io.opencelium.core.share.move;

import java.util.List;
import java.util.Optional;

/**
 * No operation asks the access control: only the delete of an OpenCelium user may move resources, and its sender has
 * {@code admin} on each resource of the tenant.
 */
public interface MovableResources {

	List<NameRevision> findNameRevisionsOfOwner(String ownerId);

	Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key);

	boolean nameKeyInUse(String ownerId, String nameKey);

	/**
	 * Must be 1 conditional update, only while the old owner owns the resource. It also removes the ACL entry for the
	 * new owner.
	 */
	boolean moveToOwner(String key, String ownerId, String newOwnerId);

	/**
	 * As {@link #moveToOwner}, and only while the stored revision number is {@code revision}: a numbered form of an old
	 * name must not replace a name that a change wrote in between.
	 */
	boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
			String nameKey);

	void removeUserEntries(String userId);

}
