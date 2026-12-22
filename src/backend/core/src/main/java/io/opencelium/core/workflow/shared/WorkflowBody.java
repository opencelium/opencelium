package io.opencelium.core.workflow.shared;

import java.util.Map;
import java.util.Optional;

/**
 * The JSON body of a workflow, each field as the JSON form gives it: a {@link String} for a JSON text, a
 * {@link Number} with each digit of a JSON number, a {@link Boolean}, {@code null}, a {@link Map} in the order of the
 * body for a JSON object and a {@link java.util.List} for a JSON array. Nothing in it is examined yet: the body can
 * break each rule of a workflow.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
public record WorkflowBody(Map<String, Object> fields) {

	/**
	 * Reads a body strictly: a key that occurs 2 times in 1 JSON object refuses the full body, at each depth, because
	 * a reader that keeps only the last value loses a node without a message.
	 *
	 * @param body the bytes of the body of a request
	 * @return the body; nothing when the bytes are not exactly 1 JSON object, or when an object in it repeats a key
	 */
	public static Optional<WorkflowBody> parse(byte[] body) {
		throw new UnsupportedOperationException("The reader of the body of a workflow is not implemented yet.");
	}

}
