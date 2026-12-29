package io.opencelium.core.connector.store;

import java.util.Locale;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.connector.shared.TestResult;

record ConnectorListItem(String key, String name, String description, String invoker, String owner, String access,
		TestResult test) {

	static ConnectorListItem of(ConnectorSummary summary, String username, AccessLevel level, TestResult test) {
		return new ConnectorListItem(summary.key(), summary.name(), summary.description(), summary.invoker(), username,
				level.name().toLowerCase(Locale.ROOT), test);
	}

	/** Without the name, the description and the username: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorListItem[key=" + key + ", invoker=" + invoker + ", access=" + access + "]";
	}

}
