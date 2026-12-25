package io.opencelium.execution.data;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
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
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A node after a LOOP selects the rounds of a node in the LOOP:
 * <ul>
 * <li>{@code [*]} gives a list with 1 value for each round, in the order of the rounds. A round with a missing value
 * gives {@code null}, and a LOOP with 0 rounds gives an empty list. A round with a value above a limit gives an error,
 * because an error is no missing value.</li>
 * <li>{@code [0]} and <code>[{#loop_3.index}]</code> give the value of 1 round, and {@code [-1]} gives the value of the
 * last round of the LOOP. When that round has no value, the answer is its reason, and not the value of another
 * round.</li>
 * <li>The reason is {@code no-round} when the LOOP does not have the round, and {@code not-executed} when the LOOP did
 * not execute. No LOOP has a round with a negative number other than {@code -1}.</li>
 * <li>With a LOOP in a LOOP, the first selector is the one of the outer LOOP. A node that is in the outer LOOP too has
 * only the selector of the inner LOOP, and it reads its own round of the outer LOOP.</li>
 * </ul>
 * The same applies to the result of a script in a LOOP. The tests of the scripts use the order
 * {@link RunFixture#ORDER_WITH_SCRIPTS}, and no script has a result in them. Each other test uses the order
 * {@link RunFixture#ORDER_WITH_LOOPS}.
 */
class RoundSelectorTest {

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1[*].rs.body.$.id} | [101,102,103]", "{#createCI_1[0].rs.body.$.id} | 101",
					"{#createCI_1[1].rs.body.$.id} | 102", "{#createCI_1[-1].rs.body.$.id} | 103",
					"{#createCI_1[*].rs.status} | [201,200,202]", "{#createCI_1[-1].rs.status} | 202",
					"{#createCI_1[*].rs.header.$.Location} | [\"/ci/101\",\"/ci/102\",\"/ci/103\"]",
					"{#createCI_1[*].rs.body.$.price} | [1.10,\"1.10\",12345678901234567890123]",
					"{#createCI_1[*].rs.body.$.ports[*]} | [[\"eth0\",\"eth1\"],[],[\"eth2\"]]" })
	void answerGivesTheValuesOfTheSelectedRoundsWhenTheLoopEnded(String reference, String expected) {
		RunFixture run = run(reference).loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0),
					created(201, "{\"id\": 101, \"price\": 1.10, \"ports\": [\"eth0\", \"eth1\"]}", "/ci/101"))
			.nodeEnds("createCI_1", List.of(1),
					created(200, "{\"id\": 102, \"price\": \"1.10\", \"ports\": []}", "/ci/102"))
			.nodeEnds("createCI_1", List.of(2),
					created(202, "{\"id\": 103, \"price\": 12345678901234567890123, \"ports\": [\"eth2\"]}",
							"/ci/103"));
		endTheOuterLoop(run, 3);

		assertValue(expected, run.ask(reference));
	}

	/** Parallel rounds end in each order. */
	@ParameterizedTest(name = "the rounds end in the order {0}, {1}, {2}")
	@CsvSource({ "0, 1, 2", "2, 0, 1", "2, 1, 0" })
	void answerGivesTheValuesInTheOrderOfTheRoundsWhenTheRoundsEndInAnotherOrder(int first, int second, int third) {
		List<Integer> ids = List.of(101, 102, 103);
		RunFixture run = run("{#createCI_1[*].rs.body.$.id}", "{#createCI_1[-1].rs.body.$.id}")
			.loopStarts("loop_1", List.of(), "[1, 2, 3]");
		for (int round : List.of(first, second, third)) {
			run.nodeEnds("createCI_1", List.of(round), json("{\"id\": " + ids.get(round) + "}"))
				.roundEnds("loop_1", List.of(round));
		}
		run.loopEnds("loop_1", List.of());

		assertAll(() -> assertValue("[101,102,103]", run.ask("{#createCI_1[*].rs.body.$.id}")),
				() -> assertValue("103", run.ask("{#createCI_1[-1].rs.body.$.id}")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsWithoutAValue")
	void answerGivesNullInTheListAndTheReasonForTheRoundWhenARoundHasNoValue(String description,
			MissingReason reason, BiConsumer<RunFixture, List<Integer>> nodeEnds) {
		RunFixture run = run("{#createCI_1[*].rs.body.$.id}", "{#createCI_1[1].rs.body.$.id}")
			.loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"));
		nodeEnds.accept(run, List.of(1));
		run.nodeEnds("createCI_1", List.of(2), json("{\"id\": 103}"));
		endTheOuterLoop(run, 3);

		assertAll(() -> assertValue("[101,null,103]", run.ask("{#createCI_1[*].rs.body.$.id}")),
				() -> assertEquals(new Missing(reason), run.ask("{#createCI_1[1].rs.body.$.id}")));
	}

	/** The rounds before the last one have a value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("endsWithoutAValue")
	void answerGivesTheReasonOfTheLastRoundWhenTheLastRoundHasNoValue(String description, MissingReason reason,
			BiConsumer<RunFixture, List<Integer>> nodeEnds) {
		RunFixture run = run("{#createCI_1[*].rs.body.$.id}", "{#createCI_1[-1].rs.body.$.id}")
			.loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"));
		nodeEnds.accept(run, List.of(2));
		endTheOuterLoop(run, 3);

		assertAll(() -> assertValue("[101,102,null]", run.ask("{#createCI_1[*].rs.body.$.id}")),
				() -> assertEquals(new Missing(reason), run.ask("{#createCI_1[-1].rs.body.$.id}")));
	}

	/** Each way in which the node {@code createCI_1} has no {@code id} in a round. */
	static Stream<Arguments> endsWithoutAValue() {
		return Stream.of(
				end("the node did not execute", MissingReason.NOT_EXECUTED,
						(run, rounds) -> run.readsEnd("createCI_1", rounds)),
				end("the node got no response", MissingReason.NOT_EXECUTED,
						(run, rounds) -> run.nodeEndsWithoutResponse("createCI_1", rounds)),
				end("the response has no body", MissingReason.NO_PART,
						(run, rounds) -> run.nodeEnds("createCI_1", rounds, ResponseFixture.withoutBody())),
				end("the body is a text", MissingReason.NOT_READABLE,
						(run, rounds) -> run.nodeEnds("createCI_1", rounds,
								ResponseFixture.ofType("application/xml", "<id>4711</id>"))),
				end("the body has nothing at the place", MissingReason.NO_PLACE,
						(run, rounds) -> run.nodeEnds("createCI_1", rounds, json("{\"title\": \"Router\"}"))));
	}

	private static Arguments end(String description, MissingReason reason,
			BiConsumer<RunFixture, List<Integer>> nodeEnds) {
		return arguments(description, reason, nodeEnds);
	}

	/** In the list, a JSON {@code null} looks the same as a missing value. For 1 round, it is a value. */
	@Test
	void answerGivesTheValueNullWhenTheRoundHasAJsonNullAtThePlace() {
		RunFixture run = run("{#createCI_1[*].rs.body.$.id}", "{#createCI_1[0].rs.body.$.id}")
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": null}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"));
		endTheOuterLoop(run, 2);

		assertAll(() -> assertValue("[null,102]", run.ask("{#createCI_1[*].rs.body.$.id}")),
				() -> assertValue("null", run.ask("{#createCI_1[0].rs.body.$.id}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[3]", "[7]", "[2147483647]", "[-2]" })
	void answerGivesNoRoundWhenTheLoopHasThreeRoundsAndNotTheSelectedOne(String selector) {
		String reference = "{#createCI_1" + selector + ".rs.body.$.id}";
		RunFixture run = run(reference).loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"))
			.nodeEnds("createCI_1", List.of(2), json("{\"id\": 103}"));
		endTheOuterLoop(run, 3);

		assertEquals(new Missing(MissingReason.NO_ROUND), run.ask(reference));
	}

	@Test
	void answerGivesAnEmptyListAndNoRoundWhenTheLoopHasZeroRounds() {
		RunFixture run = run("{#createCI_1[*].rs.body.$.id}", "{#createPort_1[*][*].rs.body.$.id}",
				"{#createCI_1[0].rs.body.$.id}", "{#createCI_1[-1].rs.body.$.id}")
			.loopStarts("loop_1", List.of(), "[]")
			.loopEnds("loop_1", List.of());

		assertAll(() -> assertValue("[]", run.ask("{#createCI_1[*].rs.body.$.id}")),
				() -> assertValue("[]", run.ask("{#createPort_1[*][*].rs.body.$.id}")),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask("{#createCI_1[0].rs.body.$.id}")),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask("{#createCI_1[-1].rs.body.$.id}")));
	}

	/** The LOOP is in an IF whose condition is false, so it has no list and no round. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[*]", "[0]", "[-1]" })
	void answerGivesNotExecutedWhenTheLoopDidNotExecute(String selector) {
		String reference = "{#report_1" + selector + ".rs.body.$.id}";
		RunFixture run = run(reference).readsEnd("loop_3", List.of());

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "[*][*] | [[1,2],[],null,[3,null,5]]", "[*][0] | [1,null,null,3]", "[*][-1] | [2,null,null,5]",
					"[0][*] | [1,2]", "[1][*] | []", "[-1][*] | [3,null,5]", "[0][1] | 2", "[0][-1] | 2",
					"[-1][-1] | 5" })
	void answerGivesTheValuesOfTheTwoSelectorsWhenTheNodeIsInALoopInALoop(String selectors, String expected) {
		String reference = "{#createPort_1" + selectors + ".rs.body.$.id}";

		assertValue(expected, runWithInnerLoops(reference).ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "[4][*] | NO_ROUND", "[4][0] | NO_ROUND", "[0][2] | NO_ROUND", "[0][-2] | NO_ROUND",
					"[1][0] | NO_ROUND", "[1][-1] | NO_ROUND", "[2][*] | NOT_EXECUTED", "[2][0] | NOT_EXECUTED",
					"[3][1] | NOT_EXECUTED" })
	void answerGivesTheReasonOfTheTwoSelectorsWhenALoopInALoopHasNoValue(String selectors, MissingReason reason) {
		String reference = "{#createPort_1" + selectors + ".rs.body.$.id}";

		assertEquals(new Missing(reason), runWithInnerLoops(reference).ask(reference));
	}

	/**
	 * The outer LOOP has 4 rounds, and the inner LOOP has other rounds in each of them: 2 rounds in round 0, and 0 rounds
	 * in round 1. It did not execute in round 2, because the condition of its IF is false there. It has 3 rounds in round
	 * 3, and its node did not execute in the second one of them.
	 */
	private static RunFixture runWithInnerLoops(String reference) {
		RunFixture run = run(reference).loopStarts("loop_1", List.of(), "[1, 2, 3, 4]")
			.loopStarts("loop_2", List.of(0), "[1, 2]")
			.nodeEnds("createPort_1", List.of(0, 0), json("{\"id\": 1}"))
			.nodeEnds("createPort_1", List.of(0, 1), json("{\"id\": 2}"))
			.loopStarts("loop_2", List.of(1), "[]")
			.readsEnd("loop_2", List.of(2))
			.loopStarts("loop_2", List.of(3), "[1, 2, 3]")
			.nodeEnds("createPort_1", List.of(3, 0), json("{\"id\": 3}"))
			.readsEnd("createPort_1", List.of(3, 1))
			.nodeEnds("createPort_1", List.of(3, 2), json("{\"id\": 5}"));
		endTheInnerLoop(run, 0, 2);
		endTheInnerLoop(run, 1, 0);
		endTheInnerLoop(run, 3, 3);
		endTheOuterLoop(run, 4);
		return run;
	}

	@Test
	void answerGivesTheInnerRoundsOfTheOwnOuterRoundWhenTheReaderIsInTheOuterLoop() {
		String each = "{#createPort_1[*].rs.body.$.id}";
		String last = "{#createPort_1[-1].rs.body.$.id}";
		RunFixture run = start(DEFAULT_LIMITS, Map.of("closeCI_1", List.of(each, last)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.loopStarts("loop_2", List.of(0), "[1, 2]")
			.loopStarts("loop_2", List.of(1), "[1]")
			.nodeEnds("createPort_1", List.of(0, 0), json("{\"id\": 1}"))
			.nodeEnds("createPort_1", List.of(0, 1), json("{\"id\": 2}"))
			.nodeEnds("createPort_1", List.of(1, 0), json("{\"id\": 3}"));
		endTheInnerLoop(run, 0, 2);
		endTheInnerLoop(run, 1, 1);

		assertAll(() -> assertValue("[1,2]", run.ask("closeCI_1", List.of(0), each)),
				() -> assertValue("2", run.ask("closeCI_1", List.of(0), last)),
				() -> assertValue("[3]", run.ask("closeCI_1", List.of(1), each)),
				() -> assertValue("3", run.ask("closeCI_1", List.of(1), last)));
	}

	/** The first LOOP has 2 rounds, and the LOOP of the reader has 3 rounds. */
	@Test
	void answerGivesTheRoundWithTheNumberOfTheCurrentRoundWhenTheSelectorIsAnIndex() {
		String reference = "{#createCI_1[{#loop_3.index}].rs.body.$.id}";
		RunFixture run = start(DEFAULT_LIMITS, Map.of("report_1", List.of(reference)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"id\": 102}"));
		endTheOuterLoop(run, 2);
		run.loopStarts("loop_3", List.of(), "[1, 2, 3]");

		assertAll(() -> assertValue("101", run.ask("report_1", List.of(0), reference)),
				() -> assertValue("102", run.ask("report_1", List.of(1), reference)),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND),
						run.ask("report_1", List.of(2), reference)));
	}

	/** The reader is in round 1 of its LOOP. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("referencesWithAnIndexAndASelector")
	void answerGivesTheValuesOfAllSelectorsWhenAReferenceHasAnIndexAndAnotherSelector(String reference,
			String expected) {
		RunFixture run = start(DEFAULT_LIMITS, Map.of("report_1", List.of(reference)))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"names\": [\"a\", \"b\"]}"))
			.nodeEnds("createCI_1", List.of(1), json("{\"names\": [\"c\"]}"))
			.loopStarts("loop_2", List.of(0), "[1, 2]")
			.loopStarts("loop_2", List.of(1), "[1]")
			.nodeEnds("createPort_1", List.of(0, 0), json("{\"id\": 1}"))
			.nodeEnds("createPort_1", List.of(0, 1), json("{\"id\": 2}"))
			.nodeEnds("createPort_1", List.of(1, 0), json("{\"id\": 3}"));
		endTheInnerLoop(run, 0, 2);
		endTheInnerLoop(run, 1, 1);
		endTheOuterLoop(run, 2);
		run.loopStarts("loop_3", List.of(), "[1, 2]");

		assertValue(expected, run.ask("report_1", List.of(1), reference));
	}

	/** An index in the path has the same number as an index in a selector. */
	static Stream<Arguments> referencesWithAnIndexAndASelector() {
		return Stream.of(arguments("{#createPort_1[{#loop_3.index}][*].rs.body.$.id}", "[3]"),
				arguments("{#createPort_1[*][{#loop_3.index}].rs.body.$.id}", "[2,null]"),
				arguments("{#createPort_1[{#loop_3.index}][0].rs.body.$.id}", "3"),
				arguments("{#createCI_1[*].rs.body.$.names[{#loop_3.index}]}", "[\"b\",null]"),
				arguments("{#createCI_1[0].rs.body.$.names[{#loop_3.index}]}", "\"b\""));
	}

	@Test
	void answerGivesNullForEachRoundAndTheReasonForOneRoundWhenAScriptHasNoResult() {
		RunFixture run = runWithScripts("reader_1", "{#script_2[*].result}", "{#script_2[*].result.$.id}",
				"{#script_2[1].result.$.id}", "{#script_2[-1].result}", "{#script_2[3].result}", "{#script_2[-2].result}")
			.loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.readsEnd("script_2", List.of(0))
			.readsEnd("script_2", List.of(1))
			.readsEnd("script_2", List.of(2));
		endTheOuterLoop(run, 3);

		assertAll(() -> assertValue("[null,null,null]", run.ask("{#script_2[*].result}")),
				() -> assertValue("[null,null,null]", run.ask("{#script_2[*].result.$.id}")),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#script_2[1].result.$.id}")),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#script_2[-1].result}")),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask("{#script_2[3].result}")),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask("{#script_2[-2].result}")));
	}

	@Test
	void answerGivesAnEmptyListAndNoRoundWhenTheLoopOfAScriptHasZeroRounds() {
		RunFixture run = runWithScripts("reader_1", "{#script_2[*].result}", "{#script_3[*][*].result}",
				"{#script_2[0].result}")
			.loopStarts("loop_1", List.of(), "[]")
			.loopEnds("loop_1", List.of());

		assertAll(() -> assertValue("[]", run.ask("{#script_2[*].result}")),
				() -> assertValue("[]", run.ask("{#script_3[*][*].result}")),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask("{#script_2[0].result}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[*]", "[0]", "[-1]" })
	void answerGivesNotExecutedWhenTheLoopOfAScriptDidNotExecute(String selector) {
		String reference = "{#script_2" + selector + ".result.$.id}";
		RunFixture run = runWithScripts("reader_1", reference).readsEnd("loop_1", List.of());

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = { "[*][*] | [[null,null],[],null]", "[*][0] | [null,null,null]",
			"[0][*] | [null,null]", "[1][*] | []" })
	void answerGivesTheListOfTheTwoSelectorsWhenAScriptIsInALoopInALoop(String selectors, String expected) {
		String reference = "{#script_3" + selectors + ".result.$.id}";

		assertValue(expected, runWithInnerLoopsOfAScript(reference).ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = { "[3][*] | NO_ROUND", "[0][2] | NO_ROUND", "[1][0] | NO_ROUND",
			"[0][1] | NOT_EXECUTED", "[2][*] | NOT_EXECUTED" })
	void answerGivesTheReasonOfTheTwoSelectorsWhenAScriptIsInALoopInALoop(String selectors, MissingReason reason) {
		String reference = "{#script_3" + selectors + ".result.$.id}";

		assertEquals(new Missing(reason), runWithInnerLoopsOfAScript(reference).ask(reference));
	}

	/**
	 * The outer LOOP has 3 rounds. The inner LOOP has 2 rounds in round 0 and 0 rounds in round 1, and it did not execute in
	 * round 2.
	 */
	private static RunFixture runWithInnerLoopsOfAScript(String reference) {
		RunFixture run = runWithScripts("reader_1", reference).loopStarts("loop_1", List.of(), "[1, 2, 3]")
			.loopStarts("loop_2", List.of(0), "[1, 2]")
			.loopStarts("loop_2", List.of(1), "[]")
			.readsEnd("loop_2", List.of(2));
		endTheInnerLoop(run, 0, 2);
		endTheInnerLoop(run, 1, 0);
		endTheOuterLoop(run, 3);
		return run;
	}

	@Test
	void answerGivesTheInnerRoundsOfTheOwnOuterRoundWhenTheReaderOfAScriptIsInTheOuterLoop() {
		String each = "{#script_3[*].result}";
		RunFixture run = runWithScripts("closeCI_1", each).loopStarts("loop_1", List.of(), "[1, 2]")
			.loopStarts("loop_2", List.of(0), "[1, 2]")
			.loopStarts("loop_2", List.of(1), "[1]");
		endTheInnerLoop(run, 0, 2);
		endTheInnerLoop(run, 1, 1);

		assertAll(() -> assertValue("[null,null]", run.ask("closeCI_1", List.of(0), each)),
				() -> assertValue("[null]", run.ask("closeCI_1", List.of(1), each)));
	}

	/** The LOOP of the script has 2 rounds, and the LOOP of the reader has 3 rounds. */
	@Test
	void answerGivesTheReasonOfTheCurrentRoundWhenTheSelectorOfAScriptIsAnIndex() {
		String reference = "{#script_2[{#loop_3.index}].result}";
		RunFixture run = runWithScripts("report_1", reference).loopStarts("loop_1", List.of(), "[1, 2]");
		endTheOuterLoop(run, 2);
		run.loopStarts("loop_3", List.of(), "[1, 2, 3]");

		assertAll(
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("report_1", List.of(1), reference)),
				() -> assertEquals(new Missing(MissingReason.NO_ROUND), run.ask("report_1", List.of(2), reference)));
	}

	/** Only the body of round 1 is above the limit of 1 MB. */
	@Test
	void answerNamesTheLimitOnlyWhenASelectedRoundIsAboveIt() {
		RunFixture run = start(new PathLimits(1, 5, 1000),
				Map.of("reader_1",
						List.of("{#createCI_1[*].rs.body.$.id}", "{#createCI_1[0].rs.body.$.id}",
								"{#createCI_1[1].rs.body.$.id}")))
			.loopStarts("loop_1", List.of(), "[1, 2]")
			.nodeEnds("createCI_1", List.of(0), json("{\"id\": 101}"))
			.nodeEnds("createCI_1", List.of(1), ResponseFixture.jsonOfBytes(MB + 1));
		endTheOuterLoop(run, 2);

		assertAll(
				() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE),
						run.ask("{#createCI_1[*].rs.body.$.id}")),
				() -> assertValue("101", run.ask("{#createCI_1[0].rs.body.$.id}")),
				() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE),
						run.ask("{#createCI_1[1].rs.body.$.id}")));
	}

	/**
	 * Each read of the clock moves it by 10 ms. The body of each round has a long text, so a thread of the pool reads the
	 * kept value in the time limit. 1 round needs less than the 5 seconds, and the 600 rounds together need more.
	 */
	@Test
	@Timeout(60)
	void answerNamesTheTimeLimitWhenAllRoundsTogetherNeedMoreTime() {
		String each = "{#createCI_1[*].rs.body.$.name}";
		String first = "{#createCI_1[0].rs.body.$.name}";
		String name = "n".repeat(10_001);
		int rounds = 600;
		AtomicLong now = new AtomicLong();
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L,
					() -> now.addAndGet(Duration.ofMillis(10).toNanos()));
			RunFixture run = RunFixture
				.start(threads, DEFAULT_LIMITS, ORDER_WITH_LOOPS, Map.of("reader_1", List.of(each, first)))
				.loopStarts("loop_1", List.of(), Collections.nCopies(rounds, "element"));
			for (int round = 0; round < rounds; round++) {
				run.nodeEnds("createCI_1", List.of(round), json("{\"name\": \"" + name + "\"}"));
			}
			endTheOuterLoop(run, rounds);

			assertAll(() -> assertValue("\"" + name + "\"", run.ask(first)),
					() -> assertEquals(new AboveLimit(ExceededLimit.TIME), run.ask(each)));
		}
	}

	/** The engine writes the end of each round of {@code loop_1}, and then the end of the LOOP. */
	private static void endTheOuterLoop(RunFixture run, int rounds) {
		for (int round = 0; round < rounds; round++) {
			run.roundEnds("loop_1", List.of(round));
		}
		run.loopEnds("loop_1", List.of());
	}

	/** The engine writes the end of each round of {@code loop_2} in 1 round of {@code loop_1}, and then its end. */
	private static void endTheInnerLoop(RunFixture run, int outerRound, int rounds) {
		for (int round = 0; round < rounds; round++) {
			run.roundEnds("loop_2", List.of(outerRound, round));
		}
		run.loopEnds("loop_2", List.of(outerRound));
	}

	private static ReceivedResponse created(int statusCode, String body, String location) {
		return new ReceivedResponse(statusCode,
				Map.of("Content-Type", List.of("application/json"), "Location", List.of(location)), body);
	}

	/** @return a run whose last node has the references */
	private static RunFixture run(String... references) {
		return start(DEFAULT_LIMITS, Map.of("reader_1", List.of(references)));
	}

	/** @return a run with the order of the scripts, in which only the reader has references */
	private static RunFixture runWithScripts(String reader, String... references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS, Map.of(reader, List.of(references)));
	}

	private static RunFixture start(PathLimits limits, Map<String, List<String>> references) {
		return RunFixture.start(THREADS, limits, ORDER_WITH_LOOPS, references);
	}

}
