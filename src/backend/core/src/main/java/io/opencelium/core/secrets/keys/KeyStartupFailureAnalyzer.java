package io.opencelium.core.secrets.keys;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

@Order(Ordered.HIGHEST_PRECEDENCE)
final class KeyStartupFailureAnalyzer extends AbstractFailureAnalyzer<KeyStartupException> {

	@Override
	protected FailureAnalysis analyze(Throwable rootFailure, KeyStartupException cause) {
		return new FailureAnalysis(cause.getMessage(), cause.action(), cause);
	}

}
