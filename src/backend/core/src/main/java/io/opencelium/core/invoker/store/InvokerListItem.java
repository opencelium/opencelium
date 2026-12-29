package io.opencelium.core.invoker.store;

import java.util.List;
import java.util.Locale;

import io.opencelium.common.acl.AccessLevel;

/**
 * An invoker of the list for the OpenCelium user who lists. The text of the value shows no invoker name, description,
 * tag or username, because a log line can show it and these texts can hold a value of the file.
 *
 * @param description the description of the invoker, or {@code null} when the invoker has none; short, as in
 *                    {@link InvokerSummary}
 * @param tags        the tags of the invoker; empty when the invoker has none; short, as in {@link InvokerSummary}
 * @param owner       the current username of the owner of the invoker, or {@code null} when no user of the current
 *                    tenant has the ID of the owner
 * @param icon        the fingerprint of the icon of the invoker, or {@code null} when the invoker has no icon
 */
record InvokerListItem(String key, String name, String description, List<String> tags, int operations, String owner,
		String access, String icon) {

	/**
	 * @param username the current username of the owner of the invoker, or {@code null} when it is not known
	 * @param icon     the fingerprint of the icon of the invoker, or {@code null} when the invoker has no icon
	 */
	static InvokerListItem of(InvokerSummary summary, String username, AccessLevel level, String icon) {
		return new InvokerListItem(summary.key(), summary.name(), summary.description(), summary.tags(),
				summary.operations(), username, level.name().toLowerCase(Locale.ROOT), icon);
	}

	@Override
	public String toString() {
		return "InvokerListItem[key=" + key + ", operations=" + operations + ", access=" + access + "]";
	}

}
