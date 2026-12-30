package io.opencelium.core.connector.values;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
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
import io.opencelium.execution.reference.ConnectorValuePart;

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
		Map<String, String> texts = textsAfterMake(items, values).texts();
		Map<String, String> publicValues = new LinkedHashMap<>();
		Map<String, String> references = new LinkedHashMap<>();
		Map<String, String> protectedValues = new LinkedHashMap<>();
		for (InvokerItem item : items) {
			if (item.access() == ItemAccess.PRIVATE) {
				continue;
			}
			String text = texts.get(item.name());
			if (text != null) {
				Map<String, String> ofAProtectedItem = isOneReference(text) ? references : protectedValues;
				(item.access() == ItemAccess.PUBLIC ? publicValues : ofAProtectedItem).put(item.name(), text);
			}
			else if (!values.containsKey(item.name()) && item.required()) {
				errors.add(new ValueError(item.name(), ValueProblem.MISSING_VALUE));
			}
		}
		return errors.isEmpty() ? new ValueCheck.Accepted(publicValues, references, protectedValues)
				: new ValueCheck.Refused(errors);
	}

	public TextsAfterRequest textsAfterMake(List<InvokerItem> items, Map<String, ?> values) {
		return TextsAfterRequest.ofMake(items, values);
	}

	public TextsAfterRequest textsAfterChange(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		return TextsAfterRequest.ofChange(items, stored, body);
	}

	public Acceptance acceptanceAtTheMake(InvokerParts invoker, AddressTexts filledTexts) {
		return AcceptedAddresses.of(invoker, filledTexts, Set.of());
	}

	public List<ConfigItem> addressConfig(List<ConfigItem> config, Set<String> secretItems) {
		return AcceptedAddresses.configOf(config, secretItems);
	}

	/**
	 * An item with a stored text and without a text in {@code textsAfter} has a new value that no request can use. It
	 * counts as protected: an empty text in its place could give an address that no request has.
	 */
	public NewAddress newAddress(InvokerParts invoker, StoredValues stored, List<String> storedAddresses,
			List<String> urlFingerprints, AddressTexts textsBefore, AddressTexts textsAfter) {
		Set<String> withoutAddress = new HashSet<>(stored.texts().keySet());
		withoutAddress.removeAll(textsAfter.texts().keySet());
		withoutAddress.addAll(stored.secretItems());
		return NewAddress.of(storedAddresses, urlFingerprints, invoker.requestUrls(),
				AcceptedAddresses.configOf(invoker.config(), withoutAddress), textsBefore, textsAfter);
	}

	/** The errors of a change without the rule of a kept credential, which needs the addresses of a correct change. */
	public List<ValueError> changeErrors(List<InvokerItem> items, StoredValues stored, Map<String, ?> body) {
		return ChangeRules.apply(items, stored, body) instanceof ValueChange.Refused refused ? refused.errors()
				: List.of();
	}

	/**
	 * {@code filledTexts} can hold the private value of a global variable, so only the addresses and the fingerprints
	 * come from it, and a fingerprint has no value: the result has the texts with their references.
	 */
	public ValueChange change(InvokerParts invoker, StoredValues stored, List<String> storedAddresses,
			Map<String, ?> body, boolean controls, boolean reachesMore, boolean acceptAddresses,
			AddressTexts filledTexts) {
		ValueChange applied = ChangeRules.apply(invoker.items(), stored, body);
		if (!(applied instanceof ValueChange.Accepted accepted)) {
			return applied;
		}
		Acceptance acceptance = acceptAddresses ? AcceptedAddresses.of(invoker, filledTexts, secretItemsOf(accepted))
				: null;
		List<String> addresses = acceptance == null ? storedAddresses : acceptance.addresses();
		boolean reaches = reachesMore || AcceptedAddresses.isNew(storedAddresses, addresses);
		List<ValueError> missing = KeptCredential.missing(invoker.items(), stored, body, accepted.publicValues(),
				controls, reaches);
		if (!missing.isEmpty()) {
			return new ValueChange.Refused(missing);
		}
		// Another user with the access level edit must not confirm a changed invoker for the owner of the credentials:
		// a changed URL can still give only accepted addresses, and the rule of a kept credential then refuses nothing.
		boolean acceptsUrls = acceptance != null && (controls || accepted.givesEachKeptCredential());
		return accepted.withAddresses(addresses, acceptsUrls ? acceptance.urlFingerprints() : null);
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
				String text = texts.get(item.name());
				// Each other text of a protected item can hold a credential, also beside a reference.
				shown.put(item.name(), item.access() == ItemAccess.PROTECTED && !isOneReference(text) ? MASK : text);
			}
			else if (item.required()) {
				missing.add(item.name());
			}
		}
		return new ShownValues(shown, missing);
	}

	static boolean isOneReference(String text) {
		Iterator<ConnectorValuePart> parts = ConnectorValuePart.readText(text).iterator();
		return parts.hasNext() && parts.next() instanceof ConnectorValuePart.GlobalVariable && !parts.hasNext();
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
