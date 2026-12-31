package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ID;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.TITLE;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.elements;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.threadsWithoutMemoryForElements;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ticket;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.ticketWithoutTitle;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.withElementForm;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.withoutASourceList;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.fill;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.RunStartFixture.aStart;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// `ID` and `TITLE` in a body are the 2 references.
class NodeElementErrorTest {

	private static final String ALIAS = "createTickets_1";

	private static final List<Integer> ROUND = List.of(37);

	private static final String BODY = "/draft/nodes/createTickets_1/request/body";

	private static final String ID_AND_TITLE = "{ \"tickets\": [ { \"id\": \"ID\", \"title\": \"TITLE\" } ] }";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void fillGivesTheNumberOfTheElementWhenTheSecondElementHasNoTitle() {
		NodeFillResult result = fillEach(ID_AND_TITLE, ticket(1, "Router"), ticketWithoutTitle(2), ticket(3, "Phone"));

		assertErrors(List.of(missing("/tickets/0/title", MissingReason.NO_PLACE, null, 1)), result);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("entriesWithAnIncorrectValue")
	void fillGivesTheErrorOfTheFieldWithTheNumberOfTheElementWhenAValueIsIncorrect(String entry, ValueAnswer title,
			NodeError expected) {
		NodeFillResult result = fillEach("{ \"tickets\": [ " + entry + " ] }", ticket(1, "Router"),
				ticket(2, "Printer").withAnswer(TITLE, title), ticket(3, "Phone"));

		assertErrors(List.of(expected), result);
	}

	static Stream<Arguments> entriesWithAnIncorrectValue() {
		ValueAnswer notExecuted = new ValueAnswer.Missing(MissingReason.NOT_EXECUTED);
		ValueAnswer aboveLimit = new ValueAnswer.AboveLimit(ExceededLimit.TIME);
		ValueAnswer list = new ValueAnswer.Value(List.of(HIDDEN), false);
		String expression = "/tickets/0/$oc_expr";
		return Stream.of(
				arguments("\"TITLE\"", notExecuted, missing("/tickets/0", MissingReason.NOT_EXECUTED, null, 1)),
				arguments("{ \"note\": \"Ticket ID: TITLE\" }", notExecuted,
						missing("/tickets/0/note", MissingReason.NOT_EXECUTED, null, 1)),
				arguments("{ \"notes\": [ 7, { \"text\": \"TITLE\" } ] }", notExecuted,
						missing("/tickets/0/notes/1/text", MissingReason.NOT_EXECUTED, null, 1)),
				arguments("{ \"title\": \"TITLE\" }", aboveLimit,
						error("/tickets/0/title", NodeErrorCode.ABOVE_LIMIT, null, null, 1)),
				arguments("{ \"title\": \"TITLE\" }", new ValueAnswer.SecretInRequest(),
						error("/tickets/0/title", NodeErrorCode.SECRET_IN_REQUEST, null, null, 1)),
				arguments("{ \"$oc_expr\": \"concat('CI ', TITLE)\" }", notExecuted,
						missing(expression, MissingReason.NOT_EXECUTED, 14, 1)),
				arguments("{ \"$oc_expr\": \"concat('CI ', lower(TITLE))\" }", list,
						error(expression, NodeErrorCode.WRONG_TYPE, null, 14, 1)));
	}

	@Test
	void fillGivesOnlyTheFirstErrorOfAFieldWhenMoreElementsAreIncorrect() {
		NodeFillResult result = fillEach(ID_AND_TITLE, ticket(1, "Router"), ticketWithoutTitle(2), ticketWithoutTitle(3));

		assertErrors(List.of(missing("/tickets/0/title", MissingReason.NO_PLACE, null, 1)), result);
	}

	/// An OpenCelium user can then repair the 2 fields before the next run.
	@Test
	void fillGivesTheFirstErrorOfEachFieldWhenDifferentElementsAreIncorrect() {
		NodeFillResult result = fillEach(ID_AND_TITLE, ticketWithoutTitle(1),
				ticket(2, "Printer").withMissing(ID, MissingReason.NO_ROUND),
				ticketWithoutTitle(3).withMissing(ID, MissingReason.NO_PART));

		assertErrors(List.of(missing("/tickets/0/id", MissingReason.NO_ROUND, null, 1),
				missing("/tickets/0/title", MissingReason.NO_PLACE, null, 0)), result);
	}

	@Test
	void fillGivesAnErrorWithoutANumberWhenAFieldOutsideTheElementFormIsIncorrect() {
		NodeFillResult result = fill(action, aNode("""
				{ "source": "{#global.source}", "tickets": [ { "id": "ID", "title": "TITLE" } ] }"""), ROUND,
				new FakeRunValues().withMissing("{#global.source}", MissingReason.NO_VARIABLE),
				elements(ticket(1, "Router"), ticketWithoutTitle(2)));

		assertErrors(List.of(missing("/source", MissingReason.NO_VARIABLE, null, null),
				missing("/tickets/0/title", MissingReason.NO_PLACE, null, 1)), result);
	}

	/// With a list of 10,000 elements, each other calculation would only cost time.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"TITLE\"", "\"Ticket TITLE\"", "{ \"$oc_expr\": \"upper(TITLE)\" }" })
	void fillDoesNotCalculateAFieldAgainAfterItsFirstError(String title) {
		FakeRunValues third = ticketWithoutTitle(3);

		NodeFillResult result = fillEach("{ \"tickets\": [ { \"id\": \"ID\", \"title\": " + title + " } ] }",
				ticket(1, "Router"), ticketWithoutTitle(2), third);

		assertEquals(List.of(1), errorsOf(result).stream().map(NodeError::element).toList());
		assertEquals(List.of(ID), third.questions(), "the values that the third element reads");
	}

	/// The engine calculates the element form 1 time with the values of the node.
	@Test
	void fillGivesTheReasonOfEachReferenceWithoutANumberWhenTheSourceListHasNoValue() {
		FakeRunValues values = new FakeRunValues().withMissing(ID, MissingReason.NOT_EXECUTED)
			.withMissing(TITLE, MissingReason.NOT_EXECUTED);

		NodeFillResult result = fill(action, aNode(ID_AND_TITLE), ROUND, values, withoutASourceList(values));

		assertErrors(List.of(missing("/tickets/0/id", MissingReason.NOT_EXECUTED, null, null),
				missing("/tickets/0/title", MissingReason.NOT_EXECUTED, null, null)), result);
	}

	@Test
	void fillGivesOnlyTheErrorOfTheReferenceThatPermitsNoMissingValueWhenTheSourceListHasNoValue() {
		String title = TITLE.replace("}", "?}");
		FakeRunValues values = new FakeRunValues().withMissing(ID, MissingReason.NOT_EXECUTED)
			.withMissing(title, MissingReason.NOT_EXECUTED);

		NodeFillResult result = fill(action, aNode("{ \"tickets\": [ { \"id\": \"ID\", \"title\": \"" + title + "\" } ] }"),
				ROUND, values, withoutASourceList(values));

		assertErrors(List.of(missing("/tickets/0/id", MissingReason.NOT_EXECUTED, null, null)), result);
	}

	@Test
	void fillShowsNoValueOfAnElementWhenAnotherElementIsIncorrect() {
		NodeFillResult result = fillEach("""
				{ "tickets": [ { "id": "ID", "title": "TITLE", "number": { "$oc_expr": "number(TITLE)" } } ] }""",
				ticket(1, HIDDEN), ticketWithoutTitle(2));

		assertErrors(List.of(missing("/tickets/0/title", MissingReason.NO_PLACE, null, 1),
				error("/tickets/0/number/$oc_expr", NodeErrorCode.INCORRECT_VALUE, null, 0, 0)), result);
	}

	/// The field outside the element form reads the full list, which stays in the limits. An expression of the last
	/// cases has its result without the value of the list.
	@ParameterizedTest(name = "{1}")
	@MethodSource("bodiesThatReadAListAboveTheLimit")
	void fillGivesTheLimitWithoutANumberAndNoListWhenTheReadOfTheElementsIsAboveIt(String body, String path,
			@Nullable Integer position) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("5");
		try (EvaluationThreads threads = threadsWithoutMemoryForElements()) {
			RunFixture run = aStart(Map.of(ALIAS, List.of(ID)))
				.withOrder(List.of(new Step("getTickets_1"), new Step(ALIAS)))
				.withElementReferences(ALIAS, ID)
				.run(threads)
				.nodeEnds("getTickets_1", ResponseFixture.json("{ \"result\": [ { \"id\": 1 } ] }"));

			NodeFillResult result = fill(action, aNode(body), ROUND, run.data().viewOf(ALIAS, List.of()),
					() -> run.data().elementsOf(ALIAS, List.of()), engine);

			assertErrors(List.of(error(path, NodeErrorCode.ABOVE_LIMIT, null, position, null)), result);
			assertEquals(List.of(), engine.runs(), "the runs of the script");
		}
	}

