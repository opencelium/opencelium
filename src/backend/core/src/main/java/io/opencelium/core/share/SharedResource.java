package io.opencelium.core.share;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;

/**
 * The stored owner and ACL entries of the resources of 1 feature, for the share service. The feature of the resource
 * implements it on its own collection, in the current tenant only. Each operation asks the access control for the
 * access level {@link AccessLevel#ADMIN} of the sender, so that no caller gets or changes the ACL entries of a resource
 * without it.
 */
public interface SharedResource {

	/**
	 * Reads the owner and the stored ACL entries of the resource, of any owner in the current tenant.
	 *
	 * @param sender the OpenCelium user who asks
	 * @param key    the key of the resource
	 * @return the owner and the ACL entries; nothing when no resource of the current tenant has the key and when the
	 *         sender has no access level on the resource, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@link AccessLevel#ADMIN}
	 */
	Optional<StoredAcl> readAcl(UserPrincipal sender, String key);

	/**
	 * Replaces the stored list of ACL entries in 1 conditional update: only when the stored list is equal to the list
	 * that the caller read, in each entry, each field and the order, and only when the access condition of the access
	 * control with {@link AccessLevel#ADMIN} matches for the sender. The write keeps the owner and the revision number.
	 *
	 * @param sender   the OpenCelium user who changes the list
	 * @param key      the key of the resource
	 * @param expected the stored entries that the caller read; empty for a resource with no entry, also a resource that
	 *                 has no stored list
	 * @param entries  the new stored entries
	 * @return {@code true} when the list is replaced; {@code false} when no resource has the key, the stored list is not
	 *         the expected one, or the sender has no longer the access level {@link AccessLevel#ADMIN}
	 */
	boolean replaceAcl(UserPrincipal sender, String key, List<Document> expected, List<Document> entries);

	/** @return the access levels that an ACL entry of the resource can have */
	Set<AccessLevel> levels();

	/** @return the word for the resource in the log line of a change, in lower case, for example {@code invoker} */
	String noun();

}
