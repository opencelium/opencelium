package io.opencelium.worker;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.execution.path.InvokerPath;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Jayway JsonPath writes each value of a filter that it reads at the level TRACE, and each path that it evaluates at
 * the level DEBUG. A filter can compare with a personal value or a credential. The configuration of the worker keeps
 * the loggers below {@code com.jayway.jsonpath} at INFO when their parent logger is at TRACE, as an operator can set it
 * to search for a fault.
 */
@SpringBootTest(properties = "logging.level.com.jayway=TRACE")
class JsonPathLogTest {

	/** The logger that gets each path that Jayway JsonPath evaluates. */
	private static final String EVALUATION_LOGGER = "com.jayway.jsonpath.internal.path.CompiledPath";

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