	static Stream<Arguments> bodiesThatReadAListAboveTheLimit() {
		String lazy = "{ \"$oc_expr\": \"true || ID exists\" }";
		String code = "return id;";
		return Stream.of(arguments("{ \"all\": \"ID\", \"tickets\": [ { \"id\": \"ID\" } ] }", "/tickets/0/id", null),
				arguments("{ \"tickets\": [ { \"id\": " + lazy + " } ] }", "/tickets/0/id/$oc_expr", 8),
				arguments("{ \"tickets\": [ { \"x\": " + scriptOf(code, "{ \"id\": \"ID\" }") + " } ] }",
						"/tickets/0/x/$oc_script/inputs/id", null),
				arguments("{ \"tickets\": [ { \"x\": " + scriptOf(code, "{ \"id\": " + lazy + " }") + " } ] }",
						"/tickets/0/x/$oc_script/inputs/id/$oc_expr", 8));
	}

	private NodeFillResult fillEach(String body, RunValues... tickets) {
		return fill(action, aNode(body), ROUND, new FakeRunValues(), elements(tickets));
	}

	private static NodeInput aNode(String body) {
		return withElementForm(node(ALIAS, postWith(
				"\"request\": { \"body\": " + body.replace("TITLE", TITLE).replace("ID", ID) + " }")), inPartsOf(100));
	}

	private static NodeError missing(String path, MissingReason reason, @Nullable Integer position,
			@Nullable Integer element) {
		return error(path, NodeErrorCode.MISSING_VALUE, reason, position, element);
	}

	private static NodeError error(String path, NodeErrorCode code, @Nullable MissingReason reason,
			@Nullable Integer position, @Nullable Integer element) {
		return new NodeError(ALIAS, ROUND, BODY + path, code, reason, position, null, null, "", element);
	}

	/// The order of the errors and the words of a message are free, but a message must have some and must show no value.
	private static void assertErrors(List<NodeError> expected, NodeFillResult result) {
		List<NodeError> errors = errorsOf(result);
		assertEquals(expected.size(), errors.size(), "the number of the errors");
		assertEquals(Set.copyOf(expected),
				errors.stream()
					.map(error -> new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(),
							error.position(), error.line(), error.error(), "", error.element()))
					.collect(Collectors.toSet()));
		assertAll(errors.stream().map(error -> () -> assertFalse(error.message().isBlank(), "the message")));
		assertFalse(result.toString().contains(HIDDEN), "a value of an element in " + result);
	}

}
