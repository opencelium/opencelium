package io.opencelium.execution.data;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_SCRIPTS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A node in a LOOP reads the data of its own rounds:
 * <ul>
 * <li>{@code item} gives the element of the current round with its JSON type and each digit, and {@code index} gives the
 * number of the round. The first round is 0.</li>
 * <li>A reference to a node in the same LOOP gives the result of that node in the current round, and the reason when the
 * node has no result in that round. A node in an inner LOOP also reads the current round of the outer LOOP.</li>
 * <li>An index in a path is the number of the current round. Such a path gives the same reasons and the same errors as
 * each other path.</li>
 * <li>The engine writes the start of a LOOP, the end of a round, the end of a LOOP, and the end of a node in its rounds
 * 1 time. A second write is an error of the engine, and the first result stays.</li>
 * </ul>
 * A script is a node in the LOOPs around it, and it adds no LOOP: it reads the data of its own rounds, and the nodes after
 * it have the same rounds as without it. The tests of the scripts use the order {@link RunFixture#ORDER_WITH_SCRIPTS}, and
 * each other test uses the order {@link RunFixture#ORDER_WITH_LOOPS}.
 */
class ExecutionDataRoundTest {

	private static final String ELEMENT = "{#loop_1.item.$}";

	private static final String CREATED_ID = "{#createCI_1.rs.body.$.id}";

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "round {0}")
	@CsvSource({ "0, 4711", "1, 4712", "2, 4713" })
	void answerGivesTheElementAndTheNumberOfTheOwnRoundWhenTheNodeIsInTheLoop(int round, String id) {
		RunFixture run = run(Map.of("createCI_1", List.of("{#loop_1.item.$.id}", "{#loop_1.index}")))
			.loopStarts("loop_1", List.of(), "[{\"id\": 4711}, {\"id\": 4712}, {\"id\": 4713}]");

		assertAll(() -> assertValue(id, run.ask("createCI_1", List.of(round), "{#loop_1.item.$.id}")),
				() -> assertValue(Integer.toString(round),
						run.ask("createCI_1", List.of(round), "{#loop_1.index}")));
	}

	@ParameterizedTest(name = "round {0}")
	@CsvSource(delimiter = '|', value = { "0 | {\"id\":4711}", "1 | \"eth1\"" })
	void answerGivesTheFullElementOfTheOwnRoundWhenTheReferenceHasNoPath(int round, String element) {
		RunFixture run = run(Map.of("createCI_1", List.of("{#loop_1.item}"))).loopStarts("loop_1", List.of(),
				"[{\"id\": 4711}, \"eth1\"]");

		assertValue(element, run.ask("createCI_1", List.of(round), "{#loop_1.item}"));
	}

	/** The element is the one of round 1, and round 0 has another element. */
	@ParameterizedTest(name = "{1} of {0}")
	@CsvSource(delimiter = '|',
			value = { "{\"id\": 4711, \"title\": \"Router\"} | $ | {\"id\":4711,\"title\":\"Router\"}",
					"[1, [2]] | $ | [1,[2]]", "\"4711\" | $ | \"4711\"", "null | $ | null", "true | $ | true",
					"12345678901234567890123 | $ | 12345678901234567890123", "{\"price\": 1.10} | $.price | 1.10",
					"{\"id\": null} | $.id | null",
					"{\"ports\": [{\"name\": \"eth0\"}, {\"name\": \"eth1\"}]} | $.ports[*].name | [\"eth0\",\"eth1\"]",
					"{\"ports\": []} | $.ports[*].name | []" })
	void answerGivesTheValueWithItsJsonTypeWhenTheReferenceReadsTheElement(String element, String path,
			String expected) {
		String reference = "{#loop_1.item." + path + "}";
		RunFixture run = run(Map.of("createCI_1", List.of(reference))).loopStarts("loop_1", List.of(),
				"[\"first\", " + element + "]");

		assertValue(expected, run.ask("createCI_1", List.of(1), reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"title\": \"Router\"}", "\"Router\"", "4711", "null", "[1]" })
	void answerGivesNoPlaceWhenTheElementHasNothingAtThePlace(String element) {
		RunFixture run = run(Map.of("createCI_1", List.of("{#loop_1.item.$.id}"))).loopStarts("loop_1", List.of(),
				"[" + element + "]");

		assertEquals(new Missing(MissingReason.NO_PLACE),
				run.ask("createCI_1", List.of(0), "{#loop_1.item.$.id}"));
	}

	/** The node ended in the 2 rounds before a node asks, so the answer cannot be the last result of the node. */
	@ParameterizedTest(name = "round {0}")
	@CsvSource({ "0, 201, /ci/101, 101", "1, 200, /ci/102, 102" })
	void answerGivesTheResponseOfTheOwnRoundWhenTheNodeEndedInEachRound(int round, String status, String location,
			String id) {
		String locationHeader = "{#createCI_1.rs.header.$.Location}";
		RunFixture run = run(Map.of("closeCI_1", List.of("{#createCI_1.rs.status}", locationHeader, CREATED_ID)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), created(201, 101))
			.nodeEnds("createCI_1", List.of(1), created(200, 102));

		assertAll(() -> assertValue(status, run.ask("closeCI_1", List.of(round), "{#createCI_1.rs.status}")),
				() -> assertValue("\"" + location + "\"", run.ask("closeCI_1", List.of(round), locationHeader)),
				() -> assertValue(id, run.ask("closeCI_1", List.of(round), CREATED_ID)));
	}

	/** The condition of the IF is true only in round 0. */
	@Test
	void answerGivesNotExecutedWhenTheNodeExecutedOnlyInAnotherRound() {
		String reference = "{#updateCI_1.rs.body.$.id}";
		RunFixture run = run(Map.of("closeCI_1", List.of(reference))).loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("updateCI_1", List.of(0), json("{\"id\": 101}"))
			.readsEnd("updateCI_1", List.of(1));

		assertAll(() -> assertValue("101", run.ask("closeCI_1", List.of(0), reference)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED),
						run.ask("closeCI_1", List.of(1), reference)));
	}

	/** The scripts are before the LOOP, in it and in the inner LOOP. */
	@Test
	void answerGivesTheDataOfTheOwnRoundWhenTheReaderIsAScript() {
		String names = "{#getCIs_1.rs.body.$.names}";
		RunFixture run = runWithScripts(Map.of("script_1", List.of(names), "script_2",
				List.of("{#loop_1.item.$.id}", "{#loop_1.index}", CREATED_ID), "script_3",
				List.of("{#loop_1.index}", "{#loop_2.item.$}", CREATED_ID)))
			.nodeEnds("getCIs_1", json("{\"names\": [\"Router\"]}"))
			.loopStarts("loop_1", List.of(), "[{\"id\": 4711}, {\"id\": 4712}]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"))
			.loopStarts("loop_2", List.of(1), "[\"eth0\", \"eth1\"]");

		assertAll(() -> assertValue("[\"Router\"]", run.ask("script_1", names)),
				() -> assertValue("4711", run.ask("script_2", List.of(0), "{#loop_1.item.$.id}")),
				() -> assertValue("4712", run.ask("script_2", List.of(1), "{#loop_1.item.$.id}")),
				() -> assertValue("1", run.ask("script_2", List.of(1), "{#loop_1.index}")),
				() -> assertValue("102", run.ask("script_2", List.of(1), CREATED_ID)),
				() -> assertValue("1", run.ask("script_3", List.of(1, 0), "{#loop_1.index}")),
				() -> assertValue("\"eth1\"", run.ask("script_3", List.of(1, 1), "{#loop_2.item.$}")),
				() -> assertValue("102", run.ask("script_3", List.of(1, 0), CREATED_ID)));
	}

	/** The readers are after a script: in the same LOOP, and outside each LOOP. */
	@Test
	void answerGivesTheDataOfTheOwnRoundWhenAScriptIsBeforeTheReader() {
		RunFixture run = runWithScripts(
				Map.of("closeCI_1", List.of(CREATED_ID), "reader_1", List.of("{#createCI_1[*].rs.body.$.id}")))
			.readsEnd("script_1")
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"))
			.readsEnd("script_2", List.of(0))
			.readsEnd("script_2", List.of(1));
		assertAll(() -> assertValue("101", run.ask("closeCI_1", List.of(0), CREATED_ID)),
				() -> assertValue("102", run.ask("closeCI_1", List.of(1), CREATED_ID)));

		run.roundEnds("loop_1", List.of(0)).roundEnds("loop_1", List.of(1)).loopEnds("loop_1", List.of());

		assertValue("[101,102]", run.ask("{#createCI_1[*].rs.body.$.id}"));
	}

	/** The reader is in the LOOP. The first script is in the same LOOP, and the second one is before the LOOP. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#script_2.result}", "{#script_2.result.$.id}",
			"{#script_2.result.$.names[{#loop_1.index}]}", "{#script_1.result.$.names[{#loop_1.index}]}" })
	void answerGivesNotExecutedInEachRoundWhenTheScriptOfTheReferenceHasNoResult(String reference) {
		RunFixture run = runWithScripts(Map.of("closeCI_1", List.of(reference))).readsEnd("script_1")
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.readsEnd("script_2", List.of(0));

		assertAll(
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("closeCI_1", List.of(0), reference)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("closeCI_1", List.of(1), reference)));
	}

	/**
	 * The list of the inner LOOP is a part of the element of the outer LOOP. The columns are the round of the outer
	 * LOOP, the round of the inner LOOP, and the answers for the node in the 2 LOOPs.
	 */
	@ParameterizedTest(name = "round {1} of the inner LOOP in round {0} of the outer LOOP")
	@CsvSource(delimiter = '|',
			value = { "0 | 0 | \"Router\" | 101 | \"eth0\" | 1", "0 | 1 | \"Router\" | 101 | \"eth1\" | 2",
					"1 | 0 | \"Switch\" | 102 | \"ge0\" | 3", "1 | 1 | \"Switch\" | 102 | \"ge1\" | 4" })
	void answerGivesTheDataOfTheTwoRoundsWhenTheNodeIsInALoopInALoop(int outer, int inner, String title,
			String createdId, String port, String portId) {
		List<Integer> rounds = List.of(outer, inner);
		String portIdReference = "{#createPort_1.rs.body.$.id}";
		RunFixture run = run(Map.of("loop_2", List.of("{#loop_1.item.$.ports}"), "checkPort_1",
				List.of("{#loop_1.item.$.title}", "{#loop_1.index}", CREATED_ID, "{#loop_2.item.$}",
						"{#loop_2.index}", portIdReference)))
			.loopStarts("loop_1", List.of(), """
					[{"title": "Router", "ports": ["eth0", "eth1"]}, {"title": "Switch", "ports": ["ge0", "ge1"]}]""")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"));
		run.loopStarts("loop_2", List.of(0), portsOfRound(run, 0))
			.loopStarts("loop_2", List.of(1), portsOfRound(run, 1))
			.nodeEnds("createPort_1", List.of(0, 0), json("{\"id\": 1}"))
			.nodeEnds("createPort_1", List.of(0, 1), json("{\"id\": 2}"))
			.nodeEnds("createPort_1", List.of(1, 0), json("{\"id\": 3}"))
			.nodeEnds("createPort_1", List.of(1, 1), json("{\"id\": 4}"));

		assertAll(() -> assertValue(title, run.ask("checkPort_1", rounds, "{#loop_1.item.$.title}")),
				() -> assertValue(Integer.toString(outer), run.ask("checkPort_1", rounds, "{#loop_1.index}")),
				() -> assertValue(createdId, run.ask("checkPort_1", rounds, CREATED_ID)),
				() -> assertValue(port, run.ask("checkPort_1", rounds, "{#loop_2.item.$}")),
				() -> assertValue(Integer.toString(inner), run.ask("checkPort_1", rounds, "{#loop_2.index}")),
				() -> assertValue(portId, run.ask("checkPort_1", rounds, portIdReference)));
	}

	private static List<?> portsOfRound(RunFixture run, int round) {
		return assertInstanceOf(List.class,
				assertInstanceOf(Value.class, run.ask("loop_2", List.of(round), "{#loop_1.item.$.ports}")).value());
	}

	/** The reader is in round 1 of the outer LOOP and in round 0 of the inner LOOP. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsWithAnIndex")
	void answerGivesThePlaceWithTheNumberOfTheRoundWhenThePathHasAnIndex(String reference, String expected) {
		RunFixture run = run(Map.of("checkPort_1", List.of(reference))).nodeEnds("getCIs_1", json("""
				{"names": ["Router", "Switch"], "ports": [["eth0", "eth1"], ["ge0", "ge1"]],
				 "{#loop_1.index}": ["a", "b"]}"""))
			.loopStarts("loop_1", List.of(), "[{\"ports\": [10, 11]}, {\"ports\": [12, 13]}]")
			.nodeEnds("createCI_1", List.of(0), json("{\"ids\": [101, 102]}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"ids\": [103, 104]}"))
			.loopStarts("loop_2", List.of(1), "[12, 13]");

		assertValue(expected, run.ask("checkPort_1", List.of(1, 0), reference));
	}

	/** The last path has the text of an index as a name in quotes, which is no index. */
	static Stream<Arguments> pathsWithAnIndex() {
		return Stream.of(arguments("{#getCIs_1.rs.body.$.names[{#loop_1.index}]}", "\"Switch\""),
				arguments("{#getCIs_1.rs.body.$.ports[{#loop_1.index}][{#loop_2.index}]}", "\"ge0\""),
				arguments("{#getCIs_1.rs.body.$.ports[{#loop_2.index}][{#loop_1.index}]}", "\"eth1\""),
				arguments("{#getCIs_1.rs.body.$.ports[*][{#loop_1.index}]}", "[\"eth1\",\"ge1\"]"),
				arguments("{#createCI_1.rs.body.$.ids[{#loop_2.index}]}", "103"),
				arguments("{#loop_1.item.$.ports[{#loop_2.index}]}", "12"),
				arguments("{#getCIs_1.rs.body.$['{#loop_1.index}'][{#loop_1.index}]}", "\"b\""));
	}

	/** The reader is in round 1. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesWithoutThePlace")
	void answerGivesTheReasonWhenAPathWithAnIndexFindsNoValue(MissingReason reason, ReceivedResponse response) {
		String reference = "{#getCIs_1.rs.body.$.names[{#loop_1.index}]}";
		RunFixture run = run(Map.of("createCI_1", List.of(reference))).nodeEnds("getCIs_1", response)
			.loopStarts("loop_1", List.of(), "[1, 2]");

		assertEquals(new Missing(reason), run.ask("createCI_1", List.of(1), reference));
	}

	static Stream<Arguments> responsesWithoutThePlace() {
		return Stream.of(arguments(MissingReason.NO_PLACE, json("{\"names\": [\"Router\"]}")),
				arguments(MissingReason.NO_PLACE, json("\"Router\"")),
				arguments(MissingReason.NO_PART, ResponseFixture.withoutBody()),
				arguments(MissingReason.NOT_READABLE,
						ResponseFixture.ofType("application/xml", "<names>Router</names>")));
	}

	@Test
	void answerGivesNotExecutedWhenAPathWithAnIndexReadsANodeWithoutAResponse() {
		String reference = "{#getCIs_1.rs.body.$.names[{#loop_1.index}]}";
		RunFixture run = run(Map.of("createCI_1", List.of(reference))).nodeEndsWithoutResponse("getCIs_1")
			.loopStarts("loop_1", List.of(), "[1]");

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("createCI_1", List.of(0), reference));
	}

	@Test
	void answerNamesTheSizeLimitWhenAPathWithAnIndexReadsABodyAboveIt() {
		String reference = "{#getCIs_1.rs.body.$.names[{#loop_1.index}]}";
		RunFixture run = RunFixture
			.start(THREADS, new PathLimits(1, 5, 1000), ORDER_WITH_LOOPS, Map.of("createCI_1", List.of(reference)))
			.nodeEnds("getCIs_1", ResponseFixture.jsonOfBytes(MB + 1))
			.loopStarts("loop_1", List.of(), "[1]");

		assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask("createCI_1", List.of(0), reference));
	}

	/**
	 * Each read of the clock moves it by 10 ms, so the path reaches 5 seconds in a short real time. The path does not end
	 * on 500 arrays, each in the array before it.
	 */
	@Test
	@Timeout(30)
	void answerNamesTheTimeLimitWhenThePathOfAnElementNeedsMoreTime() {
		String reference = "{#loop_1.item." + ResponseFixture.ENDLESS_PATH + "}";
		AtomicLong now = new AtomicLong();
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L,
					() -> now.addAndGet(Duration.ofMillis(10).toNanos()));
			RunFixture run = RunFixture
				.start(threads, DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("createCI_1", List.of(reference)))
				.loopStarts("loop_1", List.of(), "[" + "[".repeat(500) + "]".repeat(500) + "]");

			assertEquals(new AboveLimit(ExceededLimit.TIME), run.ask("createCI_1", List.of(0), reference));
		}
	}

	/**
	 * The list of a path adds 1 level to a body with 1,000 levels, and the list of the rounds adds 1 more. So an element
	 * of a LOOP can have more levels than a body: 1,100 levels or less.
	 */
	@Test
	void answerGivesTheElementWhenItHasMoreLevelsThanABody() {
		RunFixture run = run(Map.of("createCI_1", List.of(ELEMENT))).loopStarts("loop_1", List.of(),
				List.of(arraysAroundAText(1100)));

		Object value = assertInstanceOf(Value.class, run.ask("createCI_1", List.of(0), ELEMENT)).value();
		int levels = 0;
		while (value instanceof List<?> array) {
			value = array.getFirst();
			levels++;
		}
		assertEquals(1100, levels);
		assertEquals("deep", value);
	}

	/** The levels of a kept value have a limit, because the run reads and writes each level with more stack. */
	@Test
	void answerNamesTheLevelLimitOnlyForTheElementWithMoreLevelsThanAKeptValueCanHave() {
		RunFixture run = run(Map.of("createCI_1", List.of(ELEMENT))).loopStarts("loop_1", List.of(),
				List.of(arraysAroundAText(1101), "flat"));

		assertAll(
				() -> assertEquals(new AboveLimit(ExceededLimit.LEVELS), run.ask("createCI_1", List.of(0), ELEMENT)),
				() -> assertValue("\"flat\"", run.ask("createCI_1", List.of(1), ELEMENT)));
	}

	@Test
	void loopStartedThrowsIllegalStateExceptionAndKeepsTheListWhenTheLoopStarted() {
		RunFixture run = run(Map.of("createCI_1", List.of(ELEMENT))).loopStarts("loop_1", List.of(), "[1, 2]");

		assertThrows(IllegalStateException.class, () -> run.loopStarts("loop_1", List.of(), "[3]"));

		assertAll(() -> assertValue("1", run.ask("createCI_1", List.of(0), ELEMENT)),
				() -> assertValue("2", run.ask("createCI_1", List.of(1), ELEMENT)));
	}

	@Test
	void nodeEndedThrowsIllegalStateExceptionOnlyWhenTheNodeEndedInTheSameRound() {
		RunFixture run = run(Map.of("closeCI_1", List.of(CREATED_ID))).loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"));

		assertThrows(IllegalStateException.class,
				() -> run.nodeEnds("createCI_1", List.of(0), json("{\"id\": 102}")));
		run.nodeEnds("createCI_1", List.of(1), json("{\"id\": 103}"));

		assertAll(() -> assertValue("101", run.ask("closeCI_1", List.of(0), CREATED_ID)),
				() -> assertValue("103", run.ask("closeCI_1", List.of(1), CREATED_ID)));
	}

	/** The end of the round ended the reads of each node in it, also of a node that the engine did not write. */
	@Test
	void nodeEndedThrowsIllegalStateExceptionAndKeepsNoResultWhenTheRoundOfTheNodeEnded() {
		String reference = "{#createCI_1[0].rs.body.$.id}";
		RunFixture run = run(Map.of("reader_1", List.of(reference))).loopStarts("loop_1", List.of(), "[1]")
			.roundEnds("loop_1", List.of(0));

		assertThrows(IllegalStateException.class,
				() -> run.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}")));
		run.loopEnds("loop_1", List.of());

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(reference));
	}

	@Test
	void roundEndedThrowsIllegalStateExceptionWhenTheRoundEnded() {
		RunFixture run = run(Map.of("createCI_1", List.of(ELEMENT))).loopStarts("loop_1", List.of(), "[1, 2]")
			.roundEnds("loop_1", List.of(0));

		assertThrows(IllegalStateException.class, () -> run.roundEnds("loop_1", List.of(0)));

		assertValue("2", run.ask("createCI_1", List.of(1), ELEMENT));
	}

	@Test
	void loopEndedThrowsIllegalStateExceptionWhenTheLoopEnded() {
		RunFixture run = run(Map.of("createCI_1", List.of(ELEMENT))).loopStarts("loop_1", List.of(), "[1]")
			.roundEnds("loop_1", List.of(0))
			.loopEnds("loop_1", List.of());

		assertThrows(IllegalStateException.class, () -> run.loopEnds("loop_1", List.of()));
	}

	/** @return a response with the status code, the header {@code Location} and the {@code id} of a new CI */
	private static ReceivedResponse created(int statusCode, int id) {
		return new ReceivedResponse(statusCode,
				Map.of("Content-Type", List.of("application/json"), "Location", List.of("/ci/" + id)),
				"{\"id\": " + id + "}");
	}

	/** @return a run with the references of each node; no LOOP has a round */
	private static RunFixture run(Map<String, List<String>> references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, references);
	}

	/** @return a run with the order of the scripts and the references of each node; no LOOP has a round */
	private static RunFixture runWithScripts(Map<String, List<String>> references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS, references);
	}

	/** @return the text {@code deep} in so many arrays, each in the array before it */
	private static Object arraysAroundAText(int levels) {
		Object value = "deep";
		for (int level = 0; level < levels; level++) {
			value = List.of(value);
		}
		return value;
	}

}
