package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The result of the rules of a change of the values of a connector. */
public sealed interface ValueChange {

	/**
	 * The values after the change obey the value rules.
	 *
	 * @param publicValues the text of each public item after the change, by item name, also a default of the invoker
	 * @param newSecrets   each value that goes to the secret storage as a new secret, by item name: a new text of a
	 *                     protected item, and the stored text of an item that is protected now and that the body does
	 *                     not name
	 * @param keptSecrets  the name of each item whose stored secret stays
	 * @param addresses    the accepted addresses of the connector after the change, each as
	 *                     {@code scheme://host:port}: the stored ones, or the ones that the invoker and the public
	 *                     values give now when the change accepts them. The merge of the body into the stored values
	 *                     leaves the list empty, and {@link ConnectorValues#change} sets it.
	 * @param givesEachKeptCredential {@code true} when the body gives each kept credential of the connector again, as a
	 *                     text or as {@code null}, also when the connector has none; such a change ends the move mark
	 *                     of the connector
	 */
	record Accepted(Map<String, String> publicValues, Map<String, String> newSecrets, Set<String> keptSecrets,
			List<String> addresses, boolean givesEachKeptCredential) implements ValueChange {

		public Accepted {
			publicValues = Collections.unmodifiableMap(new LinkedHashMap<>(publicValues));
			newSecrets = Collections.unmodifiableMap(new LinkedHashMap<>(newSecrets));
			keptSecrets = Collections.unmodifiableSet(new LinkedHashSet<>(keptSecrets));
			addresses = List.copyOf(addresses);
		}

		/**
		 * @param newAddresses the accepted addresses after the change
		 * @return the same change with the accepted addresses
		 */
		Accepted withAddresses(List<String> newAddresses) {
			return new Accepted(publicValues, newSecrets, keptSecrets, newAddresses, givesEachKeptCredential);
		}

		/**
		 * Only the counts of the values: a new secret is a credential, a public value can be an address, and a log line
		 * can show it.
		 */
		@Override
		public String toString() {
			return "Accepted[publicValues=" + publicValues.size() + ", newSecrets=" + newSecrets.size()
					+ ", keptSecrets=" + keptSecrets.size() + ", addresses=" + addresses.size()
					+ ", givesEachKeptCredential=" + givesEachKeptCredential + "]";
		}

	}

	/**
	 * At least 1 item breaks a value rule, or the change does not give a kept credential again.
	 *
	 * @param errors 1 error for each item that breaks a rule
	 */
	record Refused(List<ValueError> errors) implements ValueChange {

		public Refused {
			errors = List.copyOf(errors);
		}

	}

}
