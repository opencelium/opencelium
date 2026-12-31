package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.regex.Pattern;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.core.invoker.model.CheckErrorCode;

final class RefusalRules implements RuleSet {

	private static final String STATUS = "status";

	private static final String CONTAINS = "contains";

	private static final Pattern STATUS_CODE = Pattern.compile("[245][0-9]{2}");

	private static final int MAX_CHARACTERS = 200;

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		List<RefusalRule> rules = invoker.tooManyRequests();
		for (RefusalRule rule : rules == null ? List.<RefusalRule>of() : rules) {
			examine(rule, errors);
		}
	}

	private static void examine(RefusalRule rule, RuleErrors errors) {
		if (!STATUS_CODE.matcher(rule.status()).matches()) {
			errors.add(rule, STATUS, CheckErrorCode.INVALID_REFUSAL_RULE);
		}
		// Without a text, each correct response is a refusal.
		else if (rule.contains() == null && rule.status().charAt(0) == '2') {
			errors.add(rule, CheckErrorCode.INVALID_REFUSAL_RULE);
		}
		if (rule.contains() != null && !hasPermittedLength(rule.contains())) {
			errors.add(rule, CONTAINS, CheckErrorCode.INVALID_REFUSAL_RULE);
		}
	}

	private static boolean hasPermittedLength(String text) {
		int length = text.codePointCount(0, text.length());
		return length >= 1 && length <= MAX_CHARACTERS;
	}

}
