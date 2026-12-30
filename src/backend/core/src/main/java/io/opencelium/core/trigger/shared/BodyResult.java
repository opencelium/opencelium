package io.opencelium.core.trigger.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

public sealed interface BodyResult {

	record Read(Map<String, @Nullable Object> fields) implements BodyResult {

		public Read {
			// Not Map.copyOf: it refuses null, and the body can have a JSON null.
			fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
		}

		/// Without the values: a body can hold a secret, and a log line can show the text of a record.
		@Override
		public String toString() {
			return "Read[fields=" + fields.size() + "]";
		}

	}

	record Refused(BodyProblem problem) implements BodyResult {

	}

}
