package io.opencelium.execution.data;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationError;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

/**
 * The execution data of a run gives a calculation its values. The run knows each reference from the prepared expressions
 * of its nodes. The order of its nodes:
 * <pre>
 * getUser_1, getText_1, large_1
 * if_1       then: skipped_1
 * loop_1     updateUser_1
 * reader_1
 * </pre>
 * {@code getUser_1} got {@link #USER}, {@code getText_1} got a text that is no JSON, {@code large_1} got a body of 2 MB
 * with a limit of 1 MB, and {@code skipped_1} did not execute. The global variable {@code limit} is 50. The connector of
 * {@code reader_1} has the public item {@code url}, and the field {@code note} of the user is a text with its name.
 */
class ExecutionDataCalculationTest {

	private static final PathLimits LIMITS = new PathLimits(1, 5, 1000);

	private static final String USER = "{\"name\": \"Anna\", \"tags\": null, \"active\": true, \"note\": \"{url}\"}";

	private static final String READER = "reader_1";

	private static final List<OrderEntry> ORDER = List.of(new Step("getUser_1"), new Step("getText_1"),
			new Step("large_1"), new If("if_1", List.of(new Step("skipped_1")), List.of()),
			new Loop("loop_1", List.of(new Step("updateUser_1"))), new Step(READER));

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	private final Calculation calculation = new Calculation();

