package io.opencelium.core.invoker.edit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.core.invoker.model.JsonObjectBody;

final class JsonFormMerge {

	private static final String NAME = "name";

	private static final Set<String> PATCH_PARTS = Set.of(NAME, "description", "hint", "license", "tags");

	private static final String OPERATIONS = "operations";

	private static final String ID = "id";

	private JsonFormMerge() {
	}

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

	static OperationMerge replaceOperation(Map<String, Object> jsonForm, String operationId,
			Map<String, Object> operation) {
		int index = indexOf(jsonForm, operationId);
		if (index < 0) {
			return new OperationMerge.UnknownId();
		}
		Object bodyId = operation.get(ID);
		// A body without an ID goes on: the check names the missing ID with its JSONPath.
		if (bodyId != null && !operationId.equals(bodyId)) {
			return new OperationMerge.OtherId();
		}
		List<Object> operations = new ArrayList<>((List<?>) jsonForm.get(OPERATIONS));
		operations.set(index, operation);
		Map<String, Object> merged = new LinkedHashMap<>(jsonForm);
		merged.put(OPERATIONS, operations);
		return new OperationMerge.Merged(new JsonObjectBody(merged));
	}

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
