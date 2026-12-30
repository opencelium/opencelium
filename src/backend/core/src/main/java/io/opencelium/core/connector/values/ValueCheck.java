package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public sealed interface ValueCheck {

	/** {@code references} has the protected items whose text is only 1 reference, which is no credential. */
	record Accepted(Map<String, String> publicValues, Map<String, String> references,
			Map<String, String> protectedValues) implements ValueCheck {

		public Accepted {
			publicValues = Collections.unmodifiableMap(new LinkedHashMap<>(publicValues));
			references = Collections.unmodifiableMap(new LinkedHashMap<>(references));
			protectedValues = Collections.unmodifiableMap(new LinkedHashMap<>(protectedValues));
		}

		public Map<String, String> storedTexts() {
			Map<String, String> texts = new LinkedHashMap<>(publicValues);
			texts.putAll(references);
			return texts;
		}

		/** Only the counts: a log line can show this text, and a protected value is a credential. */
		@Override
		public String toString() {
			return "Accepted[publicValues=" + publicValues.size() + ", references=" + references.size()
					+ ", protectedValues=" + protectedValues.size() + "]";
		}

	}

	record Refused(List<ValueError> errors) implements ValueCheck {

		public Refused {
			errors = List.copyOf(errors);
		}

	}

}