	@AfterAll
	static void stopThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#getUser_1.rs.body.$.email} orElse 'none'                             ; "none"
			{#getUser_1.rs.body.$.tags} orElse 'none'                              ; "none"
			{#getUser_1.rs.body.$.name} orElse 'none'                              ; "Anna"
			{#getUser_1.rs.body.$.email?}                                          ; null
			{#getUser_1.rs.body.$.email} exists                                    ; false
			{#getUser_1.rs.body.$.tags} empty                                      ; true
			{#skipped_1.rs.body.$.id} orElse {#getUser_1.rs.status}                ; 200
			{#getUser_1.rs.body.$.active} && {#getUser_1.rs.body.$.name} exists    ; true
			{#global.limit} orElse 10                                              ; 50
			{#global.unknown} orElse 10                                            ; 10
			{url}                                                                  ; "https://cmdb.example.com"
			{token} orElse 'none'                                                  ; "none"
			""")
	void valueGivesItsResultWhenTheExecutionDataHasTheValues(String text, String json) {
		assertCalculated(json, valueInARun(text));
	}

	/** The kept values of a run do not change, and the text <code>{url}</code> of the response stays a text. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			concat('User ', {#getUser_1.rs.body.$.name}, ' ', {#global.limit})     ; "User Anna 50"
			lower({#getUser_1.rs.body.$.name})                                     ; "anna"
			lower({#getUser_1.rs.body.$.email} orElse 'NONE')                      ; "none"
			sum([{#global.limit}, {#getUser_1.rs.status}])                         ; 250
			first(compact([{#getUser_1.rs.body.$.tags}, {#getUser_1.rs.body.$.name}])) ; "Anna"
			length(entries({#getUser_1.rs.body.$}))                                ; 4
			first(entries({#getUser_1.rs.body.$}))                                 ; {"key":"name","value":"Anna"}
			concat('Get ', {#getUser_1.rs.body.$.note})                            ; "Get {url}"
			concat({#getUser_1.rs.body.$.note}, ' ', {url})                        ; "{url} https://cmdb.example.com"
			""")
	void valueGivesTheResultOfAFunctionWhenTheExecutionDataHasItsArguments(String text, String json) {
		assertCalculated(json, valueInARun(text));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#getUser_1.rs.body.$.email} && true                   ; NO_PLACE     ; 0
			true && {#skipped_1.rs.body.$.id}                      ; NOT_EXECUTED ; 8
			!{#getText_1.rs.body.$.id}                             ; NOT_READABLE ; 1
			[{#global.limit}, {#global.unknown}]                   ; NO_VARIABLE  ; 18
			{token}                                                ; NO_ITEM      ; 0
			{#getUser_1.rs.body.$.email} orElse {#webhook.body.$}  ; NO_PART      ; 36
			lower({#getUser_1.rs.body.$.email}) exists             ; NO_PLACE     ; 6
			concat('a', {#skipped_1.rs.body.$.id})                 ; NOT_EXECUTED ; 12
			""")
	void valueGivesTheReasonOfTheExecutionDataWhenAValueIsMissing(String text, MissingReason reason, int position) {
		assertMissing(reason, position, valueInARun(text));
	}

	@Test
	void valueGivesTheErrorOfTheLimitOnlyWhenItReadsTheBodyAboveTheLimit() {
		assertFailed(CalculationError.ABOVE_LIMIT, 0, valueInARun("{#large_1.rs.body.$.id} orElse 'none'"));
		assertFailed(CalculationError.ABOVE_LIMIT, 8, valueInARun("true && {#large_1.rs.body.$.id} exists"));
		assertCalculated("false", valueInARun("false && {#large_1.rs.body.$.id}"));
	}

	/** The rounds use 1 prepared expression, and the LOOP gets the list of its items from a calculation. */
	@Test
	void conditionGivesTheResultOfEachRoundWhenANodeIsInALoop() {
		PreparedExpression items = prepared("[{#getUser_1.rs.body.$}, null, {#getUser_1.rs.body.$.unknown?}]");
		PreparedExpression condition = prepared("{#loop_1.item.$.active} orElse false");
		RunFixture run = aRun(Map.of("loop_1", items, "updateUser_1", condition));

		CalculationResult<List<?>> elements = calculation.items(items, run.data().viewOf("loop_1", List.of()),
				DEFAULT_LIMITS);

		assertCalculated("[" + USER.replace(" ", "") + ",null,null]", elements);
		run.loopStarts("loop_1", List.of(), "[{\"active\": true}, null, {\"active\": false}]");
		assertCalculated("true", conditionInRound(0, condition, run));
		assertCalculated("false", conditionInRound(1, condition, run));
		assertCalculated("false", conditionInRound(2, condition, run));
	}

	/** The start of the run gets the references of another expression. */
	@Test
	void valueLetsTheErrorOfTheEnginePassWhenTheStartDidNotNameTheReference() {
		RunFixture run = aRun(Map.of(READER, prepared("{#getUser_1.rs.body.$.name}")));
		PreparedExpression other = prepared("{#getUser_1.rs.body.$.email} orElse 'none'");

		assertThrowsExactly(IllegalStateException.class,
				() -> calculation.value(other, run.data().viewOf(READER, List.of()), DEFAULT_LIMITS));
	}

	/** @return the result of the expression in the last node */
	private CalculationResult<Object> valueInARun(String text) {
		PreparedExpression expression = prepared(text);
		RunFixture run = aRun(Map.of(READER, expression));
		return calculation.value(expression, run.data().viewOf(READER, List.of()), DEFAULT_LIMITS);
	}

	private CalculationResult<Boolean> conditionInRound(int round, PreparedExpression condition, RunFixture run) {
		return calculation.condition(condition, run.data().viewOf("updateUser_1", List.of(round)), DEFAULT_LIMITS);
	}

	/** The nodes before {@code loop_1} have ended. */
	private RunFixture aRun(Map<String, PreparedExpression> expressions) {
		Map<String, List<WorkflowReference>> references = new HashMap<>();
		expressions.forEach((alias, expression) -> references.put(alias, expression.references()));
		RunStart start = new RunStart(LIMITS, ORDER, references, Map.of(), Optional.empty(), Map.of("limit", 50),
				Map.of(),
				Map.of(READER, Map.of("url", "https://cmdb.example.com")));
		return RunFixture.start(THREADS, start)
			.nodeEnds("getUser_1", json(USER))
			.nodeEnds("getText_1", ResponseFixture.ofType("text/plain", "no JSON"))
			.nodeEnds("large_1", ResponseFixture.jsonOfBytes(2 * MB))
			.readsEnd("skipped_1");
	}

}
