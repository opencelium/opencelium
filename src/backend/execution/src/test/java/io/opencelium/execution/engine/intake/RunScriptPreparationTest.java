package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Preparation;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.postWith;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.AN_HOUR_BEFORE;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.START_BEFORE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The preparation examines the inputs and the code of each script of a run, at each place of a script:
 * <ul>
 * <li>An input that reads a secret global variable gives {@code secret-place} at this input, also when the script is the
 * value of a header that accepts the secret itself. The error has the position of the reference only in an expression.</li>
 * <li>A code with a syntax error gives {@code script-syntax} at the code, with the line when the script engine gives
 * one.</li>
 * <li>A code above a limit gives {@code script-outside-limits} at the code. The script engine then gets no more codes,
 * because each further one could need the full time too. The inputs of the later scripts are still examined.</li>
 * <li>The script engine gets each code 1 time, with the names of its inputs and with the limits of the run.</li>
 * <li>A script node without a mistake gives no error, because the engine can run it. The same is true for a script that
 * gives a value of a request or the full URL.</li>
 * <li>This version of the engine cannot run a script that gives a condition or the items of a LOOP. So 1 or more of these
 * scripts without a mistake give the run {@code script-not-supported} 1 time, also next to the mistakes of other scripts.
 * This error is for the full run and has no alias and no path. A script whose code nobody examined does not give it.</li>
 * <li>Without a script engine, each script gives this error, and the engine still examines the inputs.</li>
 * <li>A time zone that the Java of the engine does not know gives {@code incorrect-value} at the setting of the workflow, 1
 * time for all scripts and without an alias. Only a workflow with a script needs the time zone, for its dates.</li>
 * <li>A script waits for the script engine only until the latest start time of its run. At this time, the examination ends
 * without a result, and the script engine gets no more codes.</li>
 * </ul>
 * The scripts have the codes of a save, and the run gives their mistakes together with the ones of the other nodes. No
 * error shows a part of a code: the codes with a mistake have the text {@code hidden4711}, and each comparison looks for
 * it.
 * <p>
 * The secret global variable {@code token} accepts the address of each node with a script, so only its place is incorrect.
 */
class RunScriptPreparationTest {

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final String MAIL = "https://mail.example.com:443";

	/** The error of the full run, without an alias and without a path. */
	private static final String SCRIPT_NOT_SUPPORTED = "null null script-not-supported";

