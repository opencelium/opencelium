package io.opencelium.core.trigger.call;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.testsupport.fixture.BodiesAtALimit;
import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;
import io.opencelium.core.trigger.webhook.ExpectedParameter;
import io.opencelium.core.trigger.webhook.ParameterPlace;
import io.opencelium.core.trigger.webhook.ParameterType;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ParameterCheckTest {

	private static final String JSON = "application/json";

	private static final String TEXT = "text/plain";

	private static final int ONE_MEGABYTE = 1_048_576;

	private static final EvaluationThreads EVALUATIONS = new EvaluationThreads();

	/// The defaults of the 3 settings.
	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	private final ParameterCheck check = new ParameterCheck(EVALUATIONS, () -> LIMITS);

	@AfterAll
	static void endTheEvaluations() {
		EVALUATIONS.close();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			TEXT    | "srv1"
			TEXT    | ""
			TEXT    | "5"
			NUMBER  | 4711
			NUMBER  | 0
			NUMBER  | -1.50
			NUMBER  | 1e3
			BOOLEAN | true
			BOOLEAN | false
			OBJECT  | {}
			OBJECT  | { "id": 5 }
			ARRAY   | []
			ARRAY   | [ "a", 5 ]
			""")
	void examineNamesNothingWhenTheValueInTheBodyHasTheType(ParameterType type, String value) {
		RunStartData startData = withTheTicketId(value);

		assertThat(namesOf(startData, inTheBody("$.ticket.id", type, true))).as("required").isEmpty();
		assertThat(namesOf(startData, inTheBody("$.ticket.id", type, false))).as("not required").isEmpty();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			TEXT    | 5
			TEXT    | true
			TEXT    | {}
			TEXT    | [ "a" ]
			NUMBER  | "5"
			NUMBER  | true
			NUMBER  | {}
			NUMBER  | [ 5 ]
			BOOLEAN | "true"
			BOOLEAN | 1
			BOOLEAN | {}
			BOOLEAN | [ true ]
			OBJECT  | "a"
			OBJECT  | 5
			OBJECT  | true
			OBJECT  | []
			ARRAY   | "a"
			ARRAY   | 5
			ARRAY   | true
			ARRAY   | {}
			""")
	void examineNamesTheParameterWhenTheValueInTheBodyHasAnotherType(ParameterType type, String value) {
		RunStartData startData = withTheTicketId(value);

		assertThat(errorsOf(startData, inTheBody("$.ticket.id", type, true))).as("required")
			.containsExactly(new FieldError("body.$.ticket.id", FieldProblem.WRONG_TYPE));
		assertThat(errorsOf(startData, inTheBody("$.ticket.id", type, false))).as("not required")
			.containsExactly(new FieldError("body.$.ticket.id", FieldProblem.WRONG_TYPE));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithoutTheValue")
	void examineNamesTheParameterOnlyWhenItIsRequiredAndTheBodyDoesNotHaveIt(String name, @Nullable String mediaType,
			String body) {
		RunStartData startData = withTheBody(mediaType, body);

		assertThat(errorsOf(startData, inTheBody("$.ticket.id", ParameterType.NUMBER, true))).as("required")
			.containsExactly(new FieldError("body.$.ticket.id", FieldProblem.MISSING_FIELD));
		assertThat(namesOf(startData, inTheBody("$.ticket.id", ParameterType.NUMBER, false))).as("not required")
			.isEmpty();
	}

	static Stream<Arguments> bodiesWithoutTheValue() {
		String withTheValue = "{ \"ticket\": { \"id\": 5 } }";
		return Stream.of(arguments("an object without the ticket", JSON, "{ \"id\": 5 }"),
				arguments("a ticket without the ID", JSON, "{ \"ticket\": { \"title\": \"Printer\" } }"),
				arguments("a ticket with another case of the name", JSON, "{ \"ticket\": { \"ID\": 5 } }"),
				arguments("a ticket with the ID null", JSON, "{ \"ticket\": { \"id\": null } }"),
				arguments("the ticket null", JSON, "{ \"ticket\": null }"),
				arguments("a ticket that is a text", JSON, "{ \"ticket\": \"id\" }"),
				arguments("a ticket that is a number", JSON, "{ \"ticket\": 5 }"),
				arguments("a ticket that is a list", JSON, "{ \"ticket\": [ { \"id\": 5 } ] }"),
				arguments("a list", JSON, "[ 5 ]"), arguments("the JSON value null", JSON, "null"),
				arguments("no body", JSON, ""), arguments("no body and no media type", null, ""),
				arguments("JSON with the media type of a text", TEXT, withTheValue),
				arguments("JSON without a media type", null, withTheValue),
				arguments("incorrect JSON", JSON, "{ \"ticket\": { \"id\": 5 }"),
				arguments("a form", "application/x-www-form-urlencoded", "ticket=5"));
	}

	@ParameterizedTest(name = "{0}, {1}: {2}")
	@CsvSource(delimiter = '|', textBlock = """
			OBJECT | application/json                | { "id": 5 }
			ARRAY  | application/json;charset=UTF-8  | [ 5 ]
			TEXT   | application/json                | "Printer"
			TEXT   | application/json                | { "id":
			TEXT   | text/plain                      | Printer
			""")
	void examineNamesNothingWhenTheFullBodyHasTheType(ParameterType type, String mediaType, String body) {
		assertThat(namesOf(withTheBody(mediaType, body), inTheBody("$", type, true))).isEmpty();
	}

	@ParameterizedTest(name = "{0}, {1}: {2}")
	@CsvSource(delimiter = '|', textBlock = """
			OBJECT | application/json | [ 5 ]       | WRONG_TYPE
			OBJECT | text/plain       | { "id": 5 } | WRONG_TYPE
			ARRAY  | application/json | { "id": 5 } | WRONG_TYPE
			TEXT   | application/json | { "id": 5 } | WRONG_TYPE
			TEXT   | text/plain       | ''          | MISSING_FIELD
			""")
	void examineNamesTheParameterWhenTheFullBodyHasAnotherTypeOrTheCallHasNoBody(ParameterType type, String mediaType,
			String body, FieldProblem problem) {
		assertThat(errorsOf(withTheBody(mediaType, body), inTheBody("$", type, true)))
			.containsExactly(new FieldError("body.$", problem));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "TEXT, srv1", "TEXT, ''", "TEXT, 5", "NUMBER, 5", "NUMBER, 0", "NUMBER, -1.50", "NUMBER, 1e3",
			"BOOLEAN, true", "BOOLEAN, false" })
	void examineNamesNothingWhenTheTextInTheQueryAgreesWithTheType(ParameterType type, String value) {
		RunStartData startData = withTheQuery(Map.of("count", List.of(value)));

		assertThat(namesOf(startData, inTheQuery("$.count", type, true))).isEmpty();
	}

	/// The last number has a digit that is not ASCII, and the number classes of Java read it.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "NUMBER, ''", "NUMBER, five", "NUMBER, true", "NUMBER, 5 apples", "NUMBER, 05", "NUMBER, +5",
			"NUMBER, 5.", "NUMBER, .5", "NUMBER, ' 5'", "NUMBER, '5 '", "NUMBER, 0x10", "NUMBER, NaN",
			"NUMBER, \u0665", "BOOLEAN, ''", "BOOLEAN, 5", "BOOLEAN, 1", "BOOLEAN, 0", "BOOLEAN, yes", "BOOLEAN, TRUE",
			"BOOLEAN, ' true'", "BOOLEAN, not true" })
	void examineNamesTheParameterWhenTheTextInTheQueryDoesNotAgreeWithTheType(ParameterType type, String value) {
		RunStartData startData = withTheQuery(Map.of("count", List.of(value)));

		assertThat(errorsOf(startData, inTheQuery("$.count", type, true))).as("required")
			.containsExactly(new FieldError("query.$.count", FieldProblem.WRONG_TYPE));
		assertThat(errorsOf(startData, inTheQuery("$.count", type, false))).as("not required")
			.containsExactly(new FieldError("query.$.count", FieldProblem.WRONG_TYPE));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "TEXT", "NUMBER", "BOOLEAN" })
	void examineNamesTheParameterOnlyWhenItIsRequiredAndTheQueryDoesNotHaveIt(ParameterType type) {
		RunStartData startData = withTheQuery(Map.of("Count", List.of("5"), "host", List.of("srv1")));

		assertThat(errorsOf(startData, inTheQuery("$.count", type, true))).as("required")
			.containsExactly(new FieldError("query.$.count", FieldProblem.MISSING_FIELD));
		assertThat(errorsOf(startData, inTheQuery("$.count", type, false))).as("not required").isEmpty();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "TEXT, a, b", "TEXT, a, a", "NUMBER, 5, 6", "NUMBER, 5, 5", "BOOLEAN, true, true" })
	void examineNamesTheParameterWhenItsNameIs2TimesInTheQuery(ParameterType type, String first, String second) {
		RunStartData startData = withTheQuery(Map.of("count", List.of(first, second)));

		assertThat(errorsOf(startData, inTheQuery("$.count", type, true))).as("required")
			.containsExactly(new FieldError("query.$.count", FieldProblem.WRONG_TYPE));
		assertThat(errorsOf(startData, inTheQuery("$.count", type, false))).as("not required")
			.containsExactly(new FieldError("query.$.count", FieldProblem.WRONG_TYPE));
	}

	@Test
	void examineReadsTheNameInBracketsWhenTheNameInTheQueryHasAPoint() {
		RunStartData startData = withTheQuery(Map.of("ticket.id", List.of("5"), "ticket.count", List.of("five")));

		List<String> names = namesOf(startData, inTheQuery("$['ticket.id']", ParameterType.NUMBER, true),
				inTheQuery("$['ticket.count']", ParameterType.NUMBER, true));

		assertThat(names).containsExactly("query.$['ticket.count']");
	}

	@Test
	void examineNamesNothingWhenTheCallHasMoreValuesThanTheList() {
		RunStartData startData = new RunStartData(Map.of("count", List.of("5"), "tag", List.of("a", "b")),
				Map.of("Content-Type", List.of(JSON)),
				"{ \"ticket\": { \"id\": 5, \"title\": \"Printer\" }, \"new\": null }");

		assertThat(namesOf(startData, inTheBody("$.ticket.id", ParameterType.NUMBER, true),
				inTheQuery("$.count", ParameterType.NUMBER, true)))
			.isEmpty();
		assertThat(namesOf(startData)).as("without an expected parameter").isEmpty();
	}

	@Test
	void examineNamesEachIncorrectParameterAndNoCorrectOneWhenTheCallHasBoth() {
		RunStartData startData = new RunStartData(Map.of("tag", List.of("a", "b"), "host", List.of("srv1")),
				Map.of("Content-Type", List.of(JSON)), "{ \"id\": 5, \"urgent\": \"yes\" }");

		List<String> names = namesOf(startData, inTheBody("$.id", ParameterType.NUMBER, true),
				inTheQuery("$.id", ParameterType.NUMBER, true), inTheBody("$.urgent", ParameterType.BOOLEAN, false),
				inTheQuery("$.tag", ParameterType.TEXT, false), inTheQuery("$.host", ParameterType.TEXT, true),
				inTheBody("$.host", ParameterType.TEXT, true));

		assertThat(names).containsExactlyInAnyOrder("query.$.id", "body.$.urgent", "query.$.tag", "body.$.host");
	}

	/// A node cannot read such a body, so the check must not accept it. The value of the parameter itself is correct.
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesAtALimit")
	void examineNamesTheBody1TimeAndNoParameterInItWhenTheBodyIsAboveALimit(String name, String atTheLimit,
			String aboveTheLimit) {
		ParameterCheck withOneMegabyte = checkWithAMaximumOf(1);
		List<ExpectedParameter> parameters = List.of(inTheBody("$.id", ParameterType.NUMBER, false),
				inTheQuery("$.count", ParameterType.NUMBER, true), inTheBody("$.title", ParameterType.TEXT, true));
		FieldError ofTheTitle = new FieldError("body.$.title", FieldProblem.MISSING_FIELD);
		FieldError ofTheCount = new FieldError("query.$.count", FieldProblem.MISSING_FIELD);

		assertThat(withOneMegabyte.examine(parameters, withTheBody(JSON, atTheLimit))).as("at the limit")
			.containsExactlyInAnyOrder(ofTheTitle, ofTheCount);
		assertThat(withOneMegabyte.examine(parameters, withTheBody(JSON, aboveTheLimit))).as("above the limit")
			.containsExactlyInAnyOrder(new FieldError("body", FieldProblem.WRONG_FORM), ofTheCount);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesAtALimit")
	void examineNamesNothingWhenTheBodyIsAboveALimitAndTheListHasNoParameterOfTheBody(String name, String atTheLimit,
			String aboveTheLimit) {
		List<ExpectedParameter> parameters = List.of(inTheQuery("$.count", ParameterType.NUMBER, false));

		assertThat(checkWithAMaximumOf(1).examine(parameters, withTheBody(JSON, aboveTheLimit))).isEmpty();
	}

	static Stream<Arguments> bodiesAtALimit() {
		return Stream.concat(BodiesAtALimit.ofEachFixedLimit(),
				Stream.of(arguments("1 MB", ofSize(ONE_MEGABYTE), ofSize(ONE_MEGABYTE + 1))));
	}

	private static String ofSize(int bytes) {
		String start = "{\"id\": 5, \"text\": \"";
		String end = "\"}";
		return start + "x".repeat(bytes - start.length() - end.length()) + end;
	}

	/// Each read of the clock moves it by 10 seconds, and the evaluation has 5 seconds.
	@Test
	void examineNamesTheBody1TimeWhenTheEvaluationNeedsMoreTimeThanItsLimit() {
		AtomicLong now = new AtomicLong();
		try (EvaluationThreads slow = new EvaluationThreads(Executors.newFixedThreadPool(1), () -> 0L,
				() -> now.addAndGet(Duration.ofSeconds(10).toNanos()))) {
			assertNamesTheBodyOnlyWith(slow);
		}
	}

	/// Each read of the measure gives 2,000 MB more, and the evaluation has 1,000 MB.
	@Test
	void examineNamesTheBody1TimeWhenTheEvaluationNeedsMoreMemoryThanItsLimit() {
		AtomicLong allocated = new AtomicLong();
		try (EvaluationThreads large = new EvaluationThreads(Executors.newFixedThreadPool(1),
				() -> allocated.addAndGet(2_000L * ONE_MEGABYTE))) {
			assertNamesTheBodyOnlyWith(large);
		}
	}

	private void assertNamesTheBodyOnlyWith(EvaluationThreads evaluations) {
		List<ExpectedParameter> parameters = List.of(inTheBody("$.id", ParameterType.NUMBER, true),
				inTheBody("$.title", ParameterType.TEXT, false));
		RunStartData startData = withTheBody(JSON, "{ \"id\": 5, \"title\": \"Printer\" }");

		assertThat(check.examine(parameters, startData)).as("in the limits").isEmpty();
		assertThat(new ParameterCheck(evaluations, () -> LIMITS).examine(parameters, startData)).as("above a limit")
			.containsExactly(new FieldError("body", FieldProblem.WRONG_FORM));
	}

	private static ParameterCheck checkWithAMaximumOf(int megabytes) {
		return new ParameterCheck(EVALUATIONS, () -> new PathLimits(megabytes, 5, 1000));
	}

	private List<String> namesOf(RunStartData startData, ExpectedParameter... parameters) {
		return errorsOf(startData, parameters).stream().map(FieldError::field).toList();
	}

	private List<FieldError> errorsOf(RunStartData startData, ExpectedParameter... parameters) {
		return check.examine(List.of(parameters), startData);
	}

	private static ExpectedParameter inTheBody(String path, ParameterType type, boolean required) {
		return new ExpectedParameter(ParameterPlace.BODY, path, type, required);
	}

	private static ExpectedParameter inTheQuery(String path, ParameterType type, boolean required) {
		return new ExpectedParameter(ParameterPlace.QUERY, path, type, required);
	}

	private static RunStartData withTheTicketId(String json) {
		return withTheBody(JSON, "{ \"ticket\": { \"id\": " + json + " } }");
	}

	private static RunStartData withTheBody(@Nullable String mediaType, String body) {
		return new RunStartData(Map.of(), mediaType == null ? Map.of() : Map.of("content-type", List.of(mediaType)), body);
	}

	private static RunStartData withTheQuery(Map<String, List<String>> query) {
		return new RunStartData(query, Map.of(), "");
	}

}
