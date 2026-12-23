package io.opencelium.core.variables.shared;

import java.util.LinkedHashSet;
import java.util.List;

import io.opencelium.core.tenant.json.StoredJson;

/**
 * The rules of the field {@code workflows} of a global variable, its workflow limit: the keys of the only workflows that
 * can use the global variable. These rules read no workflow, so a key that no workflow has can obey them.
 */
public final class WorkflowLimitRules {

	public static final int MAX_WORKFLOWS = 100;

	private WorkflowLimitRules() {
	}

	/**
	 * A list of 1 to 100 texts without half of a surrogate pair, which the database cannot keep. A workflow key that the
	 * list has 2 times counts 2 times for the limit and is 1 time in the result. A JSON {@code null} gives the default:
	 * each workflow can use the global variable.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives 1 error for a value that breaks a rule
	 * @return each workflow key 1 time, in the order of its first place in the value; {@code null} for no workflow limit
	 *         and when the value breaks a rule
	 */
	public static List<String> workflows(Object value, List<FieldError> errors) {
		if (value == null) {
			return null;
		}
		if (!(value instanceof List<?> keys) || !keys.stream().allMatch(String.class::isInstance)) {
			return refuse(errors, FieldProblem.WRONG_TYPE);
		}
		if (keys.isEmpty() || keys.size() > MAX_WORKFLOWS) {
			return refuse(errors, FieldProblem.OUTSIDE_LIMITS);
		}
		List<String> texts = keys.stream().map(String.class::cast).toList();
		if (!texts.stream().allMatch(StoredJson::keepsText)) {
			return refuse(errors, FieldProblem.WRONG_FORM);
		}
		return List.copyOf(new LinkedHashSet<>(texts));
	}

	/** @return {@code null}, the result of a value that breaks a rule */
	private static List<String> refuse(List<FieldError> errors, FieldProblem problem) {
		errors.add(new FieldError(FieldRules.WORKFLOWS, problem));
		return null;
	}

}
