package io.opencelium.core.connector.variables;

import io.opencelium.core.connector.values.ValueProblem;

enum ProtectionRule {

	TLS_CERTIFICATE_CHECK(ValueProblem.NO_TLS_CERTIFICATE_CHECK),

	HTTPS_BEHIND_AN_OWN_PROXY(ValueProblem.HTTP_BEHIND_OWN_PROXY),

	ADDRESS_OF_THE_SECRET(ValueProblem.ADDRESS_NOT_OF_SECRET);

	private final ValueProblem problem;

	ProtectionRule(ValueProblem problem) {
		this.problem = problem;
	}

	ValueProblem problem() {
		return problem;
	}

}
