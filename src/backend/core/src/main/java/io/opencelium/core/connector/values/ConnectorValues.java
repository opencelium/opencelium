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

/**
 * The value rules of the make of a connector, against the items of its invoker. A value is a text with 1 character or
 * more, and the connector keeps it as it is. A private item gets no value from the body, a public item without a value
 * gets the default of the invoker, a protected value is not the mask, and each required item has a value. Each item
 * that breaks a rule gets 1 error, and an item that the body gives with a value that is no text is not also missing.
 * <p>
 * The same class gives the values of the read of a connector, against the items that the invoker has at the time of
 * the read. The read shows the mask for the value of each item that is protected now and for each value in the secret
 * storage, also when the item was public at the make, so that the values of the read hold no stored text of an item
 * that the invoker now protects. It shows no value of an item that is private now or that the invoker no longer has,
 * and it names each required item without a value. The accepted addresses are not a part of this rule: an address that
 * the connector accepted while its items were public stays in the read, also when 1 of them is protected or private now
 * or the invoker no longer has it, until a change accepts the addresses again.
 * <p>
 * A change of the values merges the body into the stored values and applies the value rules to all values after the
 * merge. It then applies the rule of a kept credential, so a change by an OpenCelium user who does not control the
 * credentials of the connector cannot keep a credential for a new address or for a new proxy. The owner controls them,
 * except for a connector with the move mark. The result says where core keeps each value and whether the change gives
 * each kept credential again, and it gives no secret ID.
 * <p>
 * The same class gives the accepted addresses of a connector, from the requests of its invoker and the public values
 * that core keeps. The make sets the accepted addresses. A change of the values keeps the stored ones, or sets them
 * again from the invoker as it is now and the public values after the change when the change accepts them. For an
 * OpenCelium user who does not control the credentials, an address that the stored ones lack counts for the rule of a
 * kept credential as a change of the values does. The class also gives the config that a request of the connector uses,
 * so that the request sees the same public items as the accepted addresses.
 */
@Component
public final class ConnectorValues {

	/** The text that a read shows in place of the value of a protected item. */
	public static final String MASK = "****";

	public ConnectorValues() {
	}

	/**
	 * Examines the values of the body of a make against the items of the invoker.
	 *
	 * @param items  the items of the invoker
	 * @param values the values of the body, by item name, as the JSON form gives them: a {@link String} for a JSON
	 *               text, and each other value, also {@code null}, is no text; empty when the body has none
	 * @return the values that core keeps, or each item that breaks a rule
	 */
	public ValueCheck check(List<InvokerItem> items, Map<String, ?> values) {
		Map<String, InvokerItem> itemsByName = new LinkedHashMap<>();
		items.forEach(item -> itemsByName.put(item.name(), item));
		List<ValueError> errors = new ArrayList<>();
		for (Map.Entry<String, ?> value : values.entrySet()) {
			InvokerItem item = itemsByName.get(value.getKey());
			ValueProblem problem = item == null ? ValueProblem.UNKNOWN_ITEM : problemOf(item, value.getValue());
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

	/**
	 * The accepted addresses of a new connector: the address of each request of its invoker with the public values of
	 * the make.
	 *
	 * @param invoker      the items and the request URLs of the invoker
	 * @param publicValues the text of each public item of the connector, by item name, also a default of the invoker
	 * @return the addresses as {@code scheme://host:port}, each 1 time, in the order of the requests: the
	 *         authentication steps first, then the operations
	 */
	public List<String> addresses(InvokerParts invoker, Map<String, String> publicValues) {
		return AcceptedAddresses.of(invoker, publicValues, Set.of());
	}

	/**
	 * The config of the invoker as the rule of the accepted addresses sees it: an item whose value is in the secret
	 * storage is protected, also when the invoker marks it as public now, because the request puts that secret into the
	 * request. A request of the connector uses this config, so that it sees the same public items as the make of the
	 * accepted addresses.
	 *
	 * @param config      the items of the config of the invoker, with their access
	 * @param secretItems the name of each item whose value of the connector the secret storage holds
	 * @return the items in the order of the config
	 */
	public List<ConfigItem> addressConfig(List<ConfigItem> config, Set<String> secretItems) {
		return AcceptedAddresses.configOf(config, secretItems);
	}

	/**
	 * Examines a change of the values of a connector against the items that its invoker has now and the values that
	 * core keeps for it: the value rules over all values after the change, and then the rule of a kept credential.
	 * The accepted addresses of the result are the stored ones, or with {@code acceptAddresses} the ones that the
	 * invoker and the public values after the change give. An address that the stored ones lack counts as a change for
	 * the rule of a kept credential, as the end of the TLS certificate check and a change to another proxy do, because
	 * a kept credential then goes to a new address or to a new party.
	 *
	 * @param invoker         the items that the invoker has now, with the default values, and its request URLs
	 * @param stored          the values that core keeps for the connector before the change
	 * @param storedAddresses the accepted addresses that the connector has before the change
	 * @param body            the values of the body by item name, as the JSON form gives them: a {@link String} for a
	 *                        text, {@code null} to remove the value, and each other value breaks a rule
	 * @param controls        {@code true} when the sender of the change controls the kept credentials, so that it gives
	 *                        none again: it is the owner of the connector, and the connector has no move mark
	 * @param reachesMore     {@code true} when the change makes a kept credential reach more than before, outside the
	 *                        values and the addresses: the stored TLS certificate check is on and the change turns it
	 *                        off, or the change sends the requests through another proxy
	 * @param acceptAddresses {@code true} when the change sets the accepted addresses again
	 * @return the place of each value and the accepted addresses after the change, or each item that breaks a rule
	 */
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

	/**
	 * The name of each item whose value is in the secret storage after the change: the stored secrets that stay, also
	 * of an item that is public now, and the new secrets.
	 */
	private static Set<String> secretItemsOf(ValueChange.Accepted accepted) {
		Set<String> items = new LinkedHashSet<>(accepted.keptSecrets());
		items.addAll(accepted.newSecrets().keySet());
		return items;
	}

	/**
	 * The values and the missing items of the read of a connector, against the items that its invoker has now. The
	 * stored values do not change: only the read form follows the invoker.
	 *
	 * @param items       the current items of the invoker, without default values; empty when the invoker is gone
	 * @param texts       the stored text of each value of the connector, by item name
	 * @param secretItems the name of each item whose value of the connector the secret storage holds
	 * @return each stored value of a current public or protected item, and each current required item without a value
	 */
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

	/**
	 * The rules of the body entry of an item that the invoker has, which a make and a change share.
	 *
	 * @return the rule that the value of the item breaks; {@code null} when the value obeys the rules
	 */
	static ValueProblem problemOf(InvokerItem item, Object value) {
		if (item.access() == ItemAccess.PRIVATE) {
			return ValueProblem.PRIVATE_ITEM;
		}
		if (!(value instanceof String text)) {
			return ValueProblem.NOT_TEXT;
		}
		if (text.isEmpty()) {
			return ValueProblem.EMPTY_VALUE;
		}
		return item.access() == ItemAccess.PROTECTED && text.equals(MASK) ? ValueProblem.MASK_VALUE : null;
	}

}
