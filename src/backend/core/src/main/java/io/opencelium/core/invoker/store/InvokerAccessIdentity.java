package io.opencelium.core.invoker.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

record InvokerAccessIdentity(InvokerIdentity identity, AccessRule rule) {

	static String[] fields() {
		return new String[] { InvokerDocument.NAME, InvokerDocument.OWNER, InvokerDocument.ACL };
	}

	static InvokerAccessIdentity of(Document fields) {
		return new InvokerAccessIdentity(InvokerIdentity.of(fields), StoredAclMapping.toRule(fields));
	}

	/** Without the name and the user IDs: a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerAccessIdentity[identity=" + identity + "]";
	}

}
