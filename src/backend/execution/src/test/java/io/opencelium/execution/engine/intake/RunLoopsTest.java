package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.LoopStart;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeConditions;
import io.opencelium.execution.testsupport.fake.FakeNodes;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RunLoopsTest {

	private static final String TICKETS = "{#global.tickets}";

	private static final String ELEMENT = "{#loop_1.item.$}";

	private static final String NUMBER = "{#loop_1.index}";

	private static final List<Integer> NO_ROUND = List.of();

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final RunStop stop = new RunStop();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void startGives1RoundForEachElementWithItsElementAndItsNumberWhenTheItemsAreAList() {
		try (ExecutionData data = dataOf("[ { \"id\": 7 }, null, \"Printer\" ]", TICKETS)) {
			assertEquals(new LoopStart.Rounds(3, 1), loopsWith(TICKETS, data).start("loop_1", NO_ROUND));

			assertValue("{\"id\":7}", ask(data, "createCI_1", List.of(0), ELEMENT));
			assertValue("0", ask(data, "createCI_1", List.of(0), NUMBER));
			assertValue("null", ask(data, "createCI_1", List.of(1), ELEMENT));
			assertValue("1", ask(data, "createCI_1", List.of(1), NUMBER));
			assertValue("\"Printer\"", ask(data, "createCI_1", List.of(2), ELEMENT));
			assertValue("2", ask(data, "createCI_1", List.of(2), NUMBER));
		}
	}

	@Test
	void startGivesTheConcurrencyOfEachLoopWhenTheWorkflowHas2Loops() {
		List<OrderEntry> order = List.of(new Loop("loop_1", List.of(new Loop("loop_2", List.of(new Step("createPort_1"))))));
		try (ExecutionData data = dataOf(order, Map.of("loop_1", List.of(TICKETS), "loop_2", List.of(TICKETS)),
				"[ 7, 8 ]")) {
			RunLoops loops = loopsOf(Map.of("loop_1", readyItems("loop_1", TICKETS, 3), "loop_2",
					readyItems("loop_2", TICKETS, 50)), data);

			assertEquals(new LoopStart.Rounds(2, 3), loops.start("loop_1", NO_ROUND));
			assertEquals(new LoopStart.Rounds(2, 50), loops.start("loop_2", List.of(1)));
		}
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "null" })
	void startGives0RoundsWhenTheItemsAreAnEmptyListOrNull(String tickets) {
		try (ExecutionData data = dataOf(tickets, TICKETS)) {
			assertEquals(new LoopStart.Rounds(0, 1), loopsWith(TICKETS, data).start("loop_1", NO_ROUND));
		}
	}

	@Test
	void startGivesMissingValueWithItsReasonWhenTheItemsReadAValueThatTheRunDoesNotHave() {
		String items = "{#webhook.body.$.tickets}";
		try (ExecutionData data = dataOf("[]", items)) {
			ReportedError error = singleErrorOf(loopsWith(items, data).start("loop_1", NO_ROUND));

			assertErrors(List.of(error), "loop_1 /draft/nodes/loop_1/items missing-value");
			assertEquals(0, error.position());
			assertEquals("no-part", error.reason());
		}
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"hidden4711\"", "5", "true", "{ \"id\": \"hidden4711\" }" })
	void startGivesWrongResultWhenTheItemsAreAnotherValueThanAList(String tickets) {
		try (ExecutionData data = dataOf(tickets, TICKETS)) {
			ReportedError error = singleErrorOf(loopsWith(TICKETS, data).start("loop_1", NO_ROUND));

			assertErrors(List.of(error), "loop_1 /draft/nodes/loop_1/items wrong-result");
			assertEquals(0, error.position());
		}
	}

	@Test
	void startGivesThePositionOfTheOperatorWhenAnOperatorInTheItemsHasAnIncorrectValue() {
		String items = "[1, 5 < 'hidden4711']";
		try (ExecutionData data = dataOf("[]", items)) {
			ReportedError error = singleErrorOf(loopsWith(items, data).start("loop_1", NO_ROUND));

			assertErrors(List.of(error), "loop_1 /draft/nodes/loop_1/items incorrect-value");
			assertEquals(6, error.position());
		}
	}

	@Test
	void startGivesStoppedWhenTheRunStopsBeforeTheCalculationOfTheItems() {
		try (ExecutionData data = dataOf("[ 1, 2 ]", TICKETS)) {
			stop.set();

			assertEquals(new LoopStart.Stopped(), loopsWith(TICKETS, data).start("loop_1", NO_ROUND));
		}
	}

	@ParameterizedTest(name = "the outer round {0}")
	@CsvSource(delimiter = '|', value = { "0 | 2 | \"eth1\"", "1 | 3 | \"eth3\"" })
	void startReadsTheElementOfItsOuterRoundWhenTheLoopIsInALoop(int outer, int rounds, String secondPort) {
		List<OrderEntry> order = List.of(new Loop("loop_1", List.of(new Loop("loop_2", List.of(new Step("createPort_1"))))));
		String ports = "{#loop_1.item.$.ports}";
		String port = "{#loop_2.item.$}";
		Map<String, List<String>> references = Map.of("loop_1", List.of(TICKETS), "loop_2", List.of(ports),
				"createPort_1", List.of(port));
		try (ExecutionData data = dataOf(order, references,
				"[ { \"ports\": [ \"eth0\", \"eth1\" ] }, { \"ports\": [ \"eth2\", \"eth3\", \"eth4\" ] } ]")) {
			RunLoops loops = loopsWith(Map.of("loop_1", TICKETS, "loop_2", ports), data);
			loops.start("loop_1", NO_ROUND);

			assertEquals(new LoopStart.Rounds(rounds, 1), loops.start("loop_2", List.of(outer)));

			assertValue(secondPort, ask(data, "createPort_1", List.of(outer, 1), port));
		}
	}

	/// The list is complete before the first round of the inner LOOP, so its error has no number for this LOOP.
	@Test
	void aWalkGivesOnlyTheOuterRoundInTheErrorWhenTheListOfAnInnerLoopHasNoValue() {
		List<OrderEntry> order = List.of(new Loop("loop_1", List.of(new Loop("loop_2", List.of(new Step("createPort_1"))))));
		String ports = "{#loop_1.item.$.ports}";
		try (ExecutionData data = dataOf(order, Map.of("loop_1", List.of(TICKETS), "loop_2", List.of(ports)),
				"[ { \"ports\": [ \"eth0\", \"eth1\" ] }, { \"name\": \"srv2\" } ]")) {
			RecordedReports reports = new RecordedReports();
			RunLoops loops = loopsWith(Map.of("loop_1", TICKETS, "loop_2", ports), data);

			FlowEnd end = new Flow("r-81f2", new FakeNodes(reports), new FakeConditions(), loops, reports,
					Thread.ofVirtual().factory(), new StopSign(), FlowFixture.NO_CONNECTORS)
				.walk(order);

			assertErrors(end.errors(), "loop_2 /draft/nodes/loop_2/items missing-value");
			assertEquals(List.of(1), end.errors().getFirst().rounds());
		}
	}

	@Test
	void aWalkGivesALaterNodeTheResultsInTheOrderOfTheListWhenThe3OpenRoundsEndInTheOtherOrder() throws Exception {
		List<OrderEntry> order = List.of(new Loop("loop_1", List.of(new Script("script_1"))), new Step("sendReport_1"));
		String results = "{#script_1[*].result}";
		try (ExecutionData data = dataOf(order,
				Map.of("loop_1", List.of(TICKETS), "script_1", List.of(ELEMENT), "sendReport_1", List.of(results)),
				"[ 7, 8, 9 ]")) {
			RecordedReports reports = new RecordedReports();
			AtomicReference<ValueAnswer> report = new AtomicReference<>();
			FakeNodes nodes = new FakeNodes(reports).with("sendReport_1", () -> {
				report.set(ask(data, "sendReport_1", NO_ROUND, results));
				return new NodeOutcome.Done(200);
			});
			List<StopPoint> open = IntStream.range(0, 3)
				.mapToObj(round -> nodes.hold("script_1", List.of(round), () -> {
					ValueAnswer.Value element = assertInstanceOf(ValueAnswer.Value.class,
							ask(data, "script_1", List.of(round), ELEMENT));
					data.scriptEnded("script_1", List.of(round), "\"CI " + element.value() + "\"");
					return new NodeOutcome.Done(null);
				}))
				.toList();
			FutureTask<FlowEnd> walk = new FutureTask<>(() -> new Flow("r-81f2", nodes, new FakeConditions(),
					loopsOf(Map.of("loop_1", readyItems("loop_1", TICKETS, 3)), data), reports,
					Thread.ofPlatform().daemon().factory(), new StopSign(), FlowFixture.NO_CONNECTORS)
				.walk(order));

			Thread.ofVirtual().start(walk);
			open.forEach(StopPoint::awaitTheThread);
			for (StopPoint round : open.reversed()) {
				round.letItGoOnToItsEnd();
			}

			assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), walk.get(10, TimeUnit.SECONDS));
			assertValue("[\"CI 7\",\"CI 8\",\"CI 9\"]", report.get());
		}
	}

	@Test
	void roundEndedEndsTheReadsOfOnlyThisRoundWhenAnotherRoundFollows() {
		try (ExecutionData data = dataOf("[ 7, 8 ]", TICKETS)) {
			RunLoops loops = loopsWith(TICKETS, data);
			loops.start("loop_1", NO_ROUND);

			loops.roundEnded("loop_1", List.of(0));

			assertThrows(IllegalStateException.class, () -> ask(data, "createCI_1", List.of(0), ELEMENT));
			assertValue("8", ask(data, "createCI_1", List.of(1), ELEMENT));
		}
	}

	@Test
	void endedKeepsTheResultOfEachRoundForALaterNodeWhenEachRoundEnded() {
		List<OrderEntry> order = List.of(new Loop("loop_1", List.of(new Script("script_1"))), new Step("sendReport_1"));
		String results = "{#script_1[*].result}";
		try (ExecutionData data = dataOf(order, Map.of("loop_1", List.of(TICKETS), "sendReport_1", List.of(results)),
				"[ 7, 8 ]")) {
			RunLoops loops = loopsWith(TICKETS, data);
			loops.start("loop_1", NO_ROUND);
			for (int round = 0; round < 2; round++) {
				data.scriptEnded("script_1", List.of(round), "\"CI " + round + "\"");
				loops.roundEnded("loop_1", List.of(round));
			}

			loops.ended("loop_1", NO_ROUND);

			assertValue("[\"CI 0\",\"CI 1\"]", ask(data, "sendReport_1", NO_ROUND, results));
			assertThrows(IllegalStateException.class, () -> data.roundEnded("loop_1", List.of(1)),
					"a round of the LOOP that ended");
		}
	}

	private static ExecutionData dataOf(String tickets, String items) {
		return dataOf(List.of(new Loop("loop_1", List.of(new Step("createCI_1")))),
				Map.of("loop_1", List.of(items).stream().filter(text -> text.startsWith("{#")).toList(), "createCI_1",
						List.of(ELEMENT, NUMBER)),
				tickets);
	}

	private static ExecutionData dataOf(List<OrderEntry> order, Map<String, List<String>> references, String tickets) {
		return new ExecutionData(EVALUATION_THREADS,
				RunStartFixture.aStart(references)
					.withOrder(order)
					.withGlobalVariable("tickets", valueOf(tickets))
					.build());
	}

	private RunLoops loopsWith(String items, ExecutionData data) {
		return loopsWith(Map.of("loop_1", items), data);
	}

	private RunLoops loopsWith(Map<String, String> items, ExecutionData data) {
		return loopsOf(items.entrySet()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, loop -> readyItems(loop.getKey(), loop.getValue(), 1))), data);
	}

	private RunLoops loopsOf(Map<String, ReadyItems> items, ExecutionData data) {
		return new RunLoops(CalculationFixture.calculation(), CalculationFixture.DEFAULT_LIMITS, items, data, stop);
	}

	private static ReadyItems readyItems(String loop, String items, int concurrency) {
		return new ReadyItems.OfExpression(CalculationFixture.prepared(items), "/draft/nodes/" + loop + "/items",
				concurrency);
	}

	private static ValueAnswer ask(ExecutionData data, String reader, List<Integer> rounds, String reference) {
		return data.viewOf(reader, rounds).answer(new ReferenceValue(RunFixture.read(reference)));
	}

	private static ReportedError singleErrorOf(LoopStart start) {
		List<ReportedError> errors = assertInstanceOf(LoopStart.Failed.class, start).errors();
		assertEquals(1, errors.size(), "the number of the errors");
		return errors.getFirst();
	}

}
