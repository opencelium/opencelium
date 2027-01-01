package io.opencelium.core.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.mockito.Mockito;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.MongoRelay;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// 1 core instance, which a test ends or crashes and then starts again with its files. A crash is a copy of the files, and the
/// process gets no answer of the database after it. This process lives on, so its open requests must stay held until
/// [#close()].
public final class CoreInstance implements AutoCloseable {

	/// In real time. The instance waits 10 seconds for its last writes, and then it closes its connections.
	public static final Duration LONGEST_END = Duration.ofSeconds(25);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private final MutableClock clock;

	private final Path dataDir;

	private final Class<?> testClass;

	private final List<Runnable> endOfEachCrashedProcess = new ArrayList<>();

	private Path files;

	private MongoRelay relay = new MongoRelay();

	private ConfigurableApplicationContext application;

	private MockMvcTester mvc;

	/// Starts in a new data directory with the master key of `dataDir`, the one of the application of the test class. The
	/// changes of the beans apply only to this first start.
	public CoreInstance(MutableClock clock, Path dataDir, Class<?> testClass, BeanPostProcessor... beanChanges) {
		this.clock = clock;
		this.dataDir = dataDir;
		this.testClass = testClass;
		files = CoreStartup.dataDirectoryOfAnotherInstance(dataDir);
		start(() -> {
		}, beanChanges);
	}

	public void start() {
		start(() -> {
		});
	}

	/// The last step runs directly before the application is ready. Its exception lets the start fail.
	public void start(Runnable lastStep, BeanPostProcessor... beanChanges) {
		application = CoreStartup.runInTheDataDirectory(clock, files, LocalMongo.uriThrough(relay.port(), testClass),
				lastStep, beanChanges);
		mvc = CoreStartup.mvcOf(application);
	}

	/// The write runs 1 time, directly before the new process changes this field of a document.
	public AtomicBoolean startWithAWriteBeforeTheChangeOf(String field, Runnable write) {
		AtomicReference<AtomicBoolean> done = new AtomicReference<>();
		start(() -> {
		}, new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String name) {
				if (bean instanceof TenantDocuments documents) {
					TenantDocuments spy = Mockito.spy(documents);
					done.set(OtherWrite.beforeTheChangeOf(field, spy, write));
					return spy;
				}
				return bean;
			}
		});
		return done.get();
	}

	/// Sends requests to the process of the last start.
	public MockMvcTester mvc() {
		return mvc;
	}

	public MongoRelay relay() {
		return relay;
	}

	/// The data directory of the next start, and of the process that runs now.
	public Path files() {
		return files;
	}

	/// The files as they are now. [#useAtTheNextStart] gives them to a later process.
	public Path copyOfTheFiles() {
		try {
			Path copy = Files.createTempDirectory(dataDir, "crash-");
			DataDirectoryFiles.copy(files, copy);
			return copy;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public void useAtTheNextStart(Path copyOfTheFiles) {
		files = copyOfTheFiles;
	}

	/// Ends the instance as an administrator does it. The result is complete when the process ended.
	public CompletableFuture<Void> end() {
		return CompletableFuture.runAsync(application::close);
	}

	/// Ends the instance during the request to the path. The external system answers this request while the instance waits.
	public void endDuringTheRequestTo(String path, FakeExternalSystem external) {
		CompletableFuture<Void> end = end();
		assertStaysOpen(end);
		external.releaseAnswersTo(path);
		assertThat(end).as("the end of the instance").succeedsWithin(LONGEST_END);
	}

	/// Ends the instance while a request stays open. It moves the clock over the 30 seconds for which the instance waits.
	public void endWithAnOpenRequest() {
		moveTheClockUntilTheEndOf(application);
	}

	public static void assertStaysOpen(CompletableFuture<Void> end) {
		await().during(Duration.ofSeconds(2))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(end).as("the end of the instance during the open request").isNotDone());
	}

	public void crash() {
		useAtTheNextStart(copyOfTheFiles());
		relay.cut();
		MongoRelay ofTheCrashed = relay;
		ConfigurableApplicationContext crashed = application;
		endOfEachCrashedProcess.add(() -> {
			ofTheCrashed.restore();
			moveTheClockUntilTheEndOf(crashed);
		});
		relay = new MongoRelay();
	}

	/// Ends each process before the external system sends the held answers, so no run goes on after the test.
	@Override
	public void close() {
		endOfEachCrashedProcess.forEach(Runnable::run);
		relay.restore();
		moveTheClockUntilTheEndOf(application);
	}

	/// The clock moves 90 seconds at the most, so no read calculates the end of a run from the age of its sign of life. The 30
	/// seconds of the process begin some real seconds after the call on a busy host, so the clock must still move then.
	private void moveTheClockUntilTheEndOf(ConfigurableApplicationContext process) {
		Instant latest = clock.instant().plusSeconds(90);
		CompletableFuture<Void> end = CompletableFuture.runAsync(process::close);
		await().atMost(LONGEST_END).until(() -> {
			if (!end.isDone() && clock.instant().isBefore(latest)) {
				clock.advance(Duration.ofSeconds(2));
			}
			return end.isDone();
		});
		assertThat(end).as("the end of the instance").isCompleted();
	}

}
