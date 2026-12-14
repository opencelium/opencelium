package io.opencelium.core.invoker.rules;

import java.util.List;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Response;
import io.opencelium.core.invoker.model.CheckErrorCode;

/**
 * The rules of the responses of an operation and of an authentication step:
 * <ul>
 * <li>A status is an HTTP status code from {@code 100} to {@code 599}, a range from {@code 1XX} to {@code 5XX}, or
 * {@code default}. The check is exact: the digits are ASCII digits, the range ends with the upper-case {@code XX},
 * and a status has no white space and no leading zero.</li>
 * <li>Only a response for a success status, {@code 200} to {@code 299} or {@code 2XX}, or for {@code default} has error
 * conditions. Each error condition of another response has its own error. An error condition of a response with an
 * incorrect status gets no such error, because it is not known whether the response permits error conditions. The
 * other errors of each error condition are the task of {@link ErrorConditionRules}.</li>
 * </ul>
 */
final class ResponseRules implements RuleSet {

	private static final String STATUS = "status";

	private static final String DEFAULT = "default";

	private static final String RANGE_END = "XX";

	/** The length of a status code and of a range: 1 digit, then 2 digits or {@code XX}. */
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
		// The list is null when the response has no error condition.
		List<ErrorCondition> conditions = response.errorIfs();
		if (conditions != null && !permitsErrorConditions(status)) {
			for (ErrorCondition condition : conditions) {
				errors.add(condition, CheckErrorCode.ERROR_CONDITION_NOT_ALLOWED);
			}
		}
	}

	/** @return {@code true} for a code from 100 to 599, a range from 1XX to 5XX, and {@code default} */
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

	/**
	 * @param status a correct status
	 * @return {@code true} for {@code default} and for a success status: a code from 200 to 299 and {@code 2XX}
	 */
	private static boolean permitsErrorConditions(String status) {
		return DEFAULT.equals(status) || status.charAt(0) == '2';
	}

	private static boolean isAsciiDigit(char character) {
		return character >= '0' && character <= '9';
	}

}
