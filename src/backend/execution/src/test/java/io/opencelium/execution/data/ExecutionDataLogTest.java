package io.opencelium.execution.data;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.SecretInRequest;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.RecordedLog;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.fixture.RequestFixture.requestWithSecretIn;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * No log line of a run holds the plaintext of a secret global variable, also when each logger writes each level. This is
 * true for the lines of OpenCelium and for the ones of the libraries, and also when the operation for the plaintext fails.
 */
class ExecutionDataLogTest {

	/**
	 * Jayway writes with SLF4J, and OpenCelium writes with Commons Logging. The first 2 checks show that the backend gets
	 * the lines of both, so the last check examines each line.
	 */
	@Test
	void theLogHasNoPlaintextWhenEachLoggerWritesEachLevel(@TempDir Path backend) throws Exception {
		String plaintext = "Credential-" + UUID.randomUUID();

		List<String> lines = RecordedLog.linesOf(SecretRun.class, plaintext, backend);

		assertAll(
				() -> assertTrue(lines.stream().anyMatch(line -> line.startsWith("TRACE com.jayway.jsonpath.")),
						"a line of a library at the level TRACE"),
				() -> assertTrue(lines.stream().anyMatch(line -> line.startsWith("WARN io.opencelium.execution.")),
						"a line of OpenCelium"),
				() -> assertFalse(String.join("\n", lines).contains(plaintext), "the plaintext in a log line"));
	}

	/** Reads the secret in each way in which a line could show it. It is public, because the test makes it by its name. */
	public static final class SecretRun implements Function<String, List<String>> {

		private static final String TOKEN = "{#global.token}";

		private static final String FILTER = "{#global.token.$[?(@.id == 4711)]}";

		private static final String WILDCARD = "{#global.token.$..*}";

		private static final String HEADER = "{#login_1.rq.header.$.Authorization}";

		/** Jayway writes a line at the level TRACE for each filter. */
		private static final String FILTER_IN_THE_RESPONSE = "{#login_1.rs.body.$.ports[?(@.id == 1)].name}";

		@Override
		public List<String> apply(String plaintext) {
			try (EvaluationThreads threads = new EvaluationThreads()) {
				readTheSecret(threads, plaintext);
				readTheSecretWhenTheOperationFails(threads, plaintext);
			}
			// Without a measure of the memory, OpenCelium writes a warning.
			try (EvaluationThreads threads = new EvaluationThreads(Executors.newSingleThreadExecutor(), () -> -1)) {
				RunFixture run = RunStartFixture.aStart("{#global.limit}", "{#global.token.$.id}")
					.withGlobalVariable("limit", 50)
					.withSecretGlobalVariable("token", () -> plaintext)
					.run(threads);
				run.ask("{#global.limit}");
				run.ask("{#global.token.$.id}");
			}
			return RecordedLog.lines();
		}

		private static void readTheSecret(EvaluationThreads threads, String plaintext) {
			RunFixture run = RunStartFixture.aStart(TOKEN, FILTER, WILDCARD, HEADER, FILTER_IN_THE_RESPONSE)
				.withSecretGlobalVariable("token", () -> plaintext)
				.run(threads)
				.nodeEnds("login_1", requestWithSecretIn("header", "{}"),
						json("{\"ports\": [{\"id\": 1, \"name\": \"eth0\"}]}"));
			assertEquals(new Value(plaintext, true), run.ask(TOKEN));
			assertEquals(new Missing(MissingReason.NO_PLACE), run.ask(FILTER));
			run.ask(WILDCARD);
			assertEquals(new SecretInRequest(), run.ask(HEADER));
			run.readsEnd("reader_1");
		}

		private static void readTheSecretWhenTheOperationFails(EvaluationThreads threads, String plaintext) {
			RunFixture run = RunStartFixture.aStart(TOKEN).withSecretGlobalVariable("token", () -> {
				throw new IllegalArgumentException(plaintext);
			}).run(threads);
			assertThrowsExactly(IllegalStateException.class, () -> run.ask(TOKEN));
		}

	}

}
