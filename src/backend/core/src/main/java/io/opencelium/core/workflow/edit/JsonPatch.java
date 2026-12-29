package io.opencelium.core.workflow.edit;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import io.opencelium.core.workflow.shared.WorkflowBody;

final class JsonPatch {

	static final int MAX_OPERATIONS = 1_000;

	private static final Set<String> PATCHABLE_FIELDS = Set.of("name", "description", "settings", "draft");

	private static final String OP = "op";

	private static final String PATH = "path";

	private static final String FROM = "from";

	private static final String VALUE = "value";

	private JsonPatch() {
	}

	static PatchResult apply(List<?> operations, WorkflowBody workflow) {
		if (operations.size() > MAX_OPERATIONS) {
			return new PatchResult.Invalid(MAX_OPERATIONS);
		}
		List<Operation> correct = new ArrayList<>();
		for (Object json : operations) {
			Optional<Operation> operation = read(json);
			if (operation.isEmpty()) {
				return new PatchResult.Invalid(correct.size());
			}
			correct.add(operation.get());
		}
		PatchedTree tree = new PatchedTree(workflow.fields());
		for (int i = 0; i < correct.size(); i++) {
			if (!correct.get(i).applyTo(tree)) {
				return new PatchResult.Failed(i);
			}
		}
		return new PatchResult.Patched(new WorkflowBody(tree.fields()));
	}

	private static Optional<Operation> read(Object json) {
		if (!(json instanceof Map<?, ?> fields) || !(fields.get(OP) instanceof String op)) {
			return Optional.empty();
		}
		return pointerAt(PATH, fields).flatMap(path -> switch (op) {
			case "add" -> withValue(fields, value -> tree -> tree.add(path, value));
			case "remove" -> Optional.of(tree -> tree.remove(path));
			case "replace" -> withValue(fields, value -> tree -> tree.replace(path, value));
			case "move" -> pointerAt(FROM, fields).filter(from -> !path.isBelow(from))
				.map(from -> tree -> tree.move(from, path));
			case "test" -> withValue(fields, value -> tree -> tree.hasValue(path, value));
			default -> Optional.empty();
		});
	}

	private static Optional<Operation> withValue(Map<?, ?> fields, Function<Object, Operation> operation) {
		// Not a check for null: a JSON null is a correct value.
		return fields.containsKey(VALUE) ? Optional.of(operation.apply(fields.get(VALUE))) : Optional.empty();
	}

	private static Optional<JsonPointer> pointerAt(String field, Map<?, ?> fields) {
		return fields.get(field) instanceof String text ? JsonPointer.parse(text).filter(JsonPatch::isPermitted)
				: Optional.empty();
	}

	private static boolean isPermitted(JsonPointer pointer) {
		return !pointer.steps().isEmpty() && PATCHABLE_FIELDS.contains(pointer.steps().getFirst())
				&& pointer.steps().stream().allMatch(JsonPatch::isReadableKey);
	}

	/**
	 * An {@code add} and a {@code move} can make a new key. The JSON reader of a workflow refuses a longer one, so a
	 * client could not send the full workflow again.
	 */
	private static boolean isReadableKey(String step) {
		return step.getBytes(StandardCharsets.UTF_8).length <= WorkflowBody.MAX_KEY_BYTES;
	}

	@FunctionalInterface
	private interface Operation {

		boolean applyTo(PatchedTree workflow);

	}

}
