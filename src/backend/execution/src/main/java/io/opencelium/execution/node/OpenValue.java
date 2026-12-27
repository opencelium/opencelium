package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * A value of a node that only a run can give. The preparation puts it in place of the JSON value of the workflow, so
 * each reference, each expression and each script is read 1 time for the run. {@link RunFill} gives its value for 1
 * execution. No text form shows a text of the node, because it can be a credential.
 */
sealed interface OpenValue {

	/** @return the place of the value in the node */
	JsonPlace place();

	/** @return each reference of the value, in the order of its text; for a script, the ones of its inputs */
	List<WorkflowReference> references();

	/** @return what the value does with the secret global variables of the run */
	SecretUse secretUse();

	/** @return {@code true} when a field that accepts {@code null} can get it from this value */
	boolean canBeNull();

	/** @return {@code true} when the value of a field is open or has an open value at any depth */
	static boolean isIn(Object value) {
		for (Object leaf : JsonLeaves.of(value)) {
			if (leaf instanceof OpenValue) {
				return true;
			}
		}
		return false;
	}

	/** @return each open value at any depth of the value of a field, in the order of the JSON text */
	static List<OpenValue> allIn(Object value) {
		List<OpenValue> found = new ArrayList<>();
		for (Object leaf : JsonLeaves.of(value)) {
			if (leaf instanceof OpenValue open) {
				found.add(open);
			}
		}
		return found;
	}

	/** A text that is only 1 reference. The field gets the value with its JSON type. */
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

	/** An object that is an expression. The field gets the result with its JSON type. */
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

	/**
	 * An object that is a script. The field gets the result with its JSON type.
	 *
	 * @param code   the code as the workflow holds it
	 * @param inputs the value of each input by its name, with an open value for each value of the run
	 */
	record OfScript(String code, Map<String, Object> inputs, JsonPlace place) implements OpenValue {

		@Override
		public List<WorkflowReference> references() {
			return OpenValue.allIn(inputs).stream().flatMap(input -> input.references().stream()).toList();
		}

		/** The script itself reads no global variable, and each open value of the inputs has its own use of a secret. */
		@Override
		public SecretUse secretUse() {
			return new SecretUse.None();
		}

		@Override
		public boolean canBeNull() {
			return true;
		}

		/** Without the code and the inputs, because they can hold data of an OpenCelium user. */
		@Override
		public String toString() {
			return "OfScript[]";
		}

	}

	/**
	 * A text with 1 or more references and with other characters.
	 *
	 * @param parts the parts of the text in their order
	 */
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

		/** @return each text of the node between the references. A placeholder of an item can be in it. */
		List<String> textsOfTheNode() {
			return parts.stream().filter(Text.class::isInstance).map(part -> ((Text) part).text()).toList();
		}

		@Override
		public String toString() {
			return "OfText[parts=" + parts.size() + "]";
		}

	}

	/** 1 part of a text of the node. */
	sealed interface Part {

	}

	/** @param text the characters between the references */
	record Text(String text) implements Part {

		@Override
		public String toString() {
			return "Text[length=" + text.length() + "]";
		}

	}

	/** @param expression the expression that is only the reference, because a calculation gives the text of its value */
	record Reference(WorkflowReference reference, PreparedExpression expression) implements Part {

		Reference(WorkflowReference reference) {
			this(reference, PreparedExpression.ofReference(reference));
		}

	}

}
