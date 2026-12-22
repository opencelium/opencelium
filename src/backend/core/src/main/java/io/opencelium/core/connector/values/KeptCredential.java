package io.opencelium.core.connector.values;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;

/**
 * The rule of a kept credential: a change of a value by an OpenCelium user who does not control the credentials of the
 * connector must give each kept credential again. Only the owner controls them. The new owner of a connector that moved
 * from a deleted OpenCelium user did not give them, so it controls them only after a change that gives each kept
 * credential again.
 * <p>
 * A kept credential is a value in the secret storage of a public or a protected item, or a stored text of an item that
 * the invoker marks as protected now. The public values are the stored texts of the items that are public now, without
 * the kept credentials. The rule compares the public values before and after the change exactly. It reads no secret,
 * so each text or {@code null} that the body gives for a protected item or for a kept credential counts as a change,
 * without a comparison. A change that makes a kept credential reach more than before counts too: it turns the TLS
 * certificate check off, it sends the requests through another proxy, or it gives a new accepted address.
 */
final class KeptCredential {

	private KeptCredential() {
	}

	/**
	 * Finds each kept credential that a change of a value must give again. The rule applies when the public values
	 * change, when the change makes a kept credential reach more than before, or when the body names a protected item
	 * or a kept credential. An entry of the body for a private item or for a name that the invoker does not have is no
	 * change here: the value rules refuse it.
	 *
	 * @param items       the items that the invoker has now
	 * @param stored      the values that core keeps for the connector before the change
	 * @param body        the values of the body by item name; a text and {@code null} both give an item again
	 * @param publicAfter the text of each public item after the change, by item name
	 * @param controls    {@code true} when the sender of the change controls the kept credentials, so that it gives
	 *                    none again: it is the owner of the connector, and the connector has no move mark
	 * @param reachesMore {@code true} when a kept credential reaches more after the change: the change turns the stored
	 *                    TLS certificate check off, it sends the requests through another proxy, or it gives an
	 *                    accepted address that the connector lacks
	 * @return 1 error for each kept credential that the body does not give again, in the order of the invoker; empty
	 *         when the rule does not apply
	 */
	static List<ValueError> missing(List<InvokerItem> items, StoredValues stored, Map<String, ?> body,
			Map<String, String> publicAfter, boolean controls, boolean reachesMore) {
		if (controls) {
			return List.of();
		}
		Map<String, String> publicBefore = new LinkedHashMap<>();
		boolean secretValueGiven = false;
		for (InvokerItem item : items) {
			String name = item.name();
			if (item.access() == ItemAccess.PRIVATE) {
				continue;
			}
			boolean keptCredential = isKeptCredential(item, stored);
			if (!keptCredential && stored.texts().containsKey(name)) {
				publicBefore.put(name, stored.texts().get(name));
			}
			if (body.containsKey(name) && (keptCredential || item.access() == ItemAccess.PROTECTED)) {
				secretValueGiven = true;
			}
		}
		if (publicBefore.equals(publicAfter) && !reachesMore && !secretValueGiven) {
			return List.of();
		}
		return notGiven(items, stored, body).map(name -> new ValueError(name, ValueProblem.KEPT_CREDENTIAL)).toList();
	}

	/**
	 * Tells whether the body of a change gives each kept credential again. Such a change ends the move mark of a
	 * connector that moved to a new owner: from then on, its owner gives no kept credential again.
	 *
	 * @param items  the items that the invoker has now
	 * @param stored the values that core keeps for the connector before the change
	 * @param body   the values of the body by item name; a text and {@code null} both give an item again
	 * @return {@code true} when the body names each kept credential, also when the connector has none; {@code false}
	 *         when the body leaves out 1 or more, also when the change changes no value
	 */
	static boolean givesEachKeptCredential(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		return notGiven(items, stored, body).findAny().isEmpty();
	}

	/** The name of each kept credential that the body does not give, in the order of the invoker. */
	private static Stream<String> notGiven(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		return items.stream()
			.filter(item -> isKeptCredential(item, stored))
			.map(InvokerItem::name)
			.filter(name -> !body.containsKey(name));
	}

	/**
	 * Tells whether the stored value of the item is a kept credential: a value in the secret storage of an item that is
	 * not private now, or a stored text of an item that is protected now.
	 */
	private static boolean isKeptCredential(InvokerItem item, StoredValues stored) {
		return switch (item.access()) {
			case PRIVATE -> false;
			case PROTECTED -> stored.secretItems().contains(item.name()) || stored.texts().containsKey(item.name());
			case PUBLIC -> stored.secretItems().contains(item.name());
		};
	}

}
