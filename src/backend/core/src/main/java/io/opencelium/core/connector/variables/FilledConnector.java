package io.opencelium.core.connector.variables;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

public sealed interface FilledConnector {

	int MAX_REFERENCES = 100;

	/// `variables` has the answer for the connector owner for each name in the stored `texts`, never the one for the
	/// sender: the sender can have no access to a global variable of the connector. Above the limit, it still examines
	/// each item: the caller must get a broken rule in place of the limit.
	static FilledConnector of(List<InvokerItem> items, Map<String, String> texts, ConnectionFields connection,
			Map<String, ConnectorGlobalVariable> variables, long maxCharacters) {
		Map<String, String> publicValues = new LinkedHashMap<>();
		Map<String, SecretReference> secrets = new LinkedHashMap<>();
		Set<String> addresses = new HashSet<>(connection.acceptedAddresses());
		boolean aboveLimit = false;
		long characters = 0;
		int references = 0;
		for (InvokerItem item : items) {
			// No request uses the kept text of an item that is private now, and no read shows it.
			if (item.access() == ItemAccess.PRIVATE || !texts.containsKey(item.name())) {
				continue;
			}
			ItemText text = ItemText.readStored(item, texts.get(item.name()));
			int referencesBefore = references;
			references += text.names().size();
			if (text.problem(references > MAX_REFERENCES, variables).isPresent()) {
				return new Refused(text.item(), firstBrokenName(text, referencesBefore, variables));
			}
			Optional<ConnectorGlobalVariable.Secret> secret = text.secretIn(variables);
			if (secret.isPresent()) {
				if (!isProtected(secret.get(), connection)) {
					return new Refused(text.item(), text.names().getFirst());
				}
				secrets.put(text.item(), secret.get().secret());
				addresses.retainAll(secret.get().addresses());
			}
			if (text.isPublic() && !aboveLimit) {
				Optional<String> value = text.filledWith(variables, maxCharacters - characters);
				aboveLimit = value.isEmpty();
				characters += value.map(String::length).orElse(0);
				value.ifPresent(filled -> publicValues.put(text.item(), filled));
			}
		}
		return aboveLimit ? new AboveLimit() : new Filled(publicValues, secrets, addresses);
	}

	/// An address that the secret lost does not count: only the request to this address must not go out.
	private static boolean isProtected(ConnectorGlobalVariable.Secret secret, ConnectionFields connection) {
		return ProtectionRules.brokenBy(connection, secret)
			.stream()
			.allMatch(rule -> rule == ProtectionRule.ADDRESS_OF_THE_SECRET);
	}

	private static @Nullable String firstBrokenName(ItemText text, int referencesBefore,
			Map<String, ConnectorGlobalVariable> variables) {
		if (text.hasIncorrectReference()) {
			return null;
		}
		List<String> names = text.names();
		return IntStream.range(0, names.size())
			.filter(index -> referencesBefore + index >= MAX_REFERENCES || !text.canUse(names.get(index), variables))
			.mapToObj(names::get)
			.findFirst()
			.orElseThrow();
	}

	/// `publicValues` has the values of the global variables, which can be private: no document, response or log line
	/// may get them. `addresses` has only the accepted addresses that each secret of a global variable has too.
	record Filled(Map<String, String> publicValues, Map<String, SecretReference> secrets, Set<String> addresses)
			implements FilledConnector {

		public Filled {
			// Not Map.copyOf and not Set.copyOf: they are very slow with many names of 1 hash code, which an OpenCelium
			// user can choose.
			publicValues = Collections.unmodifiableMap(new LinkedHashMap<>(publicValues));
			secrets = Collections.unmodifiableMap(new LinkedHashMap<>(secrets));
			addresses = Collections.unmodifiableSet(new HashSet<>(addresses));
		}

		/// Only the counts: a log line can show the text of a record.
		@Override
		public String toString() {
			return "Filled[publicValues=" + publicValues.size() + ", secrets=" + secrets.size() + ", addresses="
					+ addresses.size() + "]";
		}

	}

	/// `name` is `null` for an incorrect reference, which has no correct name.
	record Refused(String item, @Nullable String name) implements FilledConnector {

	}

	record AboveLimit() implements FilledConnector {

	}

}
