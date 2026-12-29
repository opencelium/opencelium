package io.opencelium.core.invoker.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The invoker key and the invoker name of a stored invoker together with its owner and its ACL entries: the fields of
 * a read that finds the invokers that an OpenCelium user can use, before any parts of an invoker are read. The text of
 * the value shows no invoker name, because a log line can show it and a name can hold a value of the file.
 */
record InvokerAccessIdentity(InvokerIdentity identity, AccessRule rule) {

	static String[] fields() {
		return new String[] { InvokerDocument.NAME, InvokerDocument.OWNER, InvokerDocument.ACL };
	}

	static InvokerAccessIdentity of(Document fields) {
		return new InvokerAccessIdentity(InvokerIdentity.of(fields), StoredAclMapping.toRule(fields));
	}

	@Override
	public String toString() {
		return "InvokerAccessIdentity[identity=" + identity + "]";
	}

}
