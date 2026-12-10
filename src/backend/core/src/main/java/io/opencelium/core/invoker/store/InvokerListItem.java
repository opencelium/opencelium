package io.opencelium.core.invoker.store;

import java.util.List;

/**
 * An invoker of the list for the OpenCelium user who lists. The text of the value shows no invoker name, description,
 * tag or username, because a log line can show it and these texts can hold a value of the file.
 *
 * @param key         the invoker key
 * @param name        the invoker name
 * @param description the description of the invoker, or {@code null} when the invoker has none
 * @param tags        the tags of the invoker; empty when the invoker has none
 * @param operations  the number of operations of the invoker; the authentication steps are not operations
 * @param owner       the current username of the owner of the invoker, or {@code null} when no user of the current
 *                    tenant has the ID of the owner
 * @param access      the access level of the OpenCelium user who lists: the owner has {@value #OWNER_ACCESS}
 */
record InvokerListItem(String key, String name, String description, List<String> tags, int operations, String owner,
		String access) {

	/** The access level of the owner of an invoker. The list gives only the invokers that the user owns. */
	static final String OWNER_ACCESS = "admin";

	/**
	 * @param summary  the invoker that its owner lists
	 * @param username the current username of the owner of the invoker, or {@code null} when it is not known
	 */
	static InvokerListItem ofOwner(InvokerSummary summary, String username) {
		return new InvokerListItem(summary.key(), summary.name(), summary.description(), summary.tags(),
				summary.operations(), username, OWNER_ACCESS);
	}

	@Override
	public String toString() {
		return "InvokerListItem[key=" + key + ", operations=" + operations + ", access=" + access + "]";
	}

}
