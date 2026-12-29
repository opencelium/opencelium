package io.opencelium.core.trigger.schedule;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

sealed interface BodyResult {

	record Read(Map<String, @Nullable Object> fields) implements BodyResult {

		public Read {
			// Not Map.copyOf: it refuses null, and the body can have a JSON null.
			fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
		}

	}

	record Refused(ScheduleError error) implements BodyResult {

	}

}
