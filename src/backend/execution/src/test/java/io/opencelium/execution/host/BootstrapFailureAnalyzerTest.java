package io.opencelium.execution.host;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.boot.diagnostics.FailureAnalysis;

import static org.assertj.core.api.Assertions.assertThat;

class BootstrapFailureAnalyzerTest {

	@Test
	void descriptionEndsWithThePropertyName() {
		var failure = new BeanCreationException("openCeliumProperties",
				new BootstrapPropertyException("opencelium.deployment-mode", "'hybrid' is not a deployment mode."));

		FailureAnalysis analysis = new BootstrapFailureAnalyzer().analyze(failure);

		assertThat(analysis.getDescription()).startsWith("'hybrid' is not a deployment mode.")
				.endsWith("Property: opencelium.deployment-mode");
		assertThat(analysis.getAction()).contains("application.yml").contains("OPENCELIUM_DEPLOYMENTMODE");
	}

	@Test
	void exceptionSpecificActionReplacesTheDefault() {
		var failure = new BootstrapPropertyException("spring.mongodb.username", "conflict", "Remove it.", null);

		assertThat(new BootstrapFailureAnalyzer().analyze(failure).getAction()).isEqualTo("Remove it.");
	}

	@Test
	void environmentVariableFollowsSpringRelaxedBinding() {
		assertThat(BootstrapFailureAnalyzer.environmentVariable("spring.mongodb.uri")).isEqualTo("SPRING_MONGODB_URI");
		assertThat(BootstrapFailureAnalyzer.environmentVariable("opencelium.master-key-file"))
				.isEqualTo("OPENCELIUM_MASTERKEYFILE");
	}

}
