package io.opencelium.core.connector.values;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.invoker.items.ItemAccess;

@Component
public final class ConnectorValues {

	public static final String MASK = "****";

	public ConnectorValues() {
	}

	public ValueCheck check(List<InvokerItem> items, Map<String, ?> values) {
		Map<String, InvokerItem> itemsByName = new LinkedHashMap<>();
		items.forEach(item -> itemsByName.put(item.name(), item));
		List<ValueError> errors = new ArrayList<>();
		for (Map.Entry<String, ?> value : values.entrySet()) {
			InvokerItem item = itemsByName.get(value.getKey());
			ValueProblem problem = item == null ? ValueProblem.UNKNOWN_ITEM
					: problemOf(item, value.getValue(), false);
			if (problem != null) {
				errors.add(new ValueError(value.getKey(), problem));
			}
		}
		Map<String, String> publicValues = new LinkedHashMap<>();
		Map<String, String> protectedValues = new LinkedHashMap<>();
		for (InvokerItem item : items) {
			if (item.access() == ItemAccess.PRIVATE) {
				continue;
			}
			boolean given = values.containsKey(item.name());
			if (given && values.get(item.name()) instanceof String text) {
				(item.access() == ItemAccess.PUBLIC ? publicValues : protectedValues).put(item.name(), text);
			}
			else if (!given && item.access() == ItemAccess.PUBLIC && item.defaultValue() != null) {
				publicValues.put(item.name(), item.defaultValue());
			}
			else if (!given && item.required()) {
				errors.add(new ValueError(item.name(), ValueProblem.MISSING_VALUE));
			}
		}
		return errors.isEmpty() ? new ValueCheck.Accepted(publicValues, protectedValues)
				: new ValueCheck.Refused(errors);
	}

	public List<String> addresses(InvokerParts invoker, Map<String, String> publicValues) {
		return AcceptedAddresses.of(invoker, publicValues, Set.of());
	}

	public List<ConfigItem> addressConfig(List<ConfigItem> config, Set<String> secretItems) {
		return AcceptedAddresses.configOf(config, secretItems);
	}

	public ValueChange change(InvokerParts invoker, StoredValues stored, List<String> storedAddresses,
			Map<String, ?> body, boolean controls, boolean reachesMore, boolean acceptAddresses) {
		ValueChange applied = ChangeRules.apply(invoker.items(), stored, body);
		if (!(applied instanceof ValueChange.Accepted accepted)) {
			return applied;
		}
		List<String> addresses = acceptAddresses ? AcceptedAddresses.of(invoker, accepted.publicValues(),
				secretItemsOf(accepted)) : storedAddresses;
		boolean reaches = reachesMore || AcceptedAddresses.isNew(storedAddresses, addresses);
		List<ValueError> missing = KeptCredential.missing(invoker.items(), stored, body, accepted.publicValues(),
				controls, reaches);
		return missing.isEmpty() ? accepted.withAddresses(addresses) : new ValueChange.Refused(missing);
	}

	private static Set<String> secretItemsOf(ValueChange.Accepted accepted) {
		Set<String> items = new LinkedHashSet<>(accepted.keptSecrets());
		items.addAll(accepted.newSecrets().keySet());
		return items;
	}

	public ShownValues show(List<InvokerItem> items, Map<String, String> texts, Set<String> secretItems) {
		Map<String, String> shown = new LinkedHashMap<>();
		List<String> missing = new ArrayList<>();
		for (InvokerItem item : items) {
			if (item.access() == ItemAccess.PRIVATE) {
				continue;
			}
			if (secretItems.contains(item.name())) {
				shown.put(item.name(), MASK);
			}
			else if (texts.containsKey(item.name())) {
				shown.put(item.name(), item.access() == ItemAccess.PROTECTED ? MASK : texts.get(item.name()));
			}
			else if (item.required()) {
				missing.add(item.name());
			}
		}
		return new ShownValues(shown, missing);
	}

	static ValueProblem problemOf(InvokerItem item, Object value, boolean storedAsSecret) {
		if (item.access() == ItemAccess.PRIVATE) {
			return ValueProblem.PRIVATE_ITEM;
		}
		if (!(value instanceof String text)) {
			return ValueProblem.NOT_TEXT;
		}
		if (text.isEmpty()) {
			return ValueProblem.EMPTY_VALUE;
		}
		// A client that sends a read back must not replace the credential with the mask.
		boolean shownAsMask = item.access() == ItemAccess.PROTECTED || storedAsSecret;
		return shownAsMask && text.equals(MASK) ? ValueProblem.MASK_VALUE : null;
	}

}
