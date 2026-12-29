package io.opencelium.core.invoker.rules;

import java.util.List;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Response;
import io.opencelium.core.invoker.model.CheckErrorCode;

final class ResponseRules implements RuleSet {

	private static final String STATUS = "status";

	private static final String DEFAULT = "default";

	private static final String RANGE_END = "XX";

	private static final int CODE_LENGTH = 3;

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			for (Response response : operation.responses()) {
				examine(response, errors);
			}
		}
	}

	private static void examine(Response response, RuleErrors errors) {
		String status = response.status();
		if (!isStatus(status)) {
			errors.add(response, STATUS, CheckErrorCode.INVALID_STATUS);
			return;
		}
		List<ErrorCondition> conditions = response.errorIfs();
		if (conditions != null && !permitsErrorConditions(status)) {
			for (ErrorCondition condition : conditions) {
				errors.add(condition, CheckErrorCode.ERROR_CONDITION_NOT_ALLOWED);
			}
		}
	}

	private static boolean isStatus(String status) {
		if (DEFAULT.equals(status)) {
			return true;
		}
		if (status.length() != CODE_LENGTH || status.charAt(0) < '1' || status.charAt(0) > '5') {
			return false;
		}
		return isAsciiDigit(status.charAt(1)) && isAsciiDigit(status.charAt(2))
				|| status.regionMatches(1, RANGE_END, 0, RANGE_END.length());
	}

	private static boolean permitsErrorConditions(String status) {
		return DEFAULT.equals(status) || status.charAt(0) == '2';
	}

	private static boolean isAsciiDigit(char character) {
		return character >= '0' && character <= '9';
	}

}
