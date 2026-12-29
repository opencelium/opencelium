package io.opencelium.core.invoker.store;

import java.util.List;

import io.opencelium.common.acl.AccessRule;

record InvokerSummary(String key, String name, AccessRule rule, String description, List<String> tags,
		int operations) {

	static final int MAX_DESCRIPTION_LENGTH = 1000;

	static final int MAX_TAGS = 50;

	static final int MAX_TAG_LENGTH = 100;

	InvokerSummary {
		tags = tags == null ? List.of() : List.copyOf(tags);
	}

	/** Without the name, the description and the tags: a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerSummary[key=" + key + ", operations=" + operations + "]";
	}

}
