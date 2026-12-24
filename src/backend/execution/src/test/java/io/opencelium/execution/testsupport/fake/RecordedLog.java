package io.opencelium.execution.testsupport.fake;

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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;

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

/**
 * A log backend that records each line of each level, of OpenCelium and of the libraries.
 * <p>
 * This module has no log backend, so its loggers write nothing in the other tests, and a logger keeps the backend that it
 * finds first. So {@link #linesOf} executes a run in a class loader of its own, in which each class starts again and finds
 * this backend. No other test gets it. The class is public, because SLF4J makes it by its name.
 */
public final class RecordedLog implements SLF4JServiceProvider {

	private static final Queue<String> LINES = new ConcurrentLinkedQueue<>();

	/**
	 * Executes the run with this backend.
	 *
	 * @param run     a public class with a public constructor without a parameter. It gets the secret, and it gives the
	 *                lines of {@link #lines()}.
	 * @param backend an empty directory, for the file that names the backend
	 * @return what the run gives
	 */
	@SuppressWarnings("unchecked")
	public static List<String> linesOf(Class<? extends Function<String, List<String>>> run, String secret, Path backend)
			throws Exception {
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
				.apply(secret);
		}
		finally {
			thread.setContextClassLoader(ofTheOtherTests);
		}
	}

	/** @return each line until now, with its level, its logger, its message and the stack trace of its exception */
	public static List<String> lines() {
		return List.copyOf(LINES);
	}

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
			LINES.add(line.toString());
		}

	}

}
