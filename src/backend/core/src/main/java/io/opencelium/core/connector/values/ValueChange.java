package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

public sealed interface ValueChange {

	/**
	 * {@code references} has the protected items whose text is only 1 reference, which is no credential.
	 * {@code urlFingerprints} is {@code null} when the stored ones stay.
	 */
	record Accepted(Map<String, String> publicValues, Map<String, String> references, Map<String, String> newSecrets,
			Set<String> keptSecrets, List<String> addresses, @Nullable List<String> urlFingerprints,
			boolean givesEachKeptCredential) implements ValueChange {

		public Accepted {
			publicValues = Collections.unmodifiableMap(new LinkedHashMap<>(publicValues));
			references = Collections.unmodifiableMap(new LinkedHashMap<>(references));
			newSecrets = Collections.unmodifiableMap(new LinkedHashMap<>(newSecrets));
			keptSecrets = Collections.unmodifiableSet(new LinkedHashSet<>(keptSecrets));
			addresses = List.copyOf(addresses);
			urlFingerprints = urlFingerprints == null ? null : List.copyOf(urlFingerprints);
		}

		Accepted withAddresses(List<String> newAddresses, @Nullable List<String> newUrlFingerprints) {
			return new Accepted(publicValues, references, newSecrets, keptSecrets, newAddresses, newUrlFingerprints,
					givesEachKeptCredential);
		}

		public Map<String, String> storedTexts() {
			Map<String, String> texts = new LinkedHashMap<>(publicValues);
			texts.putAll(references);
			return texts;
		}

		/** Only the counts: a log line can show this text, and a new secret is a credential. */
		@Override
		public String toString() {
			return "Accepted[publicValues=" + publicValues.size() + ", references=" + references.size()
					+ ", newSecrets=" + newSecrets.size() + ", keptSecrets=" + keptSecrets.size() + ", addresses="
					+ addresses.size() + ", givesEachKeptCredential=" + givesEachKeptCredential + "]";
		}

	}

	record Refused(List<ValueError> errors) implements ValueChange {

		public Refused {
			errors = List.copyOf(errors);
		}

	}

}
