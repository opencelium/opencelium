package io.opencelium.execution.testsupport.fixture;

import java.nio.file.Path;
import java.time.InstantSource;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.github.tomakehurst.wiremock.WireMockServer;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.execution.engine.intake.RunExecution;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.engine.intake.RunPreparation;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.state.WorkingFile;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fake.WatchedRequests;
import io.opencelium.execution.transport.LocalTransport;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The engine of 1 process with real requests. The external system holds its answer to [#HELD_PATH] until the test lets the run
/// end, so the run stays open there.
public final class EngineWithAWorkingFile implements AutoCloseable {

	public static final String HELD_PATH = "/held";

	private static final long LONGEST_WAIT_SECONDS = 30;

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final EvaluationThreads evaluations = new EvaluationThreads();

	private final WatchedRequests requests = new WatchedRequests();

	private final Map<String, Runnable> duringRequests = new ConcurrentHashMap<>();

	private final CountDownLatch heldRequest = new CountDownLatch(1);

	private final CountDownLatch mayEnd = new CountDownLatch(1);

	private final byte[] runKey = SealedJobMessages.newRunKey();

	private final WorkingFile workingFile;

	private final WireMockServer externalSystem;

	private final JobMessageTransport transport;

	private byte[] jobMessage;

	public EngineWithAWorkingFile(Path dataDirectory) {
		workingFile = WorkingFile.open(dataDirectory, Thread.ofPlatform().daemon().factory());
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().extensions(requests));
		externalSystem.start();
		requests.during(request -> {
			duringRequests.forEach((path, work) -> {
				if (request.endsWith(" " + path)) {
					work.run();
				}
			});
			if (request.endsWith(" " + HELD_PATH)) {
				heldRequest.countDown();
				await(mayEnd);
			}
		});
		transport = new LocalTransport(new RunIntake(new JobMessageOpen(core.keys()), workingFile, reports,
				SealedJobMessages.AN_HOUR_BEFORE, new RunPreparation(NodeFixture.actionWith(evaluations), Optional.empty()),
				new RunExecution(NodeFixture.actionWith(evaluations), evaluations, CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system())),
				Thread.ofVirtual().factory()));
	}

	public WireMockServer externalSystem() {
		return externalSystem;
	}

	public String url() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	/// The key of each run of this engine.
	public byte[] runKey() {
		return runKey.clone();
	}

	/// The bytes that the engine got for the last run.
	public byte[] jobMessage() {
		return jobMessage.clone();
	}

	public RecordedReports reports() {
		return reports;
	}

	/// The node of the request waits for the end of the work, so the run writes nothing during it.
	public void duringTheRequestTo(String path, Runnable work) {
		duringRequests.put(path, work);
	}

	public void start(JobMessage message) {
		// The engine zeroes its own copy of the key at the end of the run.
		jobMessage = core.seal(message, runKey.clone());
		transport.send(jobMessage.clone());
	}

	/// Returns when the external system got the request that it holds.
	public void startUntilTheHeldRequest(JobMessage message) {
		start(message);
		awaitThat(() -> "the held request, after " + reports.steps() + reports.ended(), () -> heldRequest.getCount() == 0);
	}

	/// Lets the held request go on. Returns when the engine reported the end of the run.
	public RunEndReport letItEnd() {
		mayEnd.countDown();
		awaitThat(() -> "the end of the run, after " + reports.steps(), () -> !reports.ended().isEmpty());
		assertEquals(1, reports.ended().size(), "the reports of the end");
		return reports.ended().getFirst();
	}

	/// As on a full disk: each later write of a run fails.
	public void letEachWriteFail() {
		workingFile.close();
	}

	public void confirmEnd(String run) {
		transport.confirmEnd(run);
	}

	@Override
	public void close() {
		mayEnd.countDown();
		externalSystem.stop();
		evaluations.close();
		workingFile.close();
	}

	private static void awaitThat(Supplier<String> what, BooleanSupplier isThere) {
		long start = System.nanoTime();
		while (!isThere.getAsBoolean()) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS), what);
			Thread.onSpinWait();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

}
