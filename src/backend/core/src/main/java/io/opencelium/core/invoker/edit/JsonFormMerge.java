package io.opencelium.core.invoker.edit;

import java.util.Map;
import java.util.Optional;

/**
 * The merge of the body of a change of a part of an invoker into the JSON form of the stored invoker. The result is the
 * JSON form of the full invoker, which then gets the same check as an upload. The merge judges no value of the body;
 * the check does.
 * <ul>
 * <li>A change of 1 operation puts its body, the JSON form of 1 operation, at the place of the operation with the
 * operation ID of the path, in the array {@code operations}. The other operations, the config items, the
 * authentication and each other part stay as they are.</li>
 * <li>A {@code PATCH} body is a JSON merge patch of these parts only: {@code name}, {@code description},
 * {@code hint}, {@code license} and {@code tags}. A part with a value replaces the part, the tags of the body replace
 * all the tags, and {@code null} removes the part. A part that the body does not name stays as it is.</li>
 * </ul>
 */
final class JsonFormMerge {

	private JsonFormMerge() {
	}

	/**
	 * @param jsonForm the fields of the JSON object of the stored invoker
	 * @param body     the fields of the JSON object of the {@code PATCH} body
	 * @return the JSON form with the parts of the body, as a change body whose text hides each value; nothing when the
	 *         body has another field than the 5 parts, or {@code null} for the name, which an invoker must have
	 */
	static Optional<ChangeBody> patch(Map<String, Object> jsonForm, Map<String, Object> body) {
		throw new UnsupportedOperationException("The merge of a PATCH body is not implemented yet.");
	}

	/**
	 * A body without the field {@code id}, or with {@code null} for it, gives no other operation ID: the merged JSON
	 * form has the operation without an ID, and the check gives the error at its JSONPath.
	 *
	 * @param jsonForm    the fields of the JSON object of the stored invoker
	 * @param operationId the operation ID of the path
	 * @param operation   the fields of the JSON object of the body, the JSON form of 1 operation
	 * @return the JSON form with the body as the operation, or the reason why the body cannot replace an operation
	 */
	static OperationMerge replaceOperation(Map<String, Object> jsonForm, String operationId,
			Map<String, Object> operation) {
		throw new UnsupportedOperationException("The merge of 1 operation is not implemented yet.");
	}

}
