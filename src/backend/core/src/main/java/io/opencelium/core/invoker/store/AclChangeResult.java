package io.opencelium.core.invoker.store;

import io.opencelium.common.acl.AccessRule;

/**
 * The result of the set or the removal of 1 ACL entry of an invoker. Each result tells what the write did, so that the
 * caller gives each of them its own response and never finds the cause in the data again. The owner and the ACL
 * entries of a result hold user IDs, as the stored form does.
 */
public sealed interface AclChangeResult {

	/**
	 * The write set, changed or removed the ACL entry.
	 *
	 * @param rule the owner and the ACL entries as the write stored them
	 */
	record Changed(AccessRule rule) implements AclChangeResult {

	}

	/**
	 * The ACL entry had the access level already, or the ACL entry to remove did not exist, so the write changed
	 * nothing.
	 *
	 * @param rule the owner and the ACL entries that the write found
	 */
	record Unchanged(AccessRule rule) implements AclChangeResult {

	}

	/**
	 * No invoker of the current tenant has the invoker key, or the sender has no access level on the invoker, also after
	 * another change removed its ACL entry. The caller cannot tell the 2 cases apart.
	 */
	record NotFound() implements AclChangeResult {

	}

}
