package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.monitoring.WaitReason;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.tenant.TenantRunnerFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The looks into the run queues and what they do after a failure.
 * <ul>
 * <li>The first look comes when the application is ready, and none comes after the stop of the queue.</li>
 * <li>Each look asks for the runs of the tenants that have waiting runs at this moment. This process needs no start of such a
 * tenant. When the database does not give these tenants, a later look asks again. The application log has a line for the first
 * of such failures, without the text of the exception.</li>
 * <li>A look can fail for 1 tenant only. The application log has a line for the first failure of each tenant, with this
 * tenant and without the text of the exception. The next line comes only for a failure after a look without one, also when
 * this look found no free place.</li>
 * <li>A run gives its place back, except when the engine has it. This also applies when the places fail after they kept the
 * run.</li>
 * <li>A turn that ends because the workflow of its run is reserved is no reason for a look. The next one comes after the
 * usual time between 2 looks.</li>
 * <li>A look knows the runs of its own tenant that are in their turn, and no run of another tenant.</li>
 * <li>When the database of a tenant refuses a turn, the other tenant gets the free place.</li>
 * <li>A place that gets free during a look goes to the tenant that waits longest, also when the look already left out this
 * tenant.</li>
 * <li>No run gets a turn while the engine cannot write its working file, also when a place is free.</li>
 * <li>With a broker, only the places of the workers count: a free place of this process gives no turn.</li>
 * </ul>
 * The tenants ACME and GLOBEX have their runs in the cloud mode, so 1 look asks for the runs of both of them. Each of them
 * starts a run again and again, so none of them loses its entry in the run queues.
 */
