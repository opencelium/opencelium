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
 *
 * @param rule   the owner and the ACL entries of the invoker
 * @param config the items of the config in the order of the invoker
 */
record InvokerAccessConfig(AccessRule rule, List<ConfigItem> config) {

	InvokerAccessConfig {
		config = List.copyOf(config);
	}

	/** @return the names of the stored fields that {@link #of} reads */
	static String[] fields() {
		return new String[] { InvokerDocument.OWNER, InvokerDocument.ACL, InvokerStorageMapping.configField() };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	static InvokerAccessConfig of(Document fields) {
		return new InvokerAccessConfig(StoredAclMapping.toRule(fields), InvokerStorageMapping.toConfig(fields));
	}

	@Override
	public String toString() {
		return "InvokerAccessConfig[items=" + config.size() + "]";
	}

}