	private static final ScriptPreparation PREPARED = FakeRunScriptEngine.prepared("return 5;");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** The code of each script is correct. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAScript")
	void errorsOfGivesSecretPlaceAtTheInputWhenAScriptReadsASecretGlobalVariable(String place, String alias, String field,
			String node) {
		List<ReportedError> errors = errorsOf(aWorkflowWith(alias, node, """
				{ "inputs": { "id": "{#getTickets_1.rs.body.$.id}", "key": "{#global.token}" },
				  "code": "return id + key;" }"""), FakeRunScriptEngine.thatGives(PREPARED));

		assertErrors(errors, alias + " /draft/nodes/" + alias + field + "/$oc_script/inputs/key secret-place");
		assertNull(errors.getFirst().position());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAScript")
	void errorsOfGivesScriptSyntaxWithTheLineWhenTheCodeOfAScriptHasASyntaxError(String place, String alias, String field,
			String node) {
		List<ReportedError> errors = errorsOf(
				aWorkflowWith(alias, node, "{ \"code\": \"const a = 5;\\n\\nif hidden4711 { }\" }"),
				FakeRunScriptEngine.thatGives(new ScriptPreparation.Incorrect(3)));

		assertErrors(errors, alias + " /draft/nodes/" + alias + field + "/$oc_script/code script-syntax");
		assertEquals(3, errors.getFirst().line());
		assertNull(errors.getFirst().position());
	}

	/**
	 * Each argument: a description, the alias of the node, the path of the script in the node, and the node with the word
	 * SCRIPT in place of the script. A run executes only 1 list of the IF, so it possibly does not reach
	 * {@code skipTicket_1}.
	 */
	static Stream<Arguments> placesOfAScript() {
		return Stream.of(
				arguments("the full url", "sendReport_1", "/url",
						"{ \"type\": \"request\", \"method\": \"GET\", \"url\": SCRIPT }"),
				arguments("a path parameter", "sendReport_1", "/request/path/id", """
						{ "type": "request", "method": "GET", "url": "https://mail.example.com/reports/:id",
						  "request": { "path": { "id": SCRIPT } } }"""),
				arguments("a query parameter", "sendReport_1", "/request/query/key",
						postWith("\"request\": { \"query\": { \"key\": SCRIPT } }")),
				arguments("a header", "sendReport_1", "/request/header/X-Key",
						postWith("\"request\": { \"header\": { \"X-Key\": SCRIPT } }")),
				arguments("the full body", "skipTicket_1", "/request/body", postWith("\"request\": { \"body\": SCRIPT }")),
				arguments("a value in a body", "sendReport_1", "/request/body/open/1/id",
						postWith("\"request\": { \"body\": { \"open\": [ 1, { \"id\": SCRIPT } ] } }")),
				arguments("a header of an operation node", "sendReport_1", "/request/header/X-Key",
						operationOf("GET", "{url}/reports", "\"request\": { \"header\": { \"X-Key\": SCRIPT } }")),
				arguments("the condition of an if", "if_1", "/condition", "{ \"type\": \"if\", \"condition\": SCRIPT }"));
	}

	/** A reference in a quoted text of an expression is only a text, so the position is the one of the other reference. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("inputsWithASecret")
	void errorsOfGivesThePlaceOfTheSecretInTheInputWhenAScriptNodeReadsASecretGlobalVariable(String input, String place,
			Integer position) {
		List<ReportedError> errors = errorsOf(
				aScriptNode("{ \"type\": \"script\", \"inputs\": { \"key\": " + input + " }, \"code\": \"return key;\" }"),
				FakeRunScriptEngine.thatGives(PREPARED));

		assertErrors(errors, "script_1 /draft/nodes/script_1/inputs/key" + place + " secret-place");
		assertEquals(position, errors.getFirst().position());
	}

	/** Each argument: the value of the input, the path in it, and the position in the text of the expression. */
	static Stream<Arguments> inputsWithASecret() {
		return Stream.of(arguments("\"{#global.token}\"", "", null), arguments("\"Bearer {#global.token}\"", "", null),
				arguments("\"{#global.token.$.key}\"", "", null),
				arguments("[ 1, { \"a/b\": \"{#global.token}\" } ]", "/1/a~1b", null),
				arguments("{ \"$oc_expr\": \"concat('{#global.token}', {#global.token})\" }", "/$oc_expr", 26),
				arguments("{ \"limit\": { \"$oc_expr\": \"{#getTickets_1.rs.body.$.limit} orElse {#global.token}\" } }",
						"/limit/$oc_expr", 39));
	}

	@Test
	void errorsOfGivesSecretPlaceForEachInputWhen2InputsReadASecretGlobalVariable() {
		assertErrors(errorsOf(aScriptNode("""
				{ "type": "script", "code": "return key;",
				  "inputs": { "key": "{#global.token}", "id": "{#getTickets_1.rs.body.$.id}",
				              "header": "Bearer {#global.token}" } }"""), FakeRunScriptEngine.thatGives(PREPARED)),
				"script_1 /draft/nodes/script_1/inputs/key secret-place",
				"script_1 /draft/nodes/script_1/inputs/header secret-place");
	}

	@Test
	void errorsOfGivesTheMistakesOfTheScriptAndTheErrorOfTheLoopWhenAScriptGivesTheItems() {
		assertErrors(errorsOf(WorkflowFixture.withALoop().withSecretVariable("token", MAIL).withNode("loop_1", """
				{ "type": "loop", "items": { "$oc_script": {
				  "inputs": { "key": "{#global.token}" }, "code": "return [ hidden4711 key ];" } } }"""),
				FakeRunScriptEngine.thatGives(new ScriptPreparation.Incorrect(1))),
				"loop_1 /draft/nodes/loop_1 loop-not-supported",
				"loop_1 /draft/nodes/loop_1/items/$oc_script/inputs/key secret-place",
				"loop_1 /draft/nodes/loop_1/items/$oc_script/code script-syntax");
	}

	/** The script has no mistake. The error of the LOOP does not replace the one of its script. */
	@Test
	void errorsOfGivesScriptNotSupportedAndTheErrorOfTheLoopWhenAScriptWithoutAMistakeGivesTheItems() {
		assertErrors(errorsOf(WorkflowFixture.withALoop().withNode("loop_1", """
				{ "type": "loop", "items": { "$oc_script": { "code": "return [ 1, 2 ];" } } }"""),
				FakeRunScriptEngine.thatGives(PREPARED)), "loop_1 /draft/nodes/loop_1 loop-not-supported",
				SCRIPT_NOT_SUPPORTED);
	}

	/** The run fails also for its scripts then, because no script engine can run them. */
	@Test
	void errorsOfGivesSecretPlaceAndScriptNotSupportedWhenTheEngineHasNoScriptEngine() {
		assertErrors(errorsOf(aScriptNode("""
				{ "type": "script", "inputs": { "key": "{#global.token}" }, "code": "return key;" }"""),
				Optional.empty()), "script_1 /draft/nodes/script_1/inputs/key secret-place", SCRIPT_NOT_SUPPORTED);
	}

	/** The script engine gives no line for an error in a regular expression. */
	@Test
	void errorsOfGivesTheSameMessageAndTheLineOfTheScriptEngineWhen2CodesHaveASyntaxError() {
		List<ReportedError> errors = errorsOf(
				WorkflowFixture.withOrder(new Step("getTickets_1"), new Script("script_1"), new Script("script_2"))
					.withNode("script_1", "{ \"type\": \"script\", \"code\": \"const hidden4711 = ;\" }")
					.withNode("script_2", "{ \"type\": \"script\", \"code\": \"return /(hidden4711/;\" }"),
				FakeRunScriptEngine
					.thatGives(code -> new ScriptPreparation.Incorrect(code.startsWith("const") ? 1 : null)));

		assertErrors(errors, "script_1 /draft/nodes/script_1/code script-syntax",
				"script_2 /draft/nodes/script_2/code script-syntax");
		List<ReportedError> inTheOrderOfTheAliases = errors.stream()
			.sorted((first, second) -> first.alias().compareTo(second.alias()))
			.toList();
		assertEquals(Arrays.asList(1, null), inTheOrderOfTheAliases.stream().map(ReportedError::line).toList());
		assertEquals(1, errors.stream().map(ReportedError::message).distinct().count(), "the number of the messages");
	}

	@Test
	void errorsOfGivesScriptOutsideLimitsAtTheCodeWhenACodeIsAboveTheLimitsOfTheRun() {
		List<ReportedError> errors = errorsOf(
				aScriptNode("{ \"type\": \"script\", \"code\": \"return [ 'hidden4711' ];\" }"),
				FakeRunScriptEngine.thatGives(new ScriptPreparation.AboveLimit()));

		assertErrors(errors, "script_1 /draft/nodes/script_1/code script-outside-limits");
		assertNull(errors.getFirst().line());
	}

	/**
	 * The scripts have a syntax error, a code above a limit, a secret in an input, and no mistake. Nobody examined the codes
	 * of the last 2, so the last script gives no error, also not {@code script-not-supported}.
	 */
	@Test
	void errorsOfGivesTheScriptEngineNoMoreCodesButExaminesTheInputsWhenACodeIsAboveALimit() {
		FakeRunScriptEngine scriptEngine = FakeRunScriptEngine
			.thatGives(code -> code.equals("return 1;") ? new ScriptPreparation.Incorrect(1)
					: new ScriptPreparation.AboveLimit());

		List<ReportedError> errors = errorsOf(
				WorkflowFixture
					.withOrder(new Script("script_1"), new Script("script_2"), new Script("script_3"),
							new Script("script_4"))
					.withSecretVariable("token", MAIL)
					.withNode("script_1", "{ \"type\": \"script\", \"code\": \"return 1;\" }")
					.withNode("script_2", "{ \"type\": \"script\", \"code\": \"return 2;\" }")
					.withNode("script_3", """
							{ "type": "script", "inputs": { "key": "{#global.token}" }, "code": "return 3;" }""")
					.withNode("script_4", "{ \"type\": \"script\", \"code\": \"return 4;\" }"),
				scriptEngine);

		assertErrors(errors, "script_1 /draft/nodes/script_1/code script-syntax",
				"script_2 /draft/nodes/script_2/code script-outside-limits",
				"script_3 /draft/nodes/script_3/inputs/key secret-place");
		assertEquals(List.of("return 1;", "return 2;"),
				scriptEngine.preparations().stream().map(Preparation::code).toList());
	}

	@Test
	void errorsOfGivesNoErrorWhenEachScriptIsAScriptNodeWithoutAMistake() {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new Step("getTickets_1"), new Script("script_1"), new Script("script_2"))
			.withNode("script_1", """
					{ "type": "script", "inputs": { "tickets": "{#getTickets_1.rs.body}", "limit": 5 },
					  "code": "return tickets.length;" }""")
			.withNode("script_2", """
					{ "type": "script", "inputs": { "count": "{#script_1.result}" }, "code": "return count;" }""");

		assertErrors(errorsOf(workflow, FakeRunScriptEngine.thatGives(PREPARED)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAScriptInARequest")
	void errorsOfGivesNoErrorWhenAScriptWithoutAMistakeGivesAValueOfARequestOrTheUrl(String place, String alias,
			String field, String node) {
		WorkflowFixture workflow = aWorkflowWith(alias, node, """
				{ "inputs": { "id": "{#getTickets_1.rs.body.$.id}" }, "code": "return id;" }""");

		assertErrors(errorsOf(workflow, FakeRunScriptEngine.thatGives(PREPARED)));
	}

	/** Each argument is the one of {@link #placesOfAScript()}, without the condition. */
	static Stream<Arguments> placesOfAScriptInARequest() {
		return placesOfAScript().filter(place -> !"/condition".equals(place.get()[2]));
	}

	@Test
	void errorsOfGivesOnlyTheMistakeWhen1Of2ScriptNodesHasAMistake() {
		assertErrors(
				errorsOf(
						WorkflowFixture.withOrder(new Script("script_1"), new Script("script_2"))
							.withNode("script_1", "{ \"type\": \"script\", \"code\": \"return hidden4711 5;\" }"),
						FakeRunScriptEngine
							.thatGives(code -> code.contains("hidden4711") ? new ScriptPreparation.Incorrect(1) : PREPARED)),
				"script_1 /draft/nodes/script_1/code script-syntax");
	}

	/** The script in the body has no mistake, and the engine can run it. */
	@Test
	void errorsOfGivesTheMistakeAndScriptNotSupportedWhenAScriptWithoutAMistakeGivesACondition() {
		assertErrors(
				errorsOf(
						WorkflowFixture
							.withOrder(new Script("script_1"), new If("if_1", List.of(), List.of()),
									new Step("sendReport_1"))
							.withNode("script_1", "{ \"type\": \"script\", \"code\": \"return hidden4711 5;\" }")
							.withNode("if_1",
									"{ \"type\": \"if\", \"condition\": { \"$oc_script\": { \"code\": \"return true;\" } } }")
							.withRequestBody("sendReport_1", "{ \"id\": { \"$oc_script\": { \"code\": \"return 5;\" } } }"),
						FakeRunScriptEngine
							.thatGives(code -> code.contains("hidden4711") ? new ScriptPreparation.Incorrect(1) : PREPARED)),
				"script_1 /draft/nodes/script_1/code script-syntax", SCRIPT_NOT_SUPPORTED);
	}

	@Test
	void errorsOfGivesOnlyTheMistakeWhenAScriptWithoutAMistakeGivesAValueOfARequest() {
		assertErrors(
				errorsOf(
						WorkflowFixture.withOrder(new Script("script_1"), new Step("sendReport_1"))
							.withNode("script_1", "{ \"type\": \"script\", \"code\": \"return hidden4711 5;\" }")
							.withRequestBody("sendReport_1", "{ \"id\": { \"$oc_script\": { \"code\": \"return 5;\" } } }"),
						FakeRunScriptEngine
							.thatGives(code -> code.contains("hidden4711") ? new ScriptPreparation.Incorrect(1) : PREPARED)),
				"script_1 /draft/nodes/script_1/code script-syntax");
	}

	/**
	 * The engine replaces nothing in a code, so the script engine gets each character of it, and a reference in it is only a
	 * text. The scripts have no mistake, but this version of the engine cannot run the script of the condition.
	 */
	@Test
	void errorsOfGivesTheScriptEngineEachCodeOneTimeWithItsInputNamesAndTheLimitsOfTheRun() {
		FakeRunScriptEngine scriptEngine = FakeRunScriptEngine.thatGives(PREPARED);
		String code = "\n\tconst a = '{#global.token}' + '{token}';\r\nreturn a + tickets.length + limit;  ";
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new Step("getTickets_1"), new Script("script_1"), new If("if_1", List.of(), List.of()),
					new Step("sendReport_1"))
			.withSecretVariable("token", MAIL)
			.withLimits(new RunLimits(20, 5, 1000, 500, 5, 10_000, 7, 256))
			.withNode("script_1", """
					{ "type": "script", "inputs": { "tickets": "{#getTickets_1.rs.body}", "limit": 5 }, "code": CODE }"""
				.replace("CODE", jsonOf(code)))
			.withNode("if_1", """
					{ "type": "if", "condition": { "$oc_script": {
					  "inputs": { "id": "{#getTickets_1.rs.body.$.id}" }, "code": "return id > 9000;" } } }""")
			.withRequestBody("sendReport_1", "[ { \"$oc_script\": { \"code\": \"return 5;\" } } ]");

		List<ReportedError> errors = errorsOf(workflow, scriptEngine);

		ScriptLimits limits = new ScriptLimits(7, 256);
		assertEquals(Set.of(new Preparation(code, List.of("tickets", "limit"), limits),
				new Preparation("return id > 9000;", List.of("id"), limits),
				new Preparation("return 5;", List.of(), limits)),
				Set.copyOf(scriptEngine.preparations()));
		assertEquals(3, scriptEngine.preparations().size(), "the number of the calls");
		assertErrors(errors, SCRIPT_NOT_SUPPORTED);
	}

	/** Each script has a mistake: the first one in an input and in its code, and the last one in its code. */
	@Test
	void errorsOfGivesTheMistakesOfTheInputsOfTheCodesAndOfTheOtherNodesTogether() {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new Step("getTickets_1"), new Script("script_1"),
					new If("if_1", List.of(), List.of(new Step("skipTicket_1"))), new Step("sendReport_1"))
			.withSecretVariable("token", MAIL)
			.withNode("script_1", """
					{ "type": "script", "inputs": { "key": "{#global.token}" }, "code": "return key +;" }""")
			.withRequestBody("skipTicket_1", "{ \"$oc_script\": { \"code\": \"return hidden4711;\" } }")
			.withAnIncorrectMethod("sendReport_1");

		assertErrors(
				errorsOf(workflow,
						FakeRunScriptEngine.thatGives(code -> code.endsWith("+;") ? new ScriptPreparation.Incorrect(1)
								: new ScriptPreparation.AboveLimit())),
				"script_1 /draft/nodes/script_1/inputs/key secret-place",
				"script_1 /draft/nodes/script_1/code script-syntax",
				"skipTicket_1 /draft/nodes/skipTicket_1/request/body/$oc_script/code script-outside-limits",
				"sendReport_1 /draft/nodes/sendReport_1/method incorrect-value");
	}

	/** The run record has no space for the error of the last script, so the engine does not examine its code. */
	@Test
	void errorsOfGives100ErrorsWhen101ScriptsHaveASyntaxError() {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(IntStream.range(0, 101).mapToObj(i -> new Script("script_" + i)).toArray(OrderEntry[]::new));

		FakeRunScriptEngine scriptEngine = FakeRunScriptEngine.thatGives(new ScriptPreparation.Incorrect(1));

		List<ReportedError> errors = errorsOf(workflow, scriptEngine);

		assertEquals(100, errors.size());
		assertEquals(Set.of("script-syntax"), Set.copyOf(errors.stream().map(ReportedError::code).toList()));
		assertEquals(100, scriptEngine.preparations().size(), "the codes that the script engine got");
	}

	/** A script gets a large number as a text, and the text of this one has 6,001 digits. It needs no value of the run. */
	@Test
	void errorsOfGivesIncorrectValueAtAFixedNumberOfAnInputWhenItHasMoreThan1000Digits() {
		assertErrors(errorsOf(aScriptNode("""
				{ "type": "script", "code": "return 5;", "inputs": { "limit": 1E999, "filter": { "a/b": [ 7, 1E6000 ] } } }"""),
				FakeRunScriptEngine.thatGives(PREPARED)),
				"script_1 /draft/nodes/script_1/inputs/filter/a~1b/1 incorrect-value");
	}

	/** Core accepts the zone names of its own Java, and the Java of the engine can have other ones. */
	@ParameterizedTest(name = "scripts: {0}")
	@ValueSource(ints = { 1, 2 })
	void errorsOfGivesIncorrectValueAtTheTimeZoneOneTimeWhenAWorkflowWithScriptsHasAnUnknownOne(int scripts) {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(IntStream.range(0, scripts).mapToObj(i -> new Script("script_" + i)).toArray(OrderEntry[]::new))
			.withTimeZone("Europe/Atlantis");

		List<ReportedError> errors = errorsOf(workflow, FakeRunScriptEngine.thatGives(PREPARED));

		assertErrors(errors, "null /settings/timeZone incorrect-value");
		assertFalse(errors.getFirst().message().contains("Atlantis"), "the zone name in the message");
	}

	@Test
	void errorsOfGivesIncorrectValueAtTheTimeZoneWhenOnlyABodyHasAScriptAndTheTimeZoneIsUnknown() {
		WorkflowFixture workflow = WorkflowFixture.withOrder(new Step("request_1"))
			.withRequestBody("request_1", "{ \"day\": { \"$oc_script\": { \"code\": \"return 5;\" } } }")
			.withTimeZone("Europe/Atlantis");

		assertErrors(errorsOf(workflow, FakeRunScriptEngine.thatGives(PREPARED)),
				"null /settings/timeZone incorrect-value");
	}

	/** A host can have only an offset as its time zone, and this offset is then the default of a workflow. */
	@Test
	void errorsOfGivesNoErrorWhenTheTimeZoneOfAWorkflowWithAScriptIsAnOffset() {
		WorkflowFixture workflow = WorkflowFixture.withOrder(new Script("script_1")).withTimeZone("GMT+01:00");

		assertErrors(errorsOf(workflow, FakeRunScriptEngine.thatGives(PREPARED)));
	}

	@Test
	void errorsOfGivesNoErrorWhenAWorkflowWithoutAScriptHasAnUnknownTimeZone() {
		WorkflowFixture workflow = WorkflowFixture.withAnIfAndAParallel().withTimeZone("Europe/Atlantis");

		assertErrors(errorsOf(workflow, FakeRunScriptEngine.thatGives(PREPARED)));
	}

	/** The preparation of each code takes 25 minutes on the clock of the engine, so less time stays for each later wait. */
	@Test
	void errorsOfLetsEachScriptWaitOnlyUntilTheLatestStartTimeOfTheRun() {
		MovedClock clock = new MovedClock(START_BEFORE.minus(Duration.ofHours(1)));
		FakeRunScriptEngine scriptEngine = FakeRunScriptEngine.thatGives(_ -> {
			clock.moveTo(clock.instant().plus(Duration.ofMinutes(25)));
			return PREPARED;
		});

		Optional<List<ReportedError>> errors = errorsOf(aRunWith3Scripts(), scriptEngine, clock);

		assertEquals(List.of(Duration.ofMinutes(60), Duration.ofMinutes(35), Duration.ofMinutes(10)),
				scriptEngine.waits());
		assertEquals(Optional.of(List.of()), errors);
	}

	/** Core shows such a run as failed with a reason of its own, so the mistake of the first script is not necessary. */
	@Test
	void errorsOfGivesNothingAndExaminesNoMoreCodesWhenTheWaitOfAScriptEndsAtTheLatestStartTime() {
		FakeRunScriptEngine scriptEngine = FakeRunScriptEngine
			.thatGives(code -> code.equals("return 1;") ? new ScriptPreparation.Incorrect(1)
					: new ScriptPreparation.NoFreeThread());

		Optional<List<ReportedError>> errors = errorsOf(aRunWith3Scripts(), scriptEngine,
				AN_HOUR_BEFORE);

		assertEquals(Optional.empty(), errors);
		assertEquals(List.of("return 1;", "return 2;"),
				scriptEngine.preparations().stream().map(Preparation::code).toList());
	}

	/** The script engine is free, so no wait ends. The time comes while the script engine examines the second code. */
	@ParameterizedTest(name = "{0} milliseconds after it")
	@ValueSource(ints = { 0, 1 })
	void errorsOfGivesNothingAndExaminesNoMoreCodesWhenTheLatestStartTimeComesDuringTheExaminationOfACode(int millis) {
		MovedClock clock = new MovedClock(START_BEFORE.minusMillis(1));
		FakeRunScriptEngine scriptEngine = FakeRunScriptEngine.thatGives(code -> {
			if (code.equals("return 2;")) {
				clock.moveTo(START_BEFORE.plusMillis(millis));
			}
			return PREPARED;
		});

		Optional<List<ReportedError>> errors = errorsOf(aRunWith3Scripts(), scriptEngine, clock);

		assertEquals(Optional.empty(), errors);
		assertEquals(List.of("return 1;", "return 2;"),
				scriptEngine.preparations().stream().map(Preparation::code).toList());
	}

	/**
	 * @param node   the JSON object of the node with the alias, with the word SCRIPT in place of the script
	 * @param script the code and the inputs of the script, as JSON
	 * @return a workflow with an IF and a Parallel, whose other nodes are correct
	 */
	private static WorkflowFixture aWorkflowWith(String alias, String node, String script) {
		return WorkflowFixture.withAnIfAndAParallel()
			.withConnector("tickets", aConnector(TICKETS).data())
			.withSecretVariable("token", MAIL, TICKETS)
			.withNode(alias, node.replace("SCRIPT", "{ \"$oc_script\": " + script + " }"));
	}

	/** @return a workflow with a correct request and then the script node */
	private static WorkflowFixture aScriptNode(String node) {
		return WorkflowFixture.withOrder(new Step("getTickets_1"), new Script("script_1"))
			.withSecretVariable("token", MAIL)
			.withNode("script_1", node);
	}

	private static List<ReportedError> errorsOf(WorkflowFixture workflow, RunScriptEngine scriptEngine) {
		return errorsOf(workflow, Optional.of(scriptEngine));
	}

	private static List<ReportedError> errorsOf(WorkflowFixture workflow, Optional<RunScriptEngine> scriptEngine) {
		RunPreparation preparation = preparationWith(scriptEngine);
		JobMessage message = workflow.jobMessage();
		return preparation.errorsOf(message, preparation.scriptsOf(message), AN_HOUR_BEFORE).orElseThrow();
	}

	private static Optional<List<ReportedError>> errorsOf(JobMessage message, RunScriptEngine scriptEngine, Clock clock) {
		RunPreparation preparation = preparationWith(Optional.of(scriptEngine));
		return preparation.errorsOf(message, preparation.scriptsOf(message), clock);
	}

	private static RunPreparation preparationWith(Optional<RunScriptEngine> scriptEngine) {
		return new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), scriptEngine);
	}

	/** Each script has its number as its code. */
	private static JobMessage aRunWith3Scripts() {
		return WorkflowFixture.withOrder(new Script("script_1"), new Script("script_2"), new Script("script_3"))
			.withNode("script_1", "{ \"type\": \"script\", \"code\": \"return 1;\" }")
			.withNode("script_2", "{ \"type\": \"script\", \"code\": \"return 2;\" }")
			.withNode("script_3", "{ \"type\": \"script\", \"code\": \"return 3;\" }")
			.jobMessage();
	}

}
