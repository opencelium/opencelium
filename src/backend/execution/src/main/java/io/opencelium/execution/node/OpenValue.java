package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;

/** No text form shows a text of the node, because it can be a credential. */
sealed interface OpenValue {

	JsonPlace place();

	List<WorkflowReference> references();

	SecretUse secretUse();

	boolean canBeNull();

	static boolean isIn(Object value) {
		for (Object leaf : JsonLeaves.of(value)) {
			if (leaf instanceof OpenValue) {
				return true;
			}
		}
		return false;
	}

	static List<OpenValue> allIn(Object value) {
		List<OpenValue> found = new ArrayList<>();
		for (Object leaf : JsonLeaves.of(value)) {
			if (leaf instanceof OpenValue open) {
				found.add(open);
			}
		}
		return found;
	}

	record OfReference(Reference reference, SecretUse secretUse, JsonPlace place) implements OpenValue {

		@Override
		public List<WorkflowReference> references() {
			return List.of(reference.reference());
		}

		@Override
		public boolean canBeNull() {
			return reference.reference().optional();
		}

	}

	record OfExpression(PreparedExpression expression, SecretUse secretUse, JsonPlace place) implements OpenValue {

		@Override
		public List<WorkflowReference> references() {
			return expression.references();
		}

		@Override
		public boolean canBeNull() {
			return true;
		}

	}

	record OfScript(String code, Map<String, Object> inputs, JsonPlace place) implements OpenValue {

		@Override
		public List<WorkflowReference> references() {
			return OpenValue.allIn(inputs).stream().flatMap(input -> input.references().stream()).toList();
		}

		@Override
		public SecretUse secretUse() {
			// Not the secrets of the inputs: each open value in them has its own use of a secret.
			return new SecretUse.None();
		}

		@Override
		public boolean canBeNull() {
			return true;
		}

		@Override
		public String toString() {
			return "OfScript[]";
		}

	}

	record OfText(List<Part> parts, SecretUse secretUse, JsonPlace place) implements OpenValue {

		@Override
		public List<WorkflowReference> references() {
			return parts.stream()
				.filter(Reference.class::isInstance)
				.map(part -> ((Reference) part).reference())
				.toList();
		}

		@Override
		public boolean canBeNull() {
			return false;
		}

		List<String> textsOfTheNode() {
			return parts.stream().filter(Text.class::isInstance).map(part -> ((Text) part).text()).toList();
		}

		@Override
		public String toString() {
			return "OfText[parts=" + parts.size() + "]";
		}

	}

	sealed interface Part {

	}

	record Text(String text) implements Part {

		@Override
		public String toString() {
			return "Text[length=" + text.length() + "]";
		}

	}

	record Reference(WorkflowReference reference, PreparedExpression expression) implements Part {

		Reference(WorkflowReference reference) {
			this(reference, PreparedExpression.ofReference(reference));
		}

	}

}
