package io.opencelium.core.config.bootstrap;

import java.util.Locale;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import io.opencelium.core.config.BootstrapPropertyException;

@Order(Ordered.HIGHEST_PRECEDENCE)
final class BootstrapFailureAnalyzer extends AbstractFailureAnalyzer<BootstrapPropertyException> {

	@Override
	protected FailureAnalysis analyze(Throwable rootFailure, BootstrapPropertyException cause) {
		String property = cause.propertyName();
		String description = cause.getMessage() + "\n\n  Property: " + property;
		String action = cause.action().orElseGet(() -> "Set " + property
				+ " in application.yml, or the environment variable " + environmentVariable(property) + ", then start again.");
		return new FailureAnalysis(description, action, cause);
	}

	static String environmentVariable(String property) {
		return property.replace("-", "").replace('.', '_').toUpperCase(Locale.ROOT);
	}

}