@Timeout(30)
class RunQueueTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final RunQueueDocument QUEUE_OF_ACME = queueOf(ACME, "2030-01-02T02:00:01Z");

	private static final RunQueueDocument QUEUE_OF_GLOBEX = queueOf(GLOBEX, "2030-01-02T02:00:02Z");

	private static final String RUN = "00000000000000000000000000000001";

	private static final WaitingRun WAITING_RUN = new WaitingRun(RUN, "workflow-1");

	private static final WaitingRun RUN_OF_GLOBEX = new WaitingRun("00000000000000000000000000000002", "workflow-2");

	private static final String TEXT_OF_THE_FAILURE = "a value of the run";

	/** Longer than the 4 seconds between 2 looks without a signal. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** In this time, the queue would look again and again without a pause. */
	private static final Duration TIME_OF_A_WRONG_LOOK = Duration.ofSeconds(1);

	private final CurrentTenant currentTenant = new CurrentTenant();

	private final RunQueuesRepository runQueues = mock(RunQueuesRepository.class);

	private final SecondStartRule rule = mock(SecondStartRule.class);

	private final RunJobs jobs = mock(RunJobs.class);

	private final RunPlaces places = mock(RunPlaces.class);

	private final Places onTheWorkers = mock(Places.class);

	private final RunTurn turn = mock(RunTurn.class);

	private final QueueSignal signal = new QueueSignal();

	/** The tenant of each look, in the order of the looks. */
	private final List<TenantId> looks = new CopyOnWriteArrayList<>();

	/** The runs in their turn that the last look at each tenant got. */
	private final Map<TenantId, Set<WaitingRun>> inTheirTurnAtTheLastLook = new ConcurrentHashMap<>();

	/** Each tenant whose database does not answer. */
	private final Set<TenantId> withoutADatabase = ConcurrentHashMap.newKeySet();

	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	/** The entries of the run queues at this moment. */
	private volatile List<RunQueueDocument> withWaitingRuns = List.of(QUEUE_OF_ACME, QUEUE_OF_GLOBEX);

	/** The run of ACME that has no turn yet; {@code null} without one. */
	private volatile WaitingRun waiting;

	/** The run of GLOBEX that has no turn yet; {@code null} without one. */
	private volatile WaitingRun waitingOfGlobex;

	private volatile boolean engineCanWrite = true;

	private volatile boolean settingsHaveABroker;

	private final RunQueue queue = new RunQueue(runQueues, rule, new NeededPlaces(jobs, places, onTheWorkers),
			() -> engineCanWrite, turn, signal, TenantRunnerFixture.inTheCloudMode(), work -> {
				Thread thread = Thread.ofVirtual().unstarted(work);
				threads.add(thread);
				return thread;
			});

	private final LinesOfTheQueue log = new LinesOfTheQueue();

	@BeforeEach
	void eachLookAsksForTheRunsOfItsTenant() {
		given(runQueues.findAll()).willAnswer(_ -> withWaitingRuns);
		given(jobs.executesInCore()).willAnswer(_ -> {
			looks.add(currentTenant.get());
			return !settingsHaveABroker;
		});
		given(places.isOneFree()).willReturn(true);
		given(places.take(anyString())).willReturn(true);
		given(onTheWorkers.isOneFree()).willReturn(false);
		given(onTheWorkers.take(anyString())).willReturn(false);
		given(onTheWorkers.waitReason()).willReturn(Optional.of(WaitReason.NO_WORKER));
		given(rule.findNext(any())).willAnswer(call -> {
			if (withoutADatabase.contains(currentTenant.get())) {
				throw new DataAccessResourceFailureException(TEXT_OF_THE_FAILURE);
			}
			Set<WaitingRun> inTheirTurn = call.getArgument(0);
			inTheirTurnAtTheLastLook.put(currentTenant.get(), inTheirTurn);
			return Optional.ofNullable(currentTenant.get().equals(ACME) ? waiting : waitingOfGlobex)
				.filter(run -> !inTheirTurn.contains(run));
		});
		log.start();
		loggerOfTheQueue().addAppender(log);
	}

	@AfterEach
	void endTheQueue() {
		if (queue.isRunning()) {
			queue.stop();
		}
		loggerOfTheQueue().detachAppender(log);
	}

	@Test
	void startGivesNoTurnUntilTheApplicationIsReady() {
		queue.start();
		signal.give();
		assertThat(threads).as("the threads before the application is ready").isEmpty();

		queue.giveTheTurnsOfAReadyApplication();

		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertThat(looks).as("the looks").contains(ACME));
	}

	/** The start of core fails after the start of the queue. */
	@Test
	void stopEndsTheQueueAndALaterReadyApplicationGetsNoTurnWhenTheApplicationWasNotReady() {
		queue.start();
		assertThat(queue.isRunning()).as("the queue between its start and its stop").isTrue();

		queue.stop();
		queue.giveTheTurnsOfAReadyApplication();

		assertThat(queue.isRunning()).as("the queue after its stop").isFalse();
		assertThat(threads).as("the threads").isEmpty();
	}

	@Test
	void aFailedLookGivesALineForTheFirstFailureOfEachTenant() {
		withoutADatabase.addAll(Set.of(ACME, GLOBEX));
		startWith2Tenants();
		look();
		look();
		assertThat(log.tenants).as("the tenant of each line after some failures").containsExactlyInAnyOrder("acme", "globex");

		withoutADatabase.remove(ACME);
		look();
		withoutADatabase.add(ACME);
		look();
		look();

		assertThat(log.tenants).as("the tenant of each line after a correct look and some failures of ACME")
			.containsExactlyInAnyOrder("acme", "globex", "acme");
		assertThat(log.texts).as("the lines")
			.allSatisfy(text -> assertThat(text).contains(DataAccessResourceFailureException.class.getName())
				.doesNotContain(TEXT_OF_THE_FAILURE));
	}

	@Test
	void aFailedLookGivesALineAgainWhenALookWithoutAFreePlaceCameBefore() {
		withoutADatabase.add(ACME);
		startWith2Tenants();
		look();
		assertThat(log.tenants).as("the tenant of each line after the first failures").containsExactly("acme");

		given(places.isOneFree()).willReturn(false);
		look();
		given(places.isOneFree()).willReturn(true);
		look();
		look();

		assertThat(log.tenants).as("the tenant of each line after a look without a free place")
			.containsExactly("acme", "acme");
	}

	/** Without memory, the places can keep the run and then fail. The next look gives the run its turn. */
	@Test
	void aRunGivesItsPlaceBackWhenThePlacesFailAtItsTurn() {
		givenARunWaitsWhoseTurnGives(TurnResult.GIVEN_TO_THE_ENGINE);
		given(places.take(RUN)).willThrow(new OutOfMemoryError("No memory for a place.")).willReturn(true);

		startWith2Tenants();
		look();
		look();

		InOrder order = inOrder(places, turn);
		order.verify(places).take(RUN);
		order.verify(places).giveBack(RUN);
		order.verify(places).take(RUN);
		order.verify(turn, timeout(LONGEST_WAIT.toMillis())).give(WAITING_RUN);
		verify(places, times(1)).giveBack(RUN);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "GIVEN_TO_THE_ENGINE, 0", "WITHOUT_AN_ENGINE, 1", "WORKFLOW_RESERVED, 1",
			"TENANT_AT_ITS_LIMIT, 1", "NOT_WRITTEN, 1" })
	void aTurnGivesThePlaceBackExceptWhenTheEngineHasTheRun(TurnResult result, int timesBack) {
		givenARunWaitsWhoseTurnGives(result);

		startWith2Tenants();
		await().atMost(LONGEST_WAIT).until(() -> threads.size() == 2 && threads.getLast().join(LONGEST_WAIT));

		verify(turn, times(1)).give(WAITING_RUN);
		verify(places, times(timesBack)).giveBack(RUN);
	}

	/** The turn lasts until each look after the start is over. The next one then comes 4 seconds after the last look. */
	@Test
	void theNextLookComesOnlyAfterTheIntervalWhenTheWorkflowOfTheRunIsReserved() {
		CountDownLatch endOfTheTurn = new CountDownLatch(1);
		givenATurnThatLastsUntil(endOfTheTurn, TurnResult.WORKFLOW_RESERVED);
		startWith2Tenants();
		await().pollDelay(TIME_OF_A_WRONG_LOOK).until(() -> !threads.isEmpty());
		int looksBeforeTheEnd = looks.size();

		endOfTheTurn.countDown();

		await().during(TIME_OF_A_WRONG_LOOK)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(looks).as("the looks directly after the turn").hasSize(looksBeforeTheEnd));
		verify(places).giveBack(RUN);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(looks).as("the looks after the interval").hasSizeGreaterThan(looksBeforeTheEnd));
	}

	@Test
	void aLookGetsTheRunsInTheirTurnOfItsOwnTenantOnly() {
		CountDownLatch endOfTheTurn = new CountDownLatch(1);
		givenATurnThatLastsUntil(endOfTheTurn, TurnResult.GIVEN_TO_THE_ENGINE);

		startWith2Tenants();
		look();

		assertThat(inTheirTurnAtTheLastLook).as("the runs in their turn during the turn of the run of ACME")
			.isEqualTo(Map.of(ACME, Set.of(WAITING_RUN), GLOBEX, Set.of()));
		endOfTheTurn.countDown();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(inTheirTurnAtTheLastLook.get(ACME)).as("the runs in their turn after the turn")
				.isEmpty());
	}

	/** This process has 1 place. ACME waits longest for it, but its database refuses each turn. */
	@Test
	void theOtherTenantGetsThePlaceWhenTheDatabaseOfTheFirstTenantRefusesTheTurn() {
		given1Place();
		waiting = WAITING_RUN;
		waitingOfGlobex = RUN_OF_GLOBEX;
		given(turn.give(WAITING_RUN)).willReturn(TurnResult.NOT_WRITTEN);
		given(turn.give(RUN_OF_GLOBEX)).willReturn(TurnResult.GIVEN_TO_THE_ENGINE);

		startWith2Tenants();

		verify(turn, timeout(LONGEST_WAIT.toMillis())).give(RUN_OF_GLOBEX);
	}

	/** The only place gets free after the first look asked for a place for ACME, and before it asks for GLOBEX. */
	@Test
	void theTenantThatWaitsLongestGetsThePlaceWhenItGetsFreeDuringALook() {
		given1Place();
		givenARunWaitsWhoseTurnGives(TurnResult.GIVEN_TO_THE_ENGINE);
		waitingOfGlobex = RUN_OF_GLOBEX;
		given(places.isOneFree()).willReturn(false, true, false);

		startWith2Tenants();
		signal.give();

		verify(turn, timeout(LONGEST_WAIT.toMillis())).give(WAITING_RUN);
		verify(turn, never()).give(RUN_OF_GLOBEX);
	}

	/** Each turn has a thread of its own, after the thread of the looks. */
	@Test
	void aLookGivesTheTurnOnlyAfterTheEngineCanWriteWhenAPlaceIsFree() {
		givenARunWaitsWhoseTurnGives(TurnResult.GIVEN_TO_THE_ENGINE);
		engineCanWrite = false;
		startWith2Tenants();
		look();
		assertThat(threads).as("the threads while the engine cannot write").hasSize(1);
		verify(places, never()).take(anyString());

		engineCanWrite = true;
		signal.give();

		verify(turn, timeout(LONGEST_WAIT.toMillis())).give(WAITING_RUN);
	}

	/** Each turn has a thread of its own, after the thread of the looks. */
	@Test
	void aLookGivesTheTurnOnlyAfterAnAdminRemovesTheBrokerWhenOnlyThisProcessHasAFreePlace() {
		givenARunWaitsWhoseTurnGives(TurnResult.GIVEN_TO_THE_ENGINE);
		settingsHaveABroker = true;
		startWith2Tenants();
		look();
		assertThat(threads).as("the threads while the settings have a broker").hasSize(1);
		verify(places, never()).take(anyString());

		settingsHaveABroker = false;
		signal.give();

		verify(turn, timeout(LONGEST_WAIT.toMillis())).give(WAITING_RUN);
		verify(places).take(RUN);
	}

	/** Another core instance keeps the first waiting run of GLOBEX during the looks, and nothing wakes this queue. */
	@Test
	void aLaterLookAsksForTheRunsOfATenantThatStartedARunThroughAnotherInstance() {
		withWaitingRuns = List.of(QUEUE_OF_ACME);
		queue.start();
		queue.giveTheTurnsOfAReadyApplication();
		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertThat(looks).as("the first looks").containsOnly(ACME));

		withWaitingRuns = List.of(QUEUE_OF_ACME, QUEUE_OF_GLOBEX);

		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertThat(looks).as("the later looks").contains(GLOBEX));
	}

	/** Without the line, nobody sees why no run of any tenant starts. The third look is the first one with the tenants. */
	@Test
	void aLaterLookAsksForTheRunsAndTheLogHas1LineWhenTheDatabaseDidNotGiveTheTenants2Times() {
		var failure = new DataAccessResourceFailureException(TEXT_OF_THE_FAILURE);
		given(runQueues.findAll()).willThrow(failure, failure).willReturn(List.of(QUEUE_OF_ACME));

		queue.start();
		queue.giveTheTurnsOfAReadyApplication();

		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			signal.give();
			assertThat(looks).as("the looks").contains(ACME);
		});
		assertThat(log.texts).as("the lines")
			.singleElement()
			.satisfies(text -> assertThat(text).contains(DataAccessResourceFailureException.class.getName())
				.doesNotContain(TEXT_OF_THE_FAILURE));
	}

	/** Returns after the first look at both tenants. */
	private void startWith2Tenants() {
		queue.start();
		queue.giveTheTurnsOfAReadyApplication();
		await().atMost(LONGEST_WAIT).until(() -> looks.containsAll(Set.of(ACME, GLOBEX)));
	}

	/** Returns after a full look at both tenants that begins after this call. */
	private void look() {
		for (int number = 0; number < 2; number++) {
			long ofAcme = looksAt(ACME);
			long ofGlobex = looksAt(GLOBEX);
			signal.give();
			await().atMost(LONGEST_WAIT).until(() -> looksAt(ACME) > ofAcme && looksAt(GLOBEX) > ofGlobex);
		}
	}

	private long looksAt(TenantId tenant) {
		return looks.stream().filter(tenant::equals).count();
	}

	/** The place is free until a run takes it, and again after the run gave it back. */
	private void given1Place() {
		AtomicReference<String> place = new AtomicReference<>();
		given(places.isOneFree()).willAnswer(_ -> place.get() == null);
		given(places.take(anyString())).willAnswer(call -> place.compareAndSet(null, call.getArgument(0)));
		willAnswer(call -> {
			place.compareAndSet(call.getArgument(0), null);
			return null;
		}).given(places).giveBack(anyString());
	}

	/** 1 run of ACME. The database shows it until its turn. */
	private void givenARunWaitsWhoseTurnGives(TurnResult result) {
		waiting = WAITING_RUN;
		given(turn.give(WAITING_RUN)).willAnswer(_ -> {
			waiting = null;
			return result;
		});
	}

	/** 1 run of ACME. The database shows it until the end of its turn. */
	private void givenATurnThatLastsUntil(CountDownLatch end, TurnResult result) {
		waiting = WAITING_RUN;
		given(turn.give(WAITING_RUN)).willAnswer(_ -> {
			assertThat(end.await(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS)).as("the end of the turn").isTrue();
			waiting = null;
			return result;
		});
	}

	private static RunQueueDocument queueOf(TenantId tenant, String waitsSince) {
		return new RunQueueDocument(tenant.value(), Instant.parse(waitsSince), "start-of-" + tenant);
	}

	private static Logger loggerOfTheQueue() {
		return (Logger) LoggerFactory.getLogger(RunQueue.class);
	}

	/** The lines of the queue. It reads the tenant on the thread of the line, as the log pattern of the application does. */
	private static final class LinesOfTheQueue extends AppenderBase<ILoggingEvent> {

		private final List<String> tenants = new CopyOnWriteArrayList<>();

		private final List<String> texts = new CopyOnWriteArrayList<>();

		@Override
		protected void append(ILoggingEvent line) {
			tenants.add(String.valueOf(line.getMDCPropertyMap().get(TenantRunner.MDC_KEY)));
			texts.add(line.getFormattedMessage());
		}

	}

}
