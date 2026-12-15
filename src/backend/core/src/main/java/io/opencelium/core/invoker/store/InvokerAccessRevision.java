package io.opencelium.core.invoker.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The owner and the ACL entries of a stored invoker together with its revision number: the fields of a read that
 * examines the access level of an OpenCelium user and the revision number of a change, before the parts of the invoker
 * are read. The text of the value shows no user ID.
 *
 * @param rule     the owner and the ACL entries of the invoker
 * @param revision the revision number of the stored invoker
 */
record InvokerAccessRevision(AccessRule rule, long revision) {

	/** @return the names of the stored fields that {@link #of} reads */
	static String[] fields() {
		return new String[] { InvokerDocument.OWNER, InvokerDocument.ACL, InvokerDocument.REVISION };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	static InvokerAccessRevision of(Document fields) {
		return new InvokerAccessRevision(StoredAclMapping.toRule(fields),
				fields.get(InvokerDocument.REVISION, Number.class).longValue());
	}

	@Override
	public String toString() {
		return "InvokerAccessRevision[revision=" + revision + "]";
	}

}
