package io.opencelium.core.variables.shared;

import java.util.LinkedHashSet;
import java.util.List;

import io.opencelium.core.tenant.json.StoredJson;

public final class WorkflowLimitRules {

	public static final int MAX_WORKFLOWS = 100;

	private WorkflowLimitRules() {
	}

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

	private static List<String> refuse(List<FieldError> errors, FieldProblem problem) {
		errors.add(new FieldError(FieldRules.WORKFLOWS, problem));
		return null;
	}

}
