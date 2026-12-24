package io.opencelium.execution.data;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rounds of a LOOP can execute at the same time, each on its own thread. Each round gets its own element, its own
 * number and the results of its own nodes, in each order of the rounds. The end of a round takes no value from another
 * round, and a long evaluation in a round does not stop another round.
 */
@Timeout(30)
class ParallelRoundsTest {

	private static final String TITLE = "{#loop_1.item.$.title}";

	private static final String NUMBER = "{#loop_1.index}";

	private static final String CREATED_ID = "{#createCI_1.rs.body.$.id}";

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	/** Each step waits for the step before it, so the 2 threads work in the order of the test. */
	@ParameterizedTest(name = "round {0} is before round {1}")
	@CsvSource({ "0, 1", "1, 0" })
	void answerGivesTheDataOfTheOwnRoundWhenTwoRoundsExecuteAtTheSameTime(int first, int second) throws Exception {
		List<String> references = List.of(TITLE, NUMBER, CREATED_ID);
		List<ReceivedResponse> responses = List.of(json("{\"id\": 101}"), json("{\"id\": 102}"));
		List<List<String>> expected = List.of(List.of("\"Router\"", "0", "101"), List.of("\"Switch\"", "1", "102"));
		RunFixture run = run(Map.of("closeCI_1", references)).loopStarts("loop_1", List.of(),
				"[{\"title\": \"Router\"}, {\"title\": \"Switch\"}]");
		try (ExecutorService firstThread = Executors.newSingleThreadExecutor();
				ExecutorService secondThread = Executors.newSingleThreadExecutor()) {
			on(firstThread, () -> run.nodeEnds("createCI_1", List.of(first), responses.get(first)));
			on(secondThread, () -> run.nodeEnds("createCI_1", List.of(second), responses.get(second)));

			assertEquals(expected.get(first), on(firstThread, () -> valuesOf(run, first, references)));
			assertEquals(expected.get(second), on(secondThread, () -> valuesOf(run, second, references)));

			on(firstThread, () -> run.readsEnd("closeCI_1", List.of(first)).roundEnds("loop_1", List.of(first)));
			assertEquals(expected.get(second), on(secondThread, () -> valuesOf(run, second, references)));
		}
	}

	/** Each round executes all its nodes, also its end, and the 8 rounds start together. */
	@RepeatedTest(20)
	void answerGivesTheDataOfTheOwnRoundWhenAllRoundsStartTogether() throws Exception {
		List<String> ports = List.of("eth0", "eth1", "eth2", "eth3", "eth4", "eth5", "eth6", "eth7");
		List<String> references = List.of("{#loop_1.item.$}", NUMBER, "{#createCI_1.rs.body.$.name}",
				"{#getCIs_1.rs.body.$.owner}");
		RunFixture run = run(
				Map.of("closeCI_1", references, "reader_1", List.of("{#createCI_1[*].rs.body.$.name}")))
			.nodeEnds("getCIs_1", json("{\"owner\": \"admin\"}"))
			.loopStarts("loop_1", List.of(), ports);
		CyclicBarrier start = new CyclicBarrier(ports.size());
		List<Future<List<String>>> rounds = new ArrayList<>();
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int i = 0; i < ports.size(); i++) {
				int round = i;
				rounds.add(threads.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					run.nodeEnds("createCI_1", List.of(round),
							json("{\"name\": \"CI of " + ports.get(round) + "\"}"));
					List<String> values = valuesOf(run, round, references);
					run.readsEnd("closeCI_1", List.of(round)).roundEnds("loop_1", List.of(round));
					return values;
				}));
			}
			for (int round = 0; round < ports.size(); round++) {
				String port = ports.get(round);
				assertEquals(List.of("\"" + port + "\"", Integer.toString(round), "\"CI of " + port + "\"",
						"\"admin\""), rounds.get(round).get(10, TimeUnit.SECONDS));
			}
		}
		run.loopEnds("loop_1", List.of());

		Set<String> names = ports.stream().map(port -> "\"CI of " + port + "\"").collect(Collectors.toSet());
		assertEquals(names, run.data().keptValues());
		assertValue(
				"[\"CI of eth0\",\"CI of eth1\",\"CI of eth2\",\"CI of eth3\",\"CI of eth4\",\"CI of eth5\","
						+ "\"CI of eth6\",\"CI of eth7\"]",
				run.ask("{#createCI_1[*].rs.body.$.name}"));
	}

	/**
	 * The clock stands still until the test moves it, so the path of round 0 is still in its evaluation when round 1 ends
	 * its node and asks. The memory measure tells that this evaluation started. It counts only after the start of the
	 * LOOP, because the run can also evaluate the elements of the list there.
	 */
	@Test
	void answerGivesTheDataOfARoundWhenAnotherRoundIsInALongEvaluation() throws Exception {
		String endless = "{#createCI_1.rs.body." + ResponseFixture.ENDLESS_PATH + "}";
		AtomicLong now = new AtomicLong();
		AtomicBoolean loopStarted = new AtomicBoolean();
		CountDownLatch started = new CountDownLatch(1);
		try (ExecutorService evaluations = Executors.newFixedThreadPool(2);
				ExecutorService rounds = Executors.newVirtualThreadPerTaskExecutor()) {
			RunFixture run = RunFixture
				.start(new EvaluationThreads(evaluations, () -> {
					if (loopStarted.get()) {
						started.countDown();
					}
					return 0L;
				}, now::get), DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("closeCI_1", List.of(endless, TITLE)))
				.loopStarts("loop_1", List.of(), "[{\"title\": \"Router\"}, {\"title\": \"Switch\"}]");
			loopStarted.set(true);
			Future<ValueAnswer> slow = rounds
				.submit(() -> run.nodeEnds("createCI_1", List.of(0), ResponseFixture.deepArrays())
					.ask("closeCI_1", List.of(0), endless));
			try {
				assertTrue(started.await(10, TimeUnit.SECONDS), "the evaluation of round 0 started");
				assertValue("\"Switch\"",
						on(rounds, () -> run.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"))
							.ask("closeCI_1", List.of(1), TITLE)));
				assertFalse(slow.isDone(), "round 0 has no answer yet");
			}
			finally {
				// The end of the endless path, also after a failed assertion: the close of the executor waits for it.
				now.addAndGet(Duration.ofSeconds(6).toNanos());
			}

			assertEquals(new AboveLimit(ExceededLimit.TIME), slow.get(10, TimeUnit.SECONDS));
		}
	}

	/** Does 1 step on the thread and waits for its end. */
	private static <T> T on(ExecutorService thread, Callable<T> step) throws Exception {
		return thread.submit(step).get(10, TimeUnit.SECONDS);
	}

	/** @return the compact JSON text of the value that the last node of the round gets for each reference */
	private static List<String> valuesOf(RunFixture run, int round, List<String> references) {
		return references.stream()
			.map(reference -> run.ask("closeCI_1", List.of(round), reference))
			.map(answer -> jsonOf(assertInstanceOf(Value.class, answer).value()))
			.toList();
	}

	/** @return a run with the references of each node; no LOOP has a round */
	private static RunFixture run(Map<String, List<String>> references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, references);
	}

}
