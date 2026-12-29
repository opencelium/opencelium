package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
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
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Each node of a run reads the data that the run got at its start:
 * <ul>
 * <li>{@code webhook.query}, {@code webhook.header} and {@code webhook.body} give a value of the start data. The rules of
 * a response apply to its headers and to its body: a path reads only a body with a JSON media type and correct JSON.</li>
 * <li>{@code global} gives a global variable, or the value at a place in it. The name is case-sensitive.</li>
 * <li>A change of a global variable, of the start data or of an item of a connector after the start of the run changes no
 * answer.</li>
 * <li>The run keeps only the values that a node can still read.</li>
 * <li>A value keeps its JSON type and each digit, and a JSON {@code null} is the value {@code null}. An index in a path
 * is the number of the current round.</li>
 * <li>Without a value, the answer has 1 reason: the run has no start data or no body in it, the run has no global variable
 * with that name, the body is a text, or the path finds no place.</li>
 * <li>A body, a query or a global variable above the size or the levels that a path can read gives an error, but only to
 * the node that reads it. The run still starts, and the other data of the start keep their values.</li>
 * </ul>
 */
class ExecutionDataStartTest {

	/** A run in which a path reads a body of 1 MB or less. */
	private static final PathLimits ONE_MB = new PathLimits(1, 5, 1000);

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#webhook.body.$.id} | 4711", "{#webhook.body.$.price} | 1.10",
					"{#webhook.body.$.serial} | 12345678901234567890123", "{#webhook.body.$.title} | \"Router 7\"",
					"{#webhook.body.$.room} | null", "{#webhook.body.$.ports[*].name} | [\"eth0\",\"eth1\"]",
					"{#webhook.body.$.ports[*].unknown} | []", "{#webhook.body.$.ports[0]} | {\"name\":\"eth0\"}",
					"{#webhook.query.$.state} | \"new\"", "{#webhook.query.$} | {\"state\":\"new\"}",
					"{#webhook.query} | {\"state\":\"new\"}",
					"{#webhook.header.$.X-Event} | \"ci.created\"", "{#webhook.header.$.x-event} | \"ci.created\"",
					"{#webhook.header.$.X-Tags} | \"network, core\"" })
	void answerGivesTheValueWhenTheReferenceReadsTheStartData(String reference, String expected) {
		RunFixture run = RunStartFixture.aStart(reference)
			.withWebhook(new WebhookRequest(Map.of("state", "new"),
					Map.of("Content-Type", List.of("application/json"), "X-Event", List.of("ci.created"), "X-Tags",
							List.of("network", "core")),
					"""
							{"id": 4711, "price": 1.10, "serial": 12345678901234567890123, "title": "Router 7",
							 "room": null, "ports": [{"name": "eth0"}, {"name": "eth1"}]}"""))
			.run(THREADS);

		assertValue(expected, run.ask(reference));
	}

	@Test
	void answerGivesTheFullBodyWhenTheReferenceHasOnlyTheRootOfThePath() {
		RunFixture run = RunStartFixture.aStart("{#webhook.body.$}")
			.withWebhook(webhook("application/json", "{\"id\": 4711, \"price\": 1.10}"))
			.run(THREADS);

		assertValue("{\"id\":4711,\"price\":1.10}", run.ask("{#webhook.body.$}"));
	}

	@Test
	void answerGivesOneTextWhenTwoNamesOfAWebhookHeaderDifferOnlyInTheCase() {
		Map<String, List<String>> headers = new LinkedHashMap<>();
		headers.put("X-Tag", List.of("network"));
		headers.put("x-tag", List.of("core", "edge"));
		RunFixture run = RunStartFixture.aStart("{#webhook.header.$.X-Tag}")
			.withWebhook(new WebhookRequest(Map.of(), headers, ""))
			.run(THREADS);

		assertValue("\"network, core, edge\"", run.ask("{#webhook.header.$.X-Tag}"));
	}

	/** The last body has a JSON media type, but no correct JSON. */
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', value = { "text/plain | {\"id\": 4711}", "application/xml | <id>4711</id>",
			"application/json | {\"id\": 4711" })
	void answerGivesOnlyTheFullTextWhenTheBodyOfTheStartDataIsAText(String contentType, String body) {
		RunFixture run = RunStartFixture.aStart("{#webhook.body.$}", "{#webhook.body.$.id}")
			.withWebhook(webhook(contentType, body))
			.run(THREADS);

		assertAll(() -> assertEquals(new Value(body, false), run.ask("{#webhook.body.$}")),
				() -> assertEquals(new Missing(MissingReason.NOT_READABLE), run.ask("{#webhook.body.$.id}")));
	}

	/** The run has a global variable, but no webhook started it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#webhook.query.$.state}", "{#webhook.header.$.X-Event}", "{#webhook.body.$.id}",
			"{#webhook.body.$}" })
	void answerGivesNoPartWhenTheRunHasNoStartData(String reference) {
		RunFixture run = RunStartFixture.aStart(reference).withGlobalVariable("limit", 50).run(THREADS);

		assertEquals(new Missing(MissingReason.NO_PART), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#webhook.body.$}", "{#webhook.body.$.id}" })
	void answerGivesNoPartWhenTheStartDataHasNoBody(String reference) {
		RunFixture run = RunStartFixture.aStart(reference, "{#webhook.query.$.state}")
			.withWebhook(new WebhookRequest(Map.of("state", "new"), Map.of("X-Event", List.of("ci.created")), ""))
			.run(THREADS);

		assertAll(() -> assertEquals(new Missing(MissingReason.NO_PART), run.ask(reference)),
				() -> assertValue("\"new\"", run.ask("{#webhook.query.$.state}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#webhook.query.$.unknown}", "{#webhook.header.$.X-Unknown}",
			"{#webhook.body.$.unknown}", "{#webhook.body.$.id.x}", "{#global.limit.$.max}", "{#global.limits.$.min}",
			"{#global.text.$.id}" })
	void answerGivesNoPlaceWhenThePathFindsNoPlaceInTheDataOfTheStart(String reference) {
		RunFixture run = RunStartFixture.aStart(reference)
			.withWebhook(new WebhookRequest(Map.of("state", "new"),
					Map.of("Content-Type", List.of("application/json"), "X-Event", List.of("ci.created")),
					"{\"id\": 4711}"))
			.withGlobalVariable("limit", 50)
			.withGlobalVariable("limits", Map.of("max", 100))
			.withGlobalVariable("text", "{\"id\": 4711}")
			.run(THREADS);

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask(reference));
	}

	@Test
	void answerGivesNoPlaceWhenTheWebhookHasNoQueryParameter() {
		RunFixture run = RunStartFixture.aStart("{#webhook.query.$.state}")
			.withWebhook(webhook("application/json", "{\"state\": \"new\"}"))
			.run(THREADS);

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask("{#webhook.query.$.state}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesInTheLimits")
	void answerGivesTheValueWhenTheBodyOfTheStartDataIsInTheLimits(String description, String body) {
		RunFixture run = RunStartFixture.aStart("{#webhook.body.$.id}")
			.withLimits(ONE_MB)
			.withWebhook(webhook("application/json", body))
			.run(THREADS);

		assertValue("4711", run.ask("{#webhook.body.$.id}"));
	}

	static Stream<Arguments> bodiesInTheLimits() {
		return Stream.of(arguments("1,000 levels", ResponseFixture.jsonOfLevels(1000).body()),
				arguments("1 MB", ResponseFixture.jsonOfBytes(MB).body()));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("bodiesAboveALimit")
	void answerNamesTheLimitOnlyForTheBodyWhenTheBodyOfTheStartDataIsAboveIt(ExceededLimit limit, String reference,
			String body) {
		RunFixture run = RunStartFixture.aStart(reference, "{#webhook.query.$.state}")
			.withLimits(ONE_MB)
			.withWebhook(new WebhookRequest(Map.of("state", "new"),
					Map.of("Content-Type", List.of("application/json")), body))
			.run(THREADS);

		assertAll(() -> assertEquals(new AboveLimit(limit), run.ask(reference)),
				() -> assertValue("\"new\"", run.ask("{#webhook.query.$.state}")));
	}

	static Stream<Arguments> bodiesAboveALimit() {
		String deep = ResponseFixture.jsonOfLevels(1001).body();
		String large = ResponseFixture.jsonOfBytes(MB + 1).body();
		return Stream.of(arguments(ExceededLimit.LEVELS, "{#webhook.body.$.id}", deep),
				arguments(ExceededLimit.LEVELS, "{#webhook.body.$}", deep),
				arguments(ExceededLimit.RESPONSE_SIZE, "{#webhook.body.$.id}", large),
				arguments(ExceededLimit.RESPONSE_SIZE, "{#webhook.body.$}", large));
	}

	@ParameterizedTest(name = "{0} of {1}")
	@CsvSource(delimiter = '|',
			value = { "{#global.v} | 50 | 50", "{#global.v} | 1.10 | 1.10",
					"{#global.v} | 12345678901234567890123 | 12345678901234567890123",
					"{#global.v} | \"Support\" | \"Support\"", "{#global.v} | \"50\" | \"50\"",
					"{#global.v} | true | true", "{#global.v} | null | null",
					"{#global.v} | {\"max\": 100} | {\"max\":100}", "{#global.v.$} | [1, 2] | [1,2]",
					"{#global.v.$.max} | {\"max\": 100} | 100", "{#global.v.$.max} | {\"max\": null} | null",
					"{#global.v.$[*].name} | [{\"name\": \"A\"}, {\"name\": \"B\"}] | [\"A\",\"B\"]",
					"{#global.v.$[*].name} | [] | []" })
	void answerGivesTheValueWithItsJsonTypeWhenTheReferenceReadsAGlobalVariable(String reference, String value,
			String expected) {
		RunFixture run = RunStartFixture.aStart(reference)
			.withGlobalVariable("v", JsonFixture.valueOf(value))
			.withGlobalVariable("other", "another value")
			.run(THREADS);

		assertValue(expected, run.ask(reference));
	}

	/**
	 * After the start, {@code limit} gets another value, and the object and the list of the 2 others change. The second
	 * change comes after the first answers.
	 */
	@Test
	void answerGivesTheValueOfTheStartWhenTheGlobalVariableChangesAfterTheStart() {
		Map<String, Object> limits = new HashMap<>(Map.of("max", 100));
		List<Object> teams = new ArrayList<>(List.of("Support"));
		Map<String, Object> variables = new HashMap<>(Map.of("limit", 50, "limits", limits, "teams", teams));
		RunFixture run = RunStartFixture.aStart("{#global.limit}", "{#global.limits.$.max}", "{#global.teams}")
			.withGlobalVariables(variables)
			.run(THREADS);

		variables.put("limit", 51);
		limits.put("max", 101);
		teams.add("Sales");
		assertTheGlobalVariablesOfTheStart(run);

		variables.clear();
		limits.clear();
		teams.clear();
		assertTheGlobalVariablesOfTheStart(run);
	}

	private static void assertTheGlobalVariablesOfTheStart(RunFixture run) {
		assertAll(() -> assertValue("50", run.ask("{#global.limit}")),
				() -> assertValue("100", run.ask("{#global.limits.$.max}")),
				() -> assertValue("[\"Support\"]", run.ask("{#global.teams}")));
	}

	/** As for a global variable: the first change is before the first answers, and the second change is after them. */
	@Test
	void answerGivesTheValueOfTheStartWhenTheStartDataOrAnItemChangesAfterTheStart() {
		List<Object> tags = new ArrayList<>(List.of("network"));
		Map<String, Object> query = new HashMap<>(Map.of("state", "new", "tags", tags));
		List<String> event = new ArrayList<>(List.of("ci.created"));
		Map<String, String> publicValues = new HashMap<>(Map.of("url", "https://cmdb.example.com"));
		RunFixture run = RunStartFixture
			.aStart("{#webhook.query.$.state}", "{#webhook.query.$.tags}", "{#webhook.header.$.X-Event}")
			.withWebhook(new WebhookRequest(query, Map.of("X-Event", event), ""))
			.withPublicValues("reader_1", publicValues)
			.run(THREADS);

		query.put("state", "closed");
		tags.add("core");
		event.set(0, "ci.deleted");
		publicValues.put("url", "https://other.example.com");
		assertTheStartDataAndTheItemOfTheStart(run);

		query.clear();
		tags.clear();
		event.clear();
		publicValues.clear();
		assertTheStartDataAndTheItemOfTheStart(run);
	}

	private static void assertTheStartDataAndTheItemOfTheStart(RunFixture run) {
		assertAll(() -> assertValue("\"new\"", run.ask("{#webhook.query.$.state}")),
				() -> assertValue("[\"network\"]", run.ask("{#webhook.query.$.tags}")),
				() -> assertValue("\"ci.created\"", run.ask("{#webhook.header.$.X-Event}")),
				() -> assertValue("\"https://cmdb.example.com\"", run.askItem("reader_1", "url")));
	}

	/** The run has the global variable {@code limit}. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.unknown}", "{#global.unknown.$.max}", "{#global.Limit}", "{#global.LIMIT}" })
	void answerGivesNoVariableWhenTheRunHasNoGlobalVariableWithTheName(String reference) {
		RunFixture run = RunStartFixture.aStart(reference, "{#global.limit}")
			.withGlobalVariable("limit", 50)
			.run(THREADS);

		assertAll(() -> assertEquals(new Missing(MissingReason.NO_VARIABLE), run.ask(reference)),
				() -> assertValue("50", run.ask("{#global.limit}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#webhook.body.$.id}", "{#webhook.query.$.id}", "{#webhook.header.$.X-Id}",
			"{#global.id}" })
	void answerGivesTheValueWhenAnotherNodeThatReadsItHasEnded(String reference) {
		RunFixture run = RunStartFixture
			.aStart(Map.of("updateCI_1", List.of(reference), "reader_1", List.of(reference)))
			.withWebhook(new WebhookRequest(Map.of("id", "4711"),
					Map.of("Content-Type", List.of("application/json"), "X-Id", List.of("4711")),
					"{\"id\": \"4711\"}"))
			.withGlobalVariable("id", "4711")
			.run(THREADS);
		assertValue("\"4711\"", run.ask("updateCI_1", reference));

		run.readsEnd("updateCI_1");

		assertValue("\"4711\"", run.ask("reader_1", reference));
	}

	/** The run also has a query parameter and a global variable in the limit. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#webhook.query.$.id}", "{#global.large.$.id}" })
	void answerNamesTheLimitWhenTheQueryOrAGlobalVariableIsAboveIt(String reference) {
		Map<String, Object> large = Map.of("id", 4711, "text", "x".repeat(MB + 1));
		RunFixture run = RunStartFixture.aStart(reference, "{#global.limit}")
			.withLimits(ONE_MB)
			.withWebhook(new WebhookRequest(large, Map.of(), ""))
			.withGlobalVariable("large", large)
			.withGlobalVariable("limit", 50)
			.run(THREADS);

		assertAll(() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask(reference)),
				() -> assertValue("50", run.ask("{#global.limit}")));
	}

	/** The reader ends in each round, but the next round reads the value again. */
	@Test
	void keptValuesHasAValueOfTheStartUntilTheLoopEndsWhenANodeInTheLoopReadsIt() {
		String reference = "{#webhook.body.$.id}";
		RunFixture run = RunStartFixture.aStart(Map.of("createCI_1", List.of(reference)))
			.withOrder(ORDER_WITH_LOOPS)
			.withWebhook(webhook("application/json", "{\"id\": 4711}"))
			.run(THREADS)
			.loopStarts("loop_1", List.of(), "[1, 2]");

		for (int round = 0; round < 2; round++) {
			assertValue("4711", run.ask("createCI_1", List.of(round), reference));
			run.readsEnd("createCI_1", List.of(round)).roundEnds("loop_1", List.of(round));
		}
		Set<String> afterTheLastRound = run.data().keptValues();
		run.loopEnds("loop_1", List.of());

		assertAll(() -> assertEquals(Set.of("4711"), afterTheLastRound),
				() -> assertEquals(Set.of(), run.data().keptValues()));
	}

	/** No node reads the title, the state and the variable {@code other}, and the last node reads only the ID. */
	@Test
	void keptValuesHasOnlyTheValuesOfTheStartThatANodeCanStillRead() {
		RunFixture run = RunStartFixture
			.aStart(Map.of("updateCI_1", List.of("{#webhook.body.$.id}", "{#global.limit}"), "reader_1",
					List.of("{#webhook.body.$.id}")))
			.withWebhook(new WebhookRequest(Map.of("state", "new"),
					Map.of("Content-Type", List.of("application/json")), "{\"id\": 4711, \"title\": \"Router 7\"}"))
			.withGlobalVariable("limit", 50)
			.withGlobalVariable("other", "another value")
			.run(THREADS);
		Set<String> atTheStart = run.data().keptValues();

		run.readsEnd("updateCI_1");
		Set<String> afterTheFirstReader = run.data().keptValues();
		run.readsEnd("reader_1");

		assertAll(() -> assertEquals(Set.of("4711", "50"), atTheStart),
				() -> assertEquals(Set.of("4711"), afterTheFirstReader),
				() -> assertEquals(Set.of(), run.data().keptValues()));
	}

	@Test
	void runThrowsCancellationExceptionWhenTheRunIsCancelledAtItsStart() {
		RunStartFixture start = RunStartFixture.aStart("{#global.limit}").withGlobalVariable("limit", 50);

		Thread.currentThread().interrupt();
		try {
			assertThrows(CancellationException.class, () -> start.run(THREADS));
		}
		finally {
			assertTrue(Thread.interrupted(), "the interrupt flag of the thread");
		}
	}

	@ParameterizedTest(name = "{0} in round {1}")
	@CsvSource(delimiter = '|',
			value = { "{#webhook.body.$.ids[{#loop_1.index}]} | 0 | 101",
					"{#webhook.body.$.ids[{#loop_1.index}]} | 1 | 102",
					"{#webhook.query.$.states[{#loop_1.index}]} | 1 | \"open\"",
					"{#global.teams.$[{#loop_1.index}].name} | 0 | \"Support\"",
					"{#global.teams.$[{#loop_1.index}].name} | 1 | \"Sales\"" })
	void answerGivesThePlaceWithTheNumberOfTheRoundWhenThePathHasAnIndex(String reference, int round,
			String expected) {
		RunFixture run = RunStartFixture.aStart(Map.of("createCI_1", List.of(reference)))
			.withOrder(ORDER_WITH_LOOPS)
			.withWebhook(new WebhookRequest(Map.of("states", List.of("new", "open")),
					Map.of("Content-Type", List.of("application/json")), "{\"ids\": [101, 102]}"))
			.withGlobalVariable("teams", List.of(Map.of("name", "Support"), Map.of("name", "Sales")))
			.run(THREADS)
			.loopStarts("loop_1", List.of(), "[1, 2]");

		assertValue(expected, run.ask("createCI_1", List.of(round), reference));
	}

	@Test
	void toStringShowsNoValueWhenTheDataOfTheStartHasAValue() {
		String credential = "Credential-" + UUID.randomUUID();
		WebhookRequest webhook = new WebhookRequest(Map.of("token", credential),
				Map.of("X-Token", List.of(credential)), credential);
		RunStart start = RunStartFixture.aStart("{#global.token}")
			.withWebhook(webhook)
			.withGlobalVariable("token", credential)
			.withPublicValues("createCI_1", Map.of("user", credential))
			.build();

		assertAll(() -> assertFalse(webhook.toString().contains(credential), "a value in the text of the start data"),
				() -> assertFalse(start.toString().contains(credential), "a value in the text of the start"));
	}

	private static WebhookRequest webhook(String contentType, String body) {
		return new WebhookRequest(Map.of(), Map.of("Content-Type", List.of(contentType)), body);
	}

}
