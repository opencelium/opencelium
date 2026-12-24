package io.opencelium.execution.data;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.ILoggerFactory;
import org.slf4j.IMarkerFactory;
import org.slf4j.Marker;
import org.slf4j.event.Level;
import org.slf4j.helpers.BasicMarkerFactory;
import org.slf4j.helpers.LegacyAbstractLogger;
import org.slf4j.helpers.MessageFormatter;
import org.slf4j.helpers.NOPMDCAdapter;
import org.slf4j.spi.MDCAdapter;
import org.slf4j.spi.SLF4JServiceProvider;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.SecretInRequest;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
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
 * <p>
 * This module has no log backend, so its loggers write nothing in the other tests, and a logger keeps the backend that it
 * finds first. So the run of this test has a class loader of its own, in which each class starts again and finds
 * {@link RecordedLog}. No other test gets this backend.
 */
class ExecutionDataLogTest {

	/**
	 * Jayway writes with SLF4J, and OpenCelium writes with Commons Logging. The first 2 checks show that the backend gets
	 * the lines of both, so the last check examines each line.
	 */
	@Test
	void theLogHasNoPlaintextWhenEachLoggerWritesEachLevel(@TempDir Path backend) throws Exception {
		String plaintext = "Credential-" + UUID.randomUUID();

		List<String> lines = linesOf(SecretRun.class, plaintext, backend);

		assertAll(
				() -> assertTrue(lines.stream().anyMatch(line -> line.startsWith("TRACE com.jayway.jsonpath.")),
						"a line of a library at the level TRACE"),
				() -> assertTrue(lines.stream().anyMatch(line -> line.startsWith("WARN io.opencelium.execution.")),
						"a line of OpenCelium"),
				() -> assertFalse(String.join("\n", lines).contains(plaintext), "the plaintext in a log line"));
	}

	/**
	 * @param run     the class of the run; it gets the plaintext and gives the log lines
	 * @param backend an empty directory, for the file that names the backend
	 */
	@SuppressWarnings("unchecked")
	private static List<String> linesOf(Class<? extends Function<String, List<String>>> run, String plaintext,
			Path backend) throws Exception {
		Path services = Files.createDirectories(backend.resolve("META-INF/services"));
		Files.writeString(services.resolve(SLF4JServiceProvider.class.getName()), RecordedLog.class.getName());
		List<URL> classPath = new ArrayList<>(List.of(backend.toUri().toURL()));
		for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
			classPath.add(Path.of(entry).toUri().toURL());
		}
		Thread thread = Thread.currentThread();
		ClassLoader ofTheOtherTests = thread.getContextClassLoader();
		try (URLClassLoader ofTheRun = new URLClassLoader(classPath.toArray(URL[]::new),
				ClassLoader.getPlatformClassLoader())) {
			thread.setContextClassLoader(ofTheRun);
			return ((Function<String, List<String>>) ofTheRun.loadClass(run.getName()).getConstructor().newInstance())
				.apply(plaintext);
		}
		finally {
			thread.setContextClassLoader(ofTheOtherTests);
		}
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
			return List.copyOf(RecordedLog.LINES);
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

	/** The log backend of the run. It is public, because SLF4J makes it by its name. */
	public static final class RecordedLog implements SLF4JServiceProvider {

		/** Each line with its level, its logger, its message and the stack trace of its exception. */
		private static final Queue<String> LINES = new ConcurrentLinkedQueue<>();

		@Override
		public ILoggerFactory getLoggerFactory() {
			return RecordingLogger::new;
		}

		@Override
		public IMarkerFactory getMarkerFactory() {
			return new BasicMarkerFactory();
		}

		@Override
		public MDCAdapter getMDCAdapter() {
			return new NOPMDCAdapter();
		}

		@Override
		public String getRequestedApiVersion() {
			return "2.0";
		}

		@Override
		public void initialize() {
			// The backend has nothing to prepare.
		}

	}

	/** Records a line of each level. */
	private static final class RecordingLogger extends LegacyAbstractLogger {

		RecordingLogger(String name) {
			this.name = name;
		}

		@Override
		public boolean isTraceEnabled() {
			return true;
		}

		@Override
		public boolean isDebugEnabled() {
			return true;
		}

		@Override
		public boolean isInfoEnabled() {
			return true;
		}

		@Override
		public boolean isWarnEnabled() {
			return true;
		}

		@Override
		public boolean isErrorEnabled() {
			return true;
		}

		@Override
		protected String getFullyQualifiedCallerName() {
			return RecordingLogger.class.getName();
		}

		@Override
		protected void handleNormalizedLoggingCall(Level level, Marker marker, String pattern, Object[] arguments,
				Throwable failure) {
			StringWriter line = new StringWriter();
			line.append(level + " " + name + " " + MessageFormatter.basicArrayFormat(pattern, arguments));
			if (failure != null) {
				failure.printStackTrace(new PrintWriter(line, true));
			}
			RecordedLog.LINES.add(line.toString());
		}

	}

}
