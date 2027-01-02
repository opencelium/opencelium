package io.opencelium.worker;

import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.worker.testsupport.WithoutABroker;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Jayway JsonPath writes each value of a filter that it reads at the level TRACE, and each path that it evaluates at
 * the level DEBUG. A filter can compare with a personal value or a credential. The configuration of the worker keeps
 * the loggers below {@code com.jayway.jsonpath} at INFO when their parent logger is at TRACE, as an operator can set it
 * to search for a fault.
 */
@SpringBootTest(properties = "logging.level.com.jayway=TRACE")
@WithoutABroker
class JsonPathLogTest {

	/** The logger that gets each path that Jayway JsonPath evaluates. */
	private static final String EVALUATION_LOGGER = "com.jayway.jsonpath.internal.path.CompiledPath";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add(DataDirectory.PROPERTY, () -> dataDir.toString());
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void parseShowsNoValueOfAFilterInTheLogWhenTheParentLoggerOfJsonPathIsAtTrace(CapturedOutput output) {
		String filterValue = "Value-" + UUID.randomUUID();

		InvokerPath path = InvokerPath.parse("body.$.users[?(@.email == '" + filterValue + "')].id");

		assertThat(path.isDefinite()).as("a path with a filter names 1 place").isFalse();
		assertThat(output.getAll()).doesNotContain(filterValue);
	}

	@Test
	void configurationKeepsTheLoggerOfTheEvaluationAtInfoWhenTheParentLoggerOfJsonPathIsAtTrace() {
		LoggerFactory.getLogger(EVALUATION_LOGGER);
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

		assertThat(logging.getLoggerConfiguration(EVALUATION_LOGGER).getEffectiveLevel()).isEqualTo(LogLevel.INFO);
	}

}
