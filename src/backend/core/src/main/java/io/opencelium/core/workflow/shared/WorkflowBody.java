package io.opencelium.core.workflow.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import tools.jackson.core.type.TypeReference;

/**
 * The JSON body of a workflow, each field as the JSON form gives it: a {@link String} for a JSON text, a
 * {@link Number} with each digit of a JSON number, a {@link Boolean}, {@code null}, a {@link Map} in the order of the
 * body for a JSON object and a {@link java.util.List} for a JSON array. Nothing in it is examined yet: the body can
 * break each rule of a workflow. Its text shows no field, because a value can be a credential.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
public record WorkflowBody(Map<String, Object> fields) {

	/** The largest body of a workflow in bytes: 5 MB. */
	public static final int MAX_BYTES = 5 * 1024 * 1024;

	/** The longest key of a JSON object in a body, in bytes of UTF-8. The JSON reader refuses a longer one. */
	public static final int MAX_KEY_BYTES = 50_000;

	private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
	};

	/** The record keeps a copy of the fields that nobody can change, with their order and their {@code null} values. */
	public WorkflowBody {
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/**
	 * Reads a body strictly: {@link StrictJson} refuses a body with a key that occurs 2 times in 1 JSON object, and a body
	 * above a limit of the JSON parser, for example a key of more than {@value #MAX_KEY_BYTES} bytes.
	 *
	 * @param body the bytes of the body of a request
	 * @return the body; nothing when the bytes are not exactly 1 JSON object, or when an object in it repeats a key
	 */
	public static Optional<WorkflowBody> parse(byte[] body) {
		return StrictJson.read(body, OBJECT).map(WorkflowBody::new);
	}

	/** Only the number of fields: no name and no value. */
	@Override
	public String toString() {
		return "WorkflowBody[fields=" + fields.size() + "]";
	}

}
