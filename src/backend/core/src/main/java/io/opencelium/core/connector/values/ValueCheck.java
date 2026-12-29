package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public sealed interface ValueCheck {

	record Accepted(Map<String, String> publicValues, Map<String, String> protectedValues) implements ValueCheck {

		public Accepted {
			publicValues = Collections.unmodifiableMap(new LinkedHashMap<>(publicValues));
			protectedValues = Collections.unmodifiableMap(new LinkedHashMap<>(protectedValues));
		}

		/** Only the counts: a log line can show this text, and a protected value is a credential. */
		@Override
		public String toString() {
			return "Accepted[publicValues=" + publicValues.size() + ", protectedValues=" + protectedValues.size() + "]";
		}

	}

	record Refused(List<ValueError> errors) implements ValueCheck {

		public Refused {
			errors = List.copyOf(errors);
		}

	}

}
