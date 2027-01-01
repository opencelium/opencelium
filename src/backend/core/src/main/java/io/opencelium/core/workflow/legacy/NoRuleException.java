package io.opencelium.core.workflow.legacy;

final class NoRuleException extends RuntimeException {

	NoRuleException() {
		super(null, null, false, false);
	}

}
