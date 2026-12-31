package io.opencelium.core.workflow.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import tools.jackson.core.type.TypeReference;

public record WorkflowBody(Map<String, Object> fields) {

	public static final int MAX_BYTES = 5 * 1024 * 1024;

	public static final int MAX_TEMPLATE_DELETE_KEYS = 100;

	/**
	 * The JSON parser counts a key in bytes of UTF-8 and not in characters, so each other check of a key must do the
	 * same.
	 */
	public static final int MAX_KEY_BYTES = 50_000;

	private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
	};

	public WorkflowBody {
		// Not Map.copyOf: it refuses null and loses the order of the body.
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	public static Optional<WorkflowBody> parse(byte[] body) {
		return StrictJson.read(body, OBJECT).map(WorkflowBody::new);
	}

	/** Only the number of fields: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowBody[fields=" + fields.size() + "]";
	}

}
