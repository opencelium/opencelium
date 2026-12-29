package io.opencelium.core.invoker.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The owner and the ACL entries of a stored invoker together with its revision number: the fields of a read that
 * examines the access level of an OpenCelium user and the revision number of a change, before the parts of the invoker
 * are read. The text of the value shows no user ID.
 */
record InvokerAccessRevision(AccessRule rule, long revision) {

	static String[] fields() {
		return new String[] { InvokerDocument.OWNER, InvokerDocument.ACL, InvokerDocument.REVISION };
	}

	static InvokerAccessRevision of(Document fields) {
		return new InvokerAccessRevision(StoredAclMapping.toRule(fields),
				fields.get(InvokerDocument.REVISION, Number.class).longValue());
	}

	@Override
	public String toString() {
		return "InvokerAccessRevision[revision=" + revision + "]";
	}

}
