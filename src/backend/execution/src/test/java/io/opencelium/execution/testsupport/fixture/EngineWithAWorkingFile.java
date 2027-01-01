package io.opencelium.execution.testsupport.fixture;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import javax.crypto.spec.SecretKeySpec;

import com.github.tomakehurst.wiremock.WireMockServer;

import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.SavedRun;
import io.opencelium.execution.engine.SavedRunAnswer;
import io.opencelium.execution.engine.intake.RunExecution;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.engine.intake.RunPreparation;
import io.opencelium.execution.engine.intake.UsedRunTimes;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.RunSecretCipher;
import io.opencelium.execution.state.WorkingFile;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fake.WatchedRequests;
import io.opencelium.execution.transport.LocalTransport;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The engine of 1 process with real requests. The external system holds its answer to [#HELD_PATH] until the test lets the
/// run end, so the run stays open there. [#nextProcess] gives the engine after a restart: it has the same keys and the same
/// external system, which holds no answer of it. The earlier engine must close last, because its held answer goes out then.
public final class EngineWithAWorkingFile implements AutoCloseable {

	public static final String HELD_PATH = "/held";

	private static final long LONGEST_WAIT_SECONDS = 30;

	private final RecordedReports reports = new RecordedReports();

	private final EvaluationThreads evaluations = new EvaluationThreads();

	private final Map<String, Runnable> duringRequests = new ConcurrentHashMap<>();

	private final List<String> received = new CopyOnWriteArrayList<>();

	private final CountDownLatch heldRequest = new CountDownLatch(1);

	private final CountDownLatch mayEnd = new CountDownLatch(1);

	private final SealedJobMessages core;

	private final byte[] runKey;

	private final Optional<RunScriptEngine> scripts;

	private final WatchedRequests requests;

	private final WireMockServer externalSystem;

	private final boolean isTheFirstProcess;

	private final MovedClock clock;

	private final WorkingFile workingFile;

	private final RunIntake intake;

	private final JobMessageTransport transport;

	private byte[] jobMessage;

	public EngineWithAWorkingFile(Path dataDirectory) {
		this(dataDirectory, Optional.empty());
	}

	public EngineWithAWorkingFile(Path dataDirectory, RunScriptEngine scripts) {
		this(dataDirectory, Optional.of(scripts));
	}

	private EngineWithAWorkingFile(Path dataDirectory, Optional<RunScriptEngine> scripts) {
		this.core = new SealedJobMessages();
		this.runKey = SealedJobMessages.newRunKey();
		this.scripts = scripts;
		this.requests = new WatchedRequests();
		this.externalSystem = new WireMockServer(
				options().bindAddress("127.0.0.1").dynamicPort().extensions(requests));
		this.isTheFirstProcess = true;
		this.clock = new MovedClock(SealedJobMessages.AN_HOUR_BEFORE.instant());
		externalSystem.start();
		this.workingFile = open(dataDirectory);
		this.intake = newIntake();
		this.transport = new LocalTransport(intake);
		watchTheRequests();
	}

	private EngineWithAWorkingFile(EngineWithAWorkingFile earlier, Path dataDirectory,
			Optional<RunScriptEngine> scripts) {
		this.core = earlier.core;
		this.runKey = earlier.runKey;
		this.scripts = scripts;
		this.requests = earlier.requests;
		this.externalSystem = earlier.externalSystem;
		this.isTheFirstProcess = false;
		this.clock = new MovedClock(earlier.clock.instant());
		this.workingFile = open(dataDirectory);
		this.intake = newIntake();
		this.transport = new LocalTransport(intake);
		mayEnd.countDown();
		watchTheRequests();
	}

	private static WorkingFile open(Path dataDirectory) {
		return WorkingFile.open(dataDirectory, Thread.ofPlatform().daemon().factory());
	}

	private RunIntake newIntake() {
		return new RunIntake(new JobMessageOpen(core.keys()), workingFile, reports, clock,
				new RunPreparation(NodeFixture.actionWith(evaluations), scripts),
				new RunExecution(NodeFixture.actionWith(evaluations, clock), evaluations, CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				Thread.ofVirtual().factory());
	}

	private void watchTheRequests() {
		requests.during(request -> {
			received.add(request);
			String pathOfTheRequest = request.substring(request.indexOf(' ') + 1).split("\\?")[0];
			duringRequests.forEach((path, work) -> {
				if (pathOfTheRequest.equals(path)) {
					work.run();
				}
			});
			if (pathOfTheRequest.equals(HELD_PATH)) {
				heldRequest.countDown();
				await(mayEnd);
			}
		});
	}

	/// The data directory has the files of the earlier process, for example [WorkingFileCopy#directory()] after a crash.
	public EngineWithAWorkingFile nextProcess(Path dataDirectory) {
		return new EngineWithAWorkingFile(this, dataDirectory, scripts);
	}

	public EngineWithAWorkingFile nextProcess(Path dataDirectory, RunScriptEngine scripts) {
		return new EngineWithAWorkingFile(this, dataDirectory, Optional.of(scripts));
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

	/// A secret global variable of a run of this engine. Only the external system can get it.
	public GlobalVariableData aSecretVariable(String name, String secret) {
		return new GlobalVariableData(null, encrypted(CiphertextPlace.ofGlobalVariable(name), secret), Set.of(url()));
	}

	/// The connector `tickets` of a run of this engine, with the value of its protected item `password`.
	public ConnectorData withThePassword(NodeConnectorFixture fixture, String password) {
		ConnectorData connector = fixture.data();
		return new ConnectorData(connector.config(), connector.authentication(), connector.publicValues(),
				connector.acceptedAddresses(), connector.timeoutSeconds(), connector.tlsCertificateCheck(),
				connector.proxy(), connector.limits(), connector.refusalRules(),
				Map.of("password", encrypted(CiphertextPlace.ofItem("tickets", "password"), password)));
	}

	private String encrypted(CiphertextPlace place, String secret) {
		return RunSecretCipher.encrypt(new SecretKeySpec(runKey, "AES"), SealedJobMessages.RUN, place,
				secret.getBytes(StandardCharsets.UTF_8));
	}

	/// The bytes that the engine got for the last run.
	public byte[] jobMessage() {
		return jobMessage.clone();
	}

	public RecordedReports reports() {
		return reports;
	}

	public MovedClock clock() {
		return clock;
	}

	/// For example `GET /tickets`: each request that came since the start of this process and before the next one.
	public List<String> requests() {
		return List.copyOf(received);
	}

	/// The node of the request waits for the end of the work, so the run writes nothing during it.
	public void duringTheRequestTo(String path, Runnable work) {
		duringRequests.put(path, work);
	}

	/// The bytes of a job message that the engine opens.
	public byte[] seal(JobMessage message) {
		// The engine zeroes its own copy of the key at the end of the run.
		return core.seal(message, runKey.clone());
	}

	/// The bytes of a job message with a correct signature and another format number.
	public byte[] sealWithTheFormatNumber(int format, JobMessage message) {
		return core.seal(format, message.run(), SealedJobMessages.textOf(message), runKey.clone());
	}

	public void start(JobMessage message) {
		jobMessage = seal(message);
		transport.send(jobMessage.clone());
	}

	/// Returns when the external system got the request that it holds.
	public void startUntilTheHeldRequest(JobMessage message) {
		start(message);
		awaitThat(() -> "the held request, after " + reports.steps() + reports.ended(), () -> heldRequest.getCount() == 0);
	}

	/// Lets the held request go on. Returns when the engine reported the end of the run.
	public RunEndReport letItEnd() {
		letTheHeldRequestGoOn();
		return awaitTheEnd();
	}

	/// Returns when [#requests()] has this number of requests. The external system can still hold its answer to the last one.
	public void awaitTheRequests(int number) {
		awaitThat(() -> number + " requests, but the external system got " + requests(), () -> received.size() >= number);
	}

	/// Returns when [RecordedReports#steps()] has the line. The engine saves each step before its report.
	public void awaitTheStep(String step) {
		awaitThat(() -> step + ", after " + reports.steps() + reports.ended(), () -> reports.steps().contains(step));
	}

	/// Returns when the file has this used run time of the run [SealedJobMessages#RUN].
	public void awaitTheUsedRunTime(Duration used) {
		awaitThat(() -> "the used run time " + used + ", but the file has " + usedRunTime(),
				() -> usedRunTime().equals(used));
	}

	private Duration usedRunTime() {
		return workingFile.stateOf(SealedJobMessages.RUN).usedRunTime();
	}

	public void letTheHeldRequestGoOn() {
		mayEnd.countDown();
	}

	public RunEndReport awaitTheEnd() {
		return awaitTheEnds(1).getFirst();
	}

	/// The report of the end of each run, in the order of the reports.
	public List<RunEndReport> awaitTheEnds(int number) {
		awaitThat(() -> number + " ends, after " + reports.steps() + reports.ended(),
				() -> reports.ended().size() >= number);
		assertEquals(number, reports.ended().size(), "the reports of the end");
		return reports.ended();
	}

	public boolean canWrite() {
		return intake.canWrite();
	}

	public List<SavedRun> savedRuns() {
		return intake.savedRuns();
	}

	/// As core does at its start: it reads the list of the saved runs, and it gives 1 answer for each of them.
	public void answerEachSavedRun(SavedRunAnswer answer) {
		List<SavedRun> saved = intake.savedRuns();
		assertFalse(saved.isEmpty(), "the file has a saved run");
		saved.forEach(run -> answer(run.run(), answer));
	}

	public void answer(String run, SavedRunAnswer answer) {
		intake.answer(run, answer);
	}

	/// Returns when the engine reported the end of the only saved run.
	public RunEndReport continueToTheEnd() {
		answerEachSavedRun(new SavedRunAnswer.Continue());
		return awaitTheEnd();
	}

	public void stop(String run) {
		intake.stop(run);
	}

	/// The planned stop. Its 30 seconds are over when the test moves [#clock()].
	public RunningCall<Object> startThePlannedStop() {
		return RunningCall.start(Executors
			.callable(() -> intake.stopOpenRuns(_ -> true, ProcessStopReason.PROCESS_ENDED)));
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
		if (isTheFirstProcess) {
			externalSystem.stop();
		}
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
