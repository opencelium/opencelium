package io.opencelium.core.invoker.edit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.core.invoker.model.JsonObjectBody;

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

	private static final String NAME = "name";

	/** The parts that a {@code PATCH} body can name. */
	private static final Set<String> PATCH_PARTS = Set.of(NAME, "description", "hint", "license", "tags");

	private static final String OPERATIONS = "operations";

	private static final String ID = "id";

	private JsonFormMerge() {
	}

	/**
	 * @param jsonForm the fields of the JSON object of the stored invoker
	 * @param body     the fields of the JSON object of the {@code PATCH} body
	 * @return the JSON form with the parts of the body, as a JSON object body whose text hides each value; nothing when
	 *         the body has another field than the 5 parts, or {@code null} for the name, which an invoker must have
	 */
	static Optional<JsonObjectBody> patch(Map<String, Object> jsonForm, Map<String, Object> body) {
		if (!PATCH_PARTS.containsAll(body.keySet()) || (body.containsKey(NAME) && body.get(NAME) == null)) {
			return Optional.empty();
		}
		Map<String, Object> merged = new LinkedHashMap<>(jsonForm);
		body.forEach((part, value) -> {
			if (value == null) {
				merged.remove(part);
			}
			else {
				merged.put(part, value);
			}
		});
		return Optional.of(new JsonObjectBody(merged));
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
		int index = indexOf(jsonForm, operationId);
		if (index < 0) {
			return new OperationMerge.UnknownId();
		}
		Object bodyId = operation.get(ID);
		if (bodyId != null && !operationId.equals(bodyId)) {
			return new OperationMerge.OtherId();
		}
		List<Object> operations = new ArrayList<>((List<?>) jsonForm.get(OPERATIONS));
		operations.set(index, operation);
		Map<String, Object> merged = new LinkedHashMap<>(jsonForm);
		merged.put(OPERATIONS, operations);
		return new OperationMerge.Merged(new JsonObjectBody(merged));
	}

	/** @return the index of the operation with the operation ID in the array {@code operations}; -1 when none has it */
	private static int indexOf(Map<String, Object> jsonForm, String operationId) {
		if (!(jsonForm.get(OPERATIONS) instanceof List<?> operations)) {
			return -1;
		}
		for (int index = 0; index < operations.size(); index++) {
			if (operations.get(index) instanceof Map<?, ?> operation && operationId.equals(operation.get(ID))) {
				return index;
			}
		}
		return -1;
	}

}
