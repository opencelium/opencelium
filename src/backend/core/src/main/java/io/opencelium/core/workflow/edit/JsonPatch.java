package io.opencelium.core.workflow.edit;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import io.opencelium.core.workflow.shared.WorkflowBody;

/**
 * Applies a JSON Patch (RFC 6902) to a workflow in memory. A patch has the operations {@code add}, {@code remove},
 * {@code replace}, {@code move} and {@code test}, on the name, the description, the settings and the draft of the
 * workflow.
 */
final class JsonPatch {

	/** The largest number of operations of a patch. */
	static final int MAX_OPERATIONS = 1_000;

	/** The fields of a workflow that a patch can change. The first step of each path is one of them. */
	private static final Set<String> PATCHABLE_FIELDS = Set.of("name", "description", "settings", "draft");

	private static final String OP = "op";

	private static final String PATH = "path";

	private static final String FROM = "from";

	private static final String VALUE = "value";

	private JsonPatch() {
	}

	/**
	 * Applies each operation of a patch in the order of the patch, or none. The examination of the form of the full patch
	 * comes first: the number of its operations, and then each operation. Only a patch without an incorrect operation is
	 * applied.
	 *
	 * @param operations the elements of the patch as the JSON reader of a workflow gives them, not examined yet
	 * @param workflow   the workflow before the patch; it does not change
	 * @return the workflow after the patch; for a patch with an incorrect operation, the first incorrect one, or else the
	 *         first operation that fails
	 */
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

	/**
	 * Reads the form of 1 operation, without the workflow. A field that the operation does not have is ignored, as RFC
	 * 6902 says.
	 *
	 * @return the operation; nothing when its form is incorrect for each workflow
	 */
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

	/** @return the operation with the field {@code value}, which can be {@code null}; nothing without this field */
	private static Optional<Operation> withValue(Map<?, ?> fields, Function<Object, Operation> operation) {
		return fields.containsKey(VALUE) ? Optional.of(operation.apply(fields.get(VALUE))) : Optional.empty();
	}

	/** @return the pointer of the field; nothing when the field holds no pointer to a part that a patch can change */
	private static Optional<JsonPointer> pointerAt(String field, Map<?, ?> fields) {
		return fields.get(field) instanceof String text ? JsonPointer.parse(text).filter(JsonPatch::isPermitted)
				: Optional.empty();
	}

	private static boolean isPermitted(JsonPointer pointer) {
		return !pointer.steps().isEmpty() && PATCHABLE_FIELDS.contains(pointer.steps().getFirst())
				&& pointer.steps().stream().allMatch(JsonPatch::isReadableKey);
	}

	/**
	 * An {@code add} and a {@code move} make the last step a key of the workflow. The JSON reader of a workflow refuses a
	 * longer key, so a replace of the full workflow could not send the workflow again.
	 */
	private static boolean isReadableKey(String step) {
		return step.getBytes(StandardCharsets.UTF_8).length <= WorkflowBody.MAX_KEY_BYTES;
	}

	/** 1 operation with a correct form. */
	@FunctionalInterface
	private interface Operation {

		/** @return {@code false} when the operation does not agree with the workflow */
		boolean applyTo(PatchedTree workflow);

	}

}
