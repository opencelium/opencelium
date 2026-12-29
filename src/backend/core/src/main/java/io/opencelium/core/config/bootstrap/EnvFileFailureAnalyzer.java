package io.opencelium.core.config.bootstrap;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import io.opencelium.core.config.EnvFileException;

@Order(Ordered.HIGHEST_PRECEDENCE)
final class EnvFileFailureAnalyzer extends AbstractFailureAnalyzer<EnvFileException> {

	@Override
	protected FailureAnalysis analyze(Throwable rootFailure, EnvFileException cause) {
		return new FailureAnalysis(cause.getMessage(), cause.action(), cause);
	}

}
