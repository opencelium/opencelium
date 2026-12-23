package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The 2 places of a node that can give the media type of its body: the field {@code contentType} and the header
 * {@code Content-Type}. A workflow can have both, and it gets a warning at the header when the 2 give different kinds
 * of a body. Only a readable media type without a reference and without a placeholder gives a kind, and a placeholder
 * exists only in a connector operation. A header name is not case-sensitive.
 * <p>
 * Each test compares the examination of a save with the one of the read of a stored workflow.
 */
class ContentTypeRulesTest {

	private static final String ALIAS = "node_1";

	private static final String HEADERS = "/draft/nodes/" + ALIAS + "/request/header/";

	private static final String MISMATCH = "content-type-mismatch";

	@ParameterizedTest(name = "{0}: field {1}, header {2}")
	@CsvSource(delimiter = '|', textBlock = """
			request   | application/json                  | text/plain
			request   | application/json                  | application/xml
			request   | application/x-www-form-urlencoded | application/json
			request   | text/plain                        | application/vnd.api+json
			request   | multipart/form-data               | application/x-www-form-urlencoded
			request   | application/json                  | text/plain; charset={name}
			operation | application/json                  | text/xml; charset=utf-8
			""")
	void examineAndWarningsOfGiveAWarningWhenTheFieldAndTheHeaderGiveDifferentKinds(String type, String field,
			String header) {
		Found warning = new Found(ALIAS, HEADERS + "Content-Type", MISMATCH);

		assertThat(warningsOfTheSaveAndTheRead(node(type, field, header("Content-Type", quoted(header)))))
			.containsExactly(warning);
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "content-type", "CONTENT-TYPE", "Content-Type " })
	void examineAndWarningsOfGiveAWarningWhenTheNameOfTheHeaderHasOtherLettersOrSpaces(String name) {
		assertThat(warningsOfTheSaveAndTheRead(node("request", "application/json", header(name, "\"text/plain\""))))
			.containsExactly(new Found(ALIAS, HEADERS + name, MISMATCH));
	}

	@ParameterizedTest(name = "{0}: field {1}, header {2}")
	@CsvSource(delimiter = '|', textBlock = """
			request   | application/json               | "application/json; charset=utf-8"
			request   | application/json               | "application/vnd.api+json"
			request   | text/plain                     | "image/png"
			request   | application/json               | "{#global.mediaType}"
			request   | application/json               | "text/plain; charset={#global.charset}"
			request   | text/{#global.subtype}         | "application/json"
			request   | text/plain; a={#global.part}   | "application/json"
			operation | application/json               | "{mediaType}"
			operation | application/json               | "text/plain; charset={charset}"
			operation | text/plain; charset={charset}  | "application/json"
			request   | application/json               | "plain text"
			request   | json                           | "text/plain"
			request   | application/json               | 5
			request   | application/json               | null
			request   | application/json               | [ "text/plain" ]
			""")
	void examineAndWarningsOfGiveNoWarningWhenTheKindIsTheSameOrTheFieldOrTheHeaderGivesNone(String type, String field,
			String header) {
		assertThat(warningsOfTheSaveAndTheRead(node(type, field, header("Content-Type", header)))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "request", "operation" })
	void examineAndWarningsOfGiveNoWarningWhenANodeHasOnlyTheHeader(String type) {
		assertThat(warningsOfTheSaveAndTheRead(node(type, null, header("Content-Type", "\"text/plain\"")))).isEmpty();
	}

	@Test
	void examineAndWarningsOfGiveNoWarningWhenOnlyTheNameOfAnotherHeaderHoldsContentType() {
		assertThat(warningsOfTheSaveAndTheRead(
				node("request", "application/json", header("X-Content-Type-Options", "\"text/plain\""))))
			.isEmpty();
	}

	/**
	 * A result has 100 warnings or less. A node can have more headers with this name than that, because the spaces around
	 * the name differ, and they must not hide that the OpenCelium user cannot use the connector.
	 */
	@Test
	void examineAndWarningsOfKeepTheWarningOfTheConnectorWhenMoreHeadersThanTheLimitHaveAnotherKind() {
		WorkflowBody body = bodyOf(node("operation", "application/json", headersWithSpaces(200, "text/plain")));
		Map<?, ?> draft = (Map<?, ?>) body.fields().get("draft");
		Map<String, Object> storedNodes = Map.of(ALIAS, ((Map<?, ?>) draft.get("nodes")).get(ALIAS));

		CheckResult save = WorkflowRules.examine(body, storedNodes, _ -> Set.of(), GlobalVariableRules::eachUsable);
		CheckResult read = WorkflowRules.warningsOf(body, _ -> Set.of(), GlobalVariableRules::eachUsable);

		assertThat(save.errors()).as("the errors of the save").isEmpty();
		assertThat(save.warnings()).hasSize(100)
			.filteredOn(warning -> warning.code() == CheckCode.CONNECTOR_NOT_USABLE)
			.hasSize(1);
		assertThat(read.warnings()).as("the warnings of the read").isEqualTo(save.warnings());
	}

	/** Spaces around a name give many headers with the same name, and each one is compared with the same long field. */
	@Test
	@Timeout(value = 4, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void examineStopsInAShortTimeWhenManyHeadersAreComparedWithAFieldOf2Megabytes() {
		String headers = headersWithSpaces(1_500, "application/json");
		String field = "application/json; a=" + "{".repeat(2_000_000);

		CheckResult result = WorkflowRules.examine(bodyOf(node("operation", field, headers)));

		assertThat(result.errors()).isEmpty();
		assertThat(result.warnings()).isEmpty();
	}

	/** @param field the text of the field {@code contentType}; {@code null} for a node without it */
	private static String node(String type, String field, String headers) {
		String connector = type.equals("operation") ? "\"connector\": \"6f1c2a\", " : "";
		String contentType = field == null ? "" : "\"contentType\": " + quoted(field) + ", ";
		return "{ \"type\": \"" + type + "\", " + connector + contentType + "\"method\": \"POST\","
				+ " \"url\": \"https://api.example.com/tickets\", \"request\": { \"header\": " + headers + " } }";
	}

	/** @param value the JSON text of the value of the header */
	private static String header(String name, String value) {
		return "{ " + quoted(name) + ": " + value + " }";
	}

	/** The JSON text of headers whose names differ only in the number of spaces after {@code Content-Type}. */
	private static String headersWithSpaces(int count, String mediaType) {
		return IntStream.rangeClosed(1, count)
			.mapToObj(spaces -> quoted("Content-Type" + " ".repeat(spaces)) + ": " + quoted(mediaType))
			.collect(Collectors.joining(", ", "{ ", " }"));
	}

	private static String quoted(String text) {
		return "\"" + text + "\"";
	}

	/** The warnings of a workflow with 1 node, which has no error. A save and a read give the same warnings. */
	private static List<Found> warningsOfTheSaveAndTheRead(String node) {
		WorkflowBody body = bodyOf(node);
		CheckResult save = WorkflowRules.examine(body);
		CheckResult read = WorkflowRules.warningsOf(body);
		assertThat(save.errors()).as("the errors of the save").isEmpty();
		assertThat(read.errors()).as("the errors of the read").isEmpty();
		assertThat(read.warnings()).as("the warnings of the read").isEqualTo(save.warnings());
		return save.warnings()
			.stream()
			.map(warning -> new Found(warning.alias(), warning.path(), warning.code().code()))
			.toList();
	}

	private static WorkflowBody bodyOf(String node) {
		return WorkflowBody.parse(WorkflowFixture.withNode(ALIAS, node).toString().getBytes(UTF_8)).orElseThrow();
	}

	/** A warning with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
