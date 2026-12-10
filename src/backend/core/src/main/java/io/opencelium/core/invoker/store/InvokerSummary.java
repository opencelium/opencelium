package io.opencelium.core.invoker.store;

import java.util.List;

/**
 * The fields of a stored invoker that the list shows: a read of these few fields gives them, so that the parts of the
 * invoker, which can be large, stay in the database. The text of the value shows no invoker name, description or tag,
 * because a log line can show it and these texts can hold a value of the file.
 *
 * @param key         the invoker key
 * @param name        the invoker name
 * @param owner       the ID of the OpenCelium user who owns the invoker
 * @param description the description of the invoker, or {@code null} when the invoker has none
 * @param tags        the tags of the invoker; empty when the invoker has none
 * @param operations  the number of operations of the invoker; the authentication steps are not operations
 */
record InvokerSummary(String key, String name, String owner, String description, List<String> tags, int operations) {

	InvokerSummary {
		tags = tags == null ? List.of() : List.copyOf(tags);
	}

	@Override
	public String toString() {
		return "InvokerSummary[key=" + key + ", operations=" + operations + "]";
	}

}
