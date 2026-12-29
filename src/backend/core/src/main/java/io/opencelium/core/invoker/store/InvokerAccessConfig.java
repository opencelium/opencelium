package io.opencelium.core.invoker.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.authz.StoredAclMapping;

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

	/** Without the user IDs and the items: a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerAccessConfig[items=" + config.size() + "]";
	}

}
