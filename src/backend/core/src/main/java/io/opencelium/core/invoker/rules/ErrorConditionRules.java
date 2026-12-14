package io.opencelium.core.invoker.rules;

import java.util.List;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Response;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.InvokerPath;

/**
 * The rules of the error conditions of a response of an operation or of an authentication step, of each response
 * whatever its status:
 * <ul>
 * <li>An error condition has exactly 1 of {@code exists}, {@code equals} and {@code contains}. {@code exists} and
 * {@code equals} need a path; {@code contains} has a path or none, and then it reads the full body. A condition that
 * breaks one of these rules has 1 error, at the condition as a whole.</li>
 * <li>A path that the condition gives, also an empty one, is a path of the dialect of {@link InvokerPath}. A path
 * outside the dialect has its own error, at the attribute {@code path}, in addition to the error of the condition.</li>
 * </ul>
 * Whether the response permits error conditions is the rule of {@link ResponseRules}.
 */
final class ErrorConditionRules implements RuleSet {

	private static final String PATH = "path";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			for (Response response : operation.responses()) {
				// The list is null when the response has no error condition.
				List<ErrorCondition> conditions = response.errorIfs();
				for (ErrorCondition condition : conditions == null ? List.<ErrorCondition>of() : conditions) {
					examine(condition, errors);
				}
			}
		}
	}

	private static void examine(ErrorCondition condition, RuleErrors errors) {
		if (!hasOneOperatorAndItsPath(condition)) {
			errors.add(condition, CheckErrorCode.INVALID_ERROR_CONDITION);
		}
		if (condition.path() != null && !isPathOfTheDialect(condition.path())) {
			errors.add(condition, PATH, CheckErrorCode.INVALID_PATH);
		}
	}

	/** @return {@code true} when the condition has 1 operator, and a path when the operator is not {@code contains} */
	private static boolean hasOneOperatorAndItsPath(ErrorCondition condition) {
		boolean exists = condition.exists() != null;
		boolean equals = condition.equals() != null;
		boolean contains = condition.contains() != null;
		int operators = (exists ? 1 : 0) + (equals ? 1 : 0) + (contains ? 1 : 0);
		return operators == 1 && (contains || condition.path() != null);
	}

	private static boolean isPathOfTheDialect(String path) {
		try {
			InvokerPath.parse(path);
			return true;
		}
		catch (IllegalArgumentException outsideTheDialect) {
			return false;
		}
	}

}
