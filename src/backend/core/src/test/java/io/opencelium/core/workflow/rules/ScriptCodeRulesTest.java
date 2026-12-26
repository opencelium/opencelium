package io.opencelium.core.workflow.rules;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.testsupport.fake.FakeScriptEngine.Examined;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

/**
 * The rules of the code of a script, which use the result of the script engine.
 * <ul>
 * <li>A syntax error gives {@code script-syntax} at the code, with the number of the line. The message is the cause as the
 * script engine gives it, 200 characters or less. Without a cause, the message is the fixed one, and there is no line. Each
 * script has only the first error of its code.</li>
 * <li>A check above a limit gives {@code script-outside-limits} at the code, and the rules examine no more code after it.
 * The same code applies to more than 50,000 characters in 1 code, 500,000 characters in all codes of a draft and 500
 * scripts in a draft. A character is a Unicode code point. The last 2 limits belong to the draft, so their error is at the
 * nodes and names no node, and the script engine examines no code.</li>
 * <li>An installation without a script engine gives {@code script-service-missing} for a script in a new or changed
 * node.</li>
 * <li>The script engine gets the code as the OpenCelium user sent it, with the names of the inputs, and never the code of a
 * node without a change. All checks of 1 examination have 5 seconds together to wait for a thread.</li>
 * </ul>
 * The script engine of these tests is a fake one, which gives each result that the real one can give.
 */
class ScriptCodeRulesTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SYNTAX = "script-syntax";

	private static final String OUTSIDE_LIMITS = "script-outside-limits";

	private static final String SERVICE_MISSING = "script-service-missing";

	private static final ScriptCheck CORRECT = new ScriptCheck.Correct();

	private static final ScriptCheck INCORRECT = new ScriptCheck.Incorrect("expecting ';'", 1);

	private static final ScriptCheck ABOVE_LIMIT = new ScriptCheck.AboveLimit();

	private static final String SMALL_CODE = "return 5;";

	/** 1 character that needs 2 UTF-16 units. */
	private static final String SMILE = "\uD83D\uDE00";

	/** The place of the code of a script node. */
	private static final String CODE_OF_SCRIPT_1 = "/draft/nodes/script_1/code";

	@Test
	void examineGivesTheCauseAndTheLineAtTheCodeWhenAScriptHasASyntaxError() {
		FakeScriptEngine engine = FakeScriptEngine
			.thatGives(new ScriptCheck.Incorrect("unexpected token in expression: ';'", 2));

		CheckResult result = examine(Map.of("script_1", script("const x = 1;\nconst y = ;")), engine);

		assertThat(result.errors()).singleElement()
			.returns("script_1", Finding::alias)
			.returns(CODE_OF_SCRIPT_1, Finding::path)
			.returns(SYNTAX, error -> error.code().code())
			.returns("unexpected token in expression: ';'", Finding::message)
			.returns(2, Finding::line)
			.returns(null, Finding::position);
		assertThat(result.warnings()).as("the warnings").isEmpty();
	}

	@Test
	void examineGivesTheErrorAtTheCodeWhenAScriptOfAFieldHasASyntaxError() {
		CheckResult result = examine(Map.of("request_1", requestWithAScript("const y = ;")),
				FakeScriptEngine.thatGives(INCORRECT));

		assertThat(result.errors()).singleElement()
			.returns("request_1", Finding::alias)
			.returns("/draft/nodes/request_1/request/body/Phone/$oc_script/code", Finding::path)
			.returns(SYNTAX, error -> error.code().code())
			.returns(1, Finding::line);
	}

	@Test
	void examineGivesNoLineWhenTheScriptEngineGivesOnlyTheCause() {
		CheckResult result = examine(Map.of("script_1", script("return /(/;")),
				FakeScriptEngine.thatGives(new ScriptCheck.Incorrect("expecting ')'", null)));

		assertThat(result.errors()).singleElement()
			.returns(SYNTAX, error -> error.code().code())
			.returns("expecting ')'", Finding::message)
			.returns(null, Finding::line);
	}

	@Test
	void examineGivesTheFixedMessageWithoutALineWhenTheScriptEngineGivesNoCause() {
		CheckResult result = examine(Map.of("script_1", script("return 5;")),
				FakeScriptEngine.thatGives(new ScriptCheck.Incorrect(null, null)));

		assertThat(result.errors()).singleElement()
			.returns(SYNTAX, error -> error.code().code())
			.returns(null, Finding::line)
			.satisfies(error -> assertThat(error.message()).isNotBlank().isEqualTo(error.code().message()));
	}

	/** The last cause has a character of 2 UTF-16 units at each place from 199 on, and no half of one can stay. */
	@Test
	void examineGivesAMessageOf200CharactersOrLessWhenTheCauseIsLonger() {
		String longest = "a".repeat(200);

		assertThat(messageOf(longest)).isEqualTo(longest);
		assertThat(messageOf("a".repeat(150) + "b".repeat(51))).startsWith("a".repeat(150)).hasSizeLessThanOrEqualTo(200);
		assertThat(messageOf("a".repeat(100_000))).startsWith("a".repeat(150)).hasSizeLessThanOrEqualTo(200);
		assertThat(messageOf("a".repeat(199) + SMILE.repeat(50))).startsWith("a".repeat(150))
			.matches(StoredJson::keepsText, "has no half of a character")
			.matches(message -> message.codePointCount(0, message.length()) <= 200, "has 200 characters or less");
	}

	@Test
	void examineGives1ErrorForEachScriptWhenMoreThan1ScriptHasASyntaxError() {
		FakeScriptEngine engine = FakeScriptEngine
			.thatGives(code -> code.contains("= ;") ? INCORRECT : CORRECT);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("script_1", script("const a = ;"));
		nodes.put("script_2", script("const b = 5;"));
		nodes.put("request_1", requestWithAScript("const c = ;"));
		nodes.put("script_3", script("const d = ;"));

		CheckResult result = examine(nodes, engine);

		assertThat(result.errors()).extracting(Finding::alias).containsExactlyInAnyOrder("script_1", "request_1",
				"script_3");
		assertThat(result.errors()).extracting(error -> error.code().code()).containsOnly(SYNTAX);
		assertThat(engine.examinedCodes()).containsExactlyInAnyOrder("const a = ;", "const b = 5;", "const c = ;",
				"const d = ;");
	}

	/** Core replaces nothing in the code, so the script engine gets each character of it. */
	@Test
	void examineGivesTheScriptEngineTheCodeAsSentAndTheNamesOfItsInputs() {
		FakeScriptEngine engine = FakeScriptEngine.thatGives(CORRECT);
		String code = "\n\tconst a = '{#getUser_1.rs.body.$}' + '{token}';\r\nreturn a + tickets.length + limit;  ";
		String node = script(code).replaceFirst("\\{", "{ \"inputs\": { \"tickets\": [], \"limit\": \"{token}\" },");

		CheckResult result = examine(Map.of("script_1", node, "request_1", requestWithAScript(SMALL_CODE)), engine);

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(engine.examined()).extracting(Examined::code, Examined::inputs)
			.containsExactlyInAnyOrder(tuple(code, List.of("tickets", "limit")),
					tuple(SMALL_CODE, List.of()));
	}

	/** The script engine would refuse each code, and each error of the field comes from another rule. */
	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', textBlock = """
			{ "type": "script" }                     | missing-field
			{ "type": "script", "code": 5 }          | wrong-type
			{ "type": "script", "code": " \\n " }    | invalid-value
			""")
	void examineGivesOnlyTheErrorOfTheFieldWhenTheCodeIsNoText(String node, String code) {
		FakeScriptEngine engine = FakeScriptEngine.thatGives(INCORRECT);

		CheckResult result = examine(Map.of("script_1", node), engine);

		assertThat(codesOf(result)).containsExactly(code);
		assertThat(engine.examined()).as("the codes that the script engine examined").isEmpty();
	}

	/** No variable can have the name of the input. */
	@Test
	void examineGivesTheErrorOfTheInputWhenAnInputNameIsIncorrect() {
		CheckResult result = examine(Map.of("script_1", """
				{ "type": "script", "code": "return 5;", "inputs": { "class": 5, "tickets": 5 } }
				"""), FakeScriptEngine.thatGives(CORRECT));

		assertThat(codesOf(result)).containsExactly("invalid-input-name");
	}

	/** The check of the code needs the most time, so it comes after each other rule. */
	@Test
	void examineGivesTheErrorOfTheCodeAfterTheErrorsOfTheOtherRules() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("script_1", script("const a = ;"));
		nodes.put("script_2", "{ \"type\": \"script\", \"code\": \"return 5;\", \"colour\": \"red\" }");
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/reports",
				  "request": { "body": "{#getUser_9.rs.body.$}" } }
				""");

		CheckResult result = examine(nodes,
				FakeScriptEngine.thatGives(code -> code.contains("= ;") ? INCORRECT : CORRECT));

		assertThat(codesOf(result)).hasSize(3).contains("unknown-field", "reference-unknown-node").endsWith(SYNTAX);
	}

	/** The message must help the OpenCelium user, so it cannot name only the largest number of inputs. */
	@Test
	void examineGivesScriptOutsideLimitsAtTheCodeWhenTheCheckIsAboveALimit() {
		CheckResult result = examine(Map.of("script_1", script(SMALL_CODE)), FakeScriptEngine.thatGives(ABOVE_LIMIT));

		assertThat(result.errors()).singleElement()
			.returns("script_1", Finding::alias)
			.returns(CODE_OF_SCRIPT_1, Finding::path)
			.returns(OUTSIDE_LIMITS, error -> error.code().code())
			.returns(null, Finding::line)
			.extracting(Finding::message, STRING)
			.satisfiesAnyOf(message -> assertThat(message).doesNotContainIgnoringCase("input"),
					message -> assertThat(message).containsIgnoringCase("time").containsIgnoringCase("memory"));
	}

	@Test
	void examineExaminesNoMoreCodeWhenACheckIsAboveALimit() {
		FakeScriptEngine engine = FakeScriptEngine.thatGives(ABOVE_LIMIT);

		CheckResult result = examine(Map.of("script_1", script("return 1;"), "script_2", script("return 2;"), "request_1",
				requestWithAScript("return 3;")), engine);

		assertThat(codesOf(result)).containsExactly(OUTSIDE_LIMITS);
		assertThat(engine.examined()).as("the codes that the script engine examined").hasSize(1);
	}

	/** The script engine would refuse each code, so the error of the length is the only one of the long code. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a", SMILE })
	void examineGivesOnlyScriptOutsideLimitsWhenACodeHasMoreThan50000Characters(String character) {
		assertThat(codesOf(examine(Map.of("script_1", script(codeOf(50_000, character))),
				FakeScriptEngine.thatGives(CORRECT))))
			.as("50,000 characters")
			.isEmpty();

		CheckResult result = examine(Map.of("script_1", script(codeOf(50_001, character))),
				FakeScriptEngine.thatGives(INCORRECT));

		assertThat(result.errors()).singleElement()
			.returns("script_1", Finding::alias)
			.returns(CODE_OF_SCRIPT_1, Finding::path)
			.returns(OUTSIDE_LIMITS, error -> error.code().code());
	}

	/** 1 of the 10 codes with 50,000 characters is the value of a field. The code of the last script has 1 character. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a", SMILE })
	void examineGivesScriptOutsideLimitsWhenTheCodesOfADraftHaveMoreThan500000Characters(String character) {
		FakeScriptEngine engine = FakeScriptEngine.thatGives(INCORRECT);
		Map<String, String> nodes = scripts(9, codeOf(50_000, character));
		nodes.put("request_1", requestWithAScript(codeOf(50_000, character)));
		assertThat(codesOf(examine(nodes, FakeScriptEngine.thatGives(CORRECT)))).as("500,000 characters").isEmpty();
		nodes.put("script_last", script(";"));

		CheckResult result = examine(nodes, engine);

		assertOnlyTheErrorOfTheDraft(result, engine);
	}

	/** The limits are those of the draft, so the scripts of the nodes without a change count too. */
	@Test
	void examineGivesScriptOutsideLimitsWhenADraftHasMoreThan500Scripts() {
		FakeScriptEngine engine = FakeScriptEngine.thatGives(INCORRECT);
		Map<String, String> stored = scripts(499, SMALL_CODE);
		Map<String, String> nodes = new LinkedHashMap<>(stored);
		nodes.put("request_1", requestWithAScript(SMALL_CODE));
		assertThat(codesOf(examine(nodes, stored, Optional.of(FakeScriptEngine.thatGives(CORRECT))))).as("500 scripts")
			.isEmpty();
		nodes.put("script_last", script(SMALL_CODE));

		CheckResult result = examine(nodes, stored, Optional.of(engine));

		assertOnlyTheErrorOfTheDraft(result, engine);
	}

	/** The new name of a node is no change of it. An earlier script engine accepted the stored codes. */
	@Test
	void examineExaminesNoCodeWhenANodeHasNoChange() {
		FakeScriptEngine engine = FakeScriptEngine.thatGives(INCORRECT);
		Map<String, String> stored = Map.of("script_1", script("const a = ;"), "request_1",
				requestWithAScript("const b = ;"));
		Map<String, String> sent = Map.of("script_1", script("const a = ;").replace("{", "{ \"name\": \"Count\", "),
				"request_1", requestWithAScript("const b = ;"));

		CheckResult result = examine(sent, stored, Optional.of(engine));

		assertThat(codesOf(result)).isEmpty();
		assertThat(engine.examined()).as("the codes that the script engine examined").isEmpty();
	}

	/** The second node has the same code and a new input, which is a variable of this code. */
	@Test
	void examineExaminesOnlyTheCodeOfTheChangedAndTheNewNodes() {
		FakeScriptEngine engine = FakeScriptEngine.thatGives(INCORRECT);
		Map<String, String> stored = Map.of("script_1", script("return 1;"), "script_2", script("return 2;"), "script_3",
				script("return 3;"));
		Map<String, String> sent = Map.of("script_1", script("return 1;"), "script_2",
				script("return 2;").replace("{", "{ \"inputs\": { \"limit\": 5 }, "), "script_3", script("return 30;"),
				"script_4", script("return 4;"));

		CheckResult result = examine(sent, stored, Optional.of(engine));

		assertThat(result.errors()).extracting(Finding::alias)
			.containsExactlyInAnyOrder("script_2", "script_3", "script_4");
		assertThat(engine.examinedCodes()).containsExactlyInAnyOrder("return 2;", "return 30;", "return 4;");
	}

	@ParameterizedTest(name = "changed: {0}")
	@ValueSource(booleans = { false, true })
	void examineGivesScriptServiceMissingWhenAnInstallationWithoutAScriptEngineGetsANewOrChangedScript(boolean changed) {
		Map<String, String> stored = changed
				? Map.of("script_1", script("return 1;"), "request_1", requestWithAScript("return 2;")) : Map.of();

		CheckResult result = examine(
				Map.of("script_1", script(SMALL_CODE), "request_1", requestWithAScript(SMALL_CODE)), stored,
				Optional.empty());

		assertThat(result.errors()).extracting(Finding::alias).containsExactlyInAnyOrder("script_1", "request_1");
		assertThat(codesOf(result)).containsOnly(SERVICE_MISSING);
	}

	@Test
	void examineGivesNoErrorWhenAnInstallationWithoutAScriptEngineGetsNoNewScript() {
		Map<String, String> stored = Map.of("script_1", script(SMALL_CODE), "request_1", requestWithAScript(SMALL_CODE));
		Map<String, String> sent = new LinkedHashMap<>(stored);
		sent.put("request_2", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");

		assertThat(codesOf(examine(sent, stored, Optional.empty()))).isEmpty();
	}

	@Test
	void examineGivesTheChecks5SecondsTogetherWhenTheyWaitForAThread() {
		FakeScriptEngine engine = FakeScriptEngine.thatWaitsBeforeEachCheck(Duration.ofSeconds(1));

		CheckResult result = examine(Map.of("script_1", script("return 1;"), "script_2", script("return 2;"), "request_1",
				requestWithAScript("return 3;")), engine);

		assertThat(codesOf(result)).isEmpty();
		assertThat(engine.examined()).extracting(Examined::longestWait).containsExactly(Duration.ofSeconds(5),
				Duration.ofSeconds(4), Duration.ofSeconds(3));
	}

	/** The limit belongs to the draft, so the error has the place of all nodes, and no code needs a check. */
	private static void assertOnlyTheErrorOfTheDraft(CheckResult result, FakeScriptEngine engine) {
		assertThat(result.errors()).singleElement()
			.returns(null, Finding::alias)
			.returns("/draft/nodes", Finding::path)
			.returns(OUTSIDE_LIMITS, error -> error.code().code());
		assertThat(engine.examined()).as("the codes that the script engine examined").isEmpty();
	}

	private static String messageOf(String cause) {
		CheckResult result = examine(Map.of("script_1", script(SMALL_CODE)),
				FakeScriptEngine.thatGives(new ScriptCheck.Incorrect(cause, 1)));
		assertThat(result.errors()).hasSize(1);
		return result.errors().getFirst().message();
	}

	/** The JSON text of a script node without an input. */
	private static String script(String code) {
		return "{ \"type\": \"script\", \"code\": " + JSON.writeValueAsString(code) + " }";
	}

	/** The JSON text of a raw request with a script without an input in its body. */
	private static String requestWithAScript(String code) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com/reports\", \"request\": {"
				+ " \"body\": { \"Phone\": { \"$oc_script\": { \"code\": " + JSON.writeValueAsString(code) + " } } } } }";
	}

	/** A comment with exactly the number of characters: 2 slashes, and then only the given character. */
	private static String codeOf(int characters, String character) {
		return "//" + character.repeat(characters - 2);
	}

	private static Map<String, String> scripts(int number, String code) {
		Map<String, String> nodes = new LinkedHashMap<>();
		IntStream.rangeClosed(1, number).forEach(i -> nodes.put("script_" + i, script(code)));
		return nodes;
	}

	/** Examines a new workflow. */
	private static CheckResult examine(Map<String, String> nodes, ScriptEngine engine) {
		return examine(nodes, Map.of(), Optional.of(engine));
	}

	/**
	 * @param nodes  the JSON text of each node of the body, by alias
	 * @param stored the JSON text of each node of the stored workflow, by alias; empty for a new workflow
	 */
	private static CheckResult examine(Map<String, String> nodes, Map<String, String> stored,
			Optional<ScriptEngine> engine) {
		return WorkflowRules.examine(bodyOf(nodes), storedNodes(stored), engine);
	}

	private static WorkflowBody bodyOf(Map<String, String> nodes) {
		return WorkflowBody.parse(WorkflowFixture.withNodes(nodes).toString().getBytes(UTF_8)).orElseThrow();
	}

	/** The nodes as a read of the database gives them after a save of a workflow with these nodes. */
	private static Map<String, Object> storedNodes(Map<String, String> nodes) {
		Map<?, ?> draft = (Map<?, ?>) bodyOf(nodes).fields().get("draft");
		Map<String, Object> byAlias = new LinkedHashMap<>();
		((Map<?, ?>) draft.get("nodes")).forEach((alias, node) -> byAlias.put((String) alias,
				StoredJson.fromStored(StoredJson.toStored(node))));
		return byAlias;
	}

	private static List<String> codesOf(CheckResult result) {
		return result.errors().stream().map(error -> error.code().code()).toList();
	}

}
