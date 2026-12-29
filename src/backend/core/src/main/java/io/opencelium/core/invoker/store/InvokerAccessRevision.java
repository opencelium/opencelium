package io.opencelium.core.invoker.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

record InvokerAccessRevision(AccessRule rule, long revision) {

	static String[] fields() {
		return new String[] { InvokerDocument.OWNER, InvokerDocument.ACL, InvokerDocument.REVISION };
	}

	static InvokerAccessRevision of(Document fields) {
		return new InvokerAccessRevision(StoredAclMapping.toRule(fields),
				fields.get(InvokerDocument.REVISION, Number.class).longValue());
	}

	/** Without the user IDs: a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerAccessRevision[revision=" + revision + "]";
	}

}
