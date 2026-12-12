package io.opencelium.core.invoker.store;

import java.util.List;

import io.opencelium.common.acl.AccessRule;

/**
 * The fields of a stored invoker that the list shows: a read of these few fields gives them, so that the parts of the
 * invoker, which can be large, stay in the database. The owner and the ACL entries are there for the access level that
 * the list shows. The text of the value shows no invoker name, description or tag, because a log line can show it and
 * these texts can hold a value of the file.
 *
 * @param key         the invoker key
 * @param name        the invoker name
 * @param rule        the ID of the owner of the invoker and the ACL entries of the invoker
 * @param description the description of the invoker, or {@code null} when the invoker has none
 * @param tags        the tags of the invoker; empty when the invoker has none
 * @param operations  the number of operations of the invoker; the authentication steps are not operations
 */
record InvokerSummary(String key, String name, AccessRule rule, String description, List<String> tags,
		int operations) {

	InvokerSummary {
		tags = tags == null ? List.of() : List.copyOf(tags);
	}

	@Override
	public String toString() {
		return "InvokerSummary[key=" + key + ", operations=" + operations + "]";
	}

}
