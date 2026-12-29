package io.opencelium.core.invoker.store;

import java.util.List;
import java.util.Locale;

import io.opencelium.common.acl.AccessLevel;

/** {@code owner} is {@code null} when no OpenCelium user of the tenant has the ID of the owner. */
record InvokerListItem(String key, String name, String description, List<String> tags, int operations, String owner,
		String access, String icon) {

	static InvokerListItem of(InvokerSummary summary, String username, AccessLevel level, String icon) {
		return new InvokerListItem(summary.key(), summary.name(), summary.description(), summary.tags(),
				summary.operations(), username, level.name().toLowerCase(Locale.ROOT), icon);
	}

	/** Without the name, the description, the tags and the username: a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerListItem[key=" + key + ", operations=" + operations + ", access=" + access + "]";
	}

}
