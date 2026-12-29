package io.opencelium.core.invoker.rules;

import java.util.List;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Response;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.InvokerPath;

final class ErrorConditionRules implements RuleSet {

	private static final String PATH = "path";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			for (Response response : operation.responses()) {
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
