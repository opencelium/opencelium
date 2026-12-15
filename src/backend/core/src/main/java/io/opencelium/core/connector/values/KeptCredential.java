package io.opencelium.core.connector.values;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;

/**
 * The rule of a kept credential: a change by an OpenCelium user who is not the owner that changes a public value or
 * turns the TLS certificate check off must give each kept credential again.
 * <p>
 * A kept credential is a value in the secret storage of a public or a protected item, or a stored text of an item that
 * the invoker marks as protected now. The public values are the stored texts of the items that are public now, without
 * the kept credentials. The rule compares the public values before and after the change exactly, and it reads no
 * secret.
 */
final class KeptCredential {

	private KeptCredential() {
	}

	/**
	 * @param items        the items that the invoker has now
	 * @param stored       the values that core keeps for the connector before the change
	 * @param body         the values of the body by item name; a text and {@code null} both give an item again
	 * @param publicAfter  the text of each public item after the change, by item name
	 * @param owner        {@code true} when the sender of the change is the owner of the connector
	 * @param tlsTurnedOff {@code true} when the stored TLS certificate check is on and the change turns it off
	 * @return 1 error for each kept credential that the body does not give again, in the order of the invoker; empty
	 *         when the rule does not apply
	 */
	static List<ValueError> missing(List<InvokerItem> items, StoredValues stored, Map<String, ?> body,
			Map<String, String> publicAfter, boolean owner, boolean tlsTurnedOff) {
		if (owner) {
			return List.of();
		}
		List<String> keptCredentials = new ArrayList<>();
		Map<String, String> publicBefore = new LinkedHashMap<>();
		for (InvokerItem item : items) {
			String name = item.name();
			if (item.access() == ItemAccess.PRIVATE) {
				continue;
			}
			boolean storedText = stored.texts().containsKey(name);
			if (stored.secretItems().contains(name) || item.access() == ItemAccess.PROTECTED && storedText) {
				keptCredentials.add(name);
			}
			else if (storedText) {
				publicBefore.put(name, stored.texts().get(name));
			}
		}
		if (publicBefore.equals(publicAfter) && !tlsTurnedOff) {
			return List.of();
		}
		return keptCredentials.stream()
			.filter(name -> !body.containsKey(name))
			.map(name -> new ValueError(name, ValueProblem.KEPT_CREDENTIAL))
			.toList();
	}

}
