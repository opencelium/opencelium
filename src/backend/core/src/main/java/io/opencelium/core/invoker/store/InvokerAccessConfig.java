package io.opencelium.core.invoker.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The owner and the ACL entries of a stored invoker together with its config: the fields of a read that examines the
 * access level of an OpenCelium user before it gives the items, and leaves the operations and the authentication steps
 * of the invoker in the database. The text of the value shows no user ID and no item.
 */
record InvokerAccessConfig(AccessRule rule, List<ConfigItem> config) {

	InvokerAccessConfig {
		config = List.copyOf(config);
	}

	static String[] fields() {
		return new String[] { InvokerDocument.OWNER, InvokerDocument.ACL, InvokerStorageMapping.configField() };
	}

	static InvokerAccessConfig of(Document fields) {
		return new InvokerAccessConfig(StoredAclMapping.toRule(fields), InvokerStorageMapping.toConfig(fields));
	}

	@Override
	public String toString() {
		return "InvokerAccessConfig[items=" + config.size() + "]";
	}

}
