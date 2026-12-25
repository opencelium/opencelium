package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.AbstractList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * An operator can set the root logger to TRACE. A make then examines a script with a syntax error, a script that closes its
 * function and a script that is too deep for the script engine. The exceptions of the library of the script engine hold the
 * full code, and the message of an error in the response can hold a word of it. No log line and no output of the process
 * holds a part of the code. When the script engine itself fails, its log line has only the classes of the failure.
 * <p>
 * The tests set only the root logger, so each logger with a level in the configuration of core keeps it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ScriptLogTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScriptLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	ScriptEngine scriptEngine;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private final LogLevel configuredLevel = logging.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)
		.getEffectiveLevel();

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, configuredLevel);
	}

	@Test
	void makeShowsNoPartOfTheCodeInTheLogWhenTheRootLoggerIsAtTrace(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE);

		MvcTestResult syntaxError = make(owner, "const a = 'MARKER';\nif MARKER { }".replace("MARKER", marker));
		MvcTestResult closed = make(owner, "}\nMARKER();\nfunction b() {".replace("MARKER", marker));
		MvcTestResult tooDeep = make(owner,
				"const a = 'MARKER';\nreturn ".replace("MARKER", marker) + "[".repeat(24_000) + "]".repeat(24_000) + ";");

		assertRefused(syntaxError, "script-syntax");
		assertThat(syntaxError).bodyText().as("the message with the word of the code").contains(marker);
		assertRefused(closed, "script-syntax");
		assertRefused(tooDeep, "script-outside-limits");
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		assertThat(output.getAll()).as("the log").doesNotContain(marker)
			.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(marker))
			.doesNotContain(Bytes.asDecimalNumbers(marker));
	}

	/** The list of the inputs fails in place of QuickJS, because no code is known that makes QuickJS itself fail. */
	@Test
	void checkLogsOnlyTheClassesOfTheFailureWhenTheScriptEngineFails(CapturedOutput output) {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		List<InputName> failing = new AbstractList<>() {

			@Override
			public InputName get(int index) {
				throw new UnsupportedOperationException(marker, new ArithmeticException(marker));
			}

			@Override
			public int size() {
				return 1;
			}

		};
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE);

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(
				() -> scriptEngine.check("return '" + marker + "';", failing, new WaitBudget(Duration.ofSeconds(10))));

		assertThat(output.getAll().lines()).as("the log line of the failure")
			.filteredOn(line -> line.contains(" ERROR "))
			.singleElement()
			.asString()
			.contains("java.lang.UnsupportedOperationException", "java.lang.ArithmeticException");
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	private MvcTestResult make(LoggedInUser owner, String code) {
		return WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture
			.withNode("script_1", "{ \"type\": \"script\", \"code\": " + JSON.writeValueAsString(code) + " }")
			.toString());
	}

	private static void assertRefused(MvcTestResult make, String code) {
		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat((List<?>) WorkflowRequests.fieldsOf(make).get("errors")).as("the errors").singleElement()
			.satisfies(error -> assertThat(((Map<?, ?>) error).get("code")).isEqualTo(code));
	}

}
