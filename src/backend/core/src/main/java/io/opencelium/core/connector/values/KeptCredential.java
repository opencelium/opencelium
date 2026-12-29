package io.opencelium.core.connector.values;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;

/**
 * Without this rule, an OpenCelium user with the access level {@code edit} could send the credentials of another person
 * to a system of its own: with a new public value, for example in the path of an accepted address, with a new address,
 * another proxy or no TLS certificate check.
 */
final class KeptCredential {

	private KeptCredential() {
	}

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
				// Not compared with the stored value, also not with a stored text: another answer for the correct value
				// would tell the sender that a guess of the credential is correct.
				secretValueGiven = true;
			}
		}
		if (publicBefore.equals(publicAfter) && !reachesMore && !secretValueGiven) {
			return List.of();
		}
		return notGiven(items, stored, body).map(name -> new ValueError(name, ValueProblem.KEPT_CREDENTIAL)).toList();
	}

	static boolean givesEachKeptCredential(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		return notGiven(items, stored, body).findAny().isEmpty();
	}

	private static Stream<String> notGiven(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		return items.stream()
			.filter(item -> isKeptCredential(item, stored))
			.map(InvokerItem::name)
			.filter(name -> !body.containsKey(name));
	}

	private static boolean isKeptCredential(InvokerItem item, StoredValues stored) {
		return switch (item.access()) {
			case PRIVATE -> false;
			case PROTECTED -> stored.secretItems().contains(item.name()) || stored.texts().containsKey(item.name());
			case PUBLIC -> stored.secretItems().contains(item.name());
		};
	}

}
