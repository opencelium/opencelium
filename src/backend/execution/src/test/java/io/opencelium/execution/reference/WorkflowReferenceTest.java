package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.RoundSelector.FixedRound;
import io.opencelium.execution.reference.RoundSelector.SameRound;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.Part;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;
import io.opencelium.execution.reference.WorkflowReference.Text;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A text of a node holds text and references. A reference names a part of the request ({@code rq}) or of the response
 * ({@code rs}) of a node, the {@code result} of a script node, the element or the number of a round of a LOOP, a part of
 * the start data ({@code webhook}), or a Global Param ({@code global}):
 * <ul>
 * <li>A round selector after the alias is {@code [*]}, a number, or the index of a LOOP.</li>
 * <li>A path starts with {@code $} and follows the path dialect of an invoker: 500 characters or less with
 * {@code body.} before it, no text {@code =~}, and no white space at the end. A bracket in it can hold the index of a
 * LOOP, and only a filter in it can have a function. A status code, {@code failed} and the number of a round have
 * no path. Each other reference can be without one, and it then names the full value, as with the path {@code $}.</li>
 * <li>{@code ?} at the end permits a missing value.</li>
 * <li><code>{##</code> gives the text <code>{#</code>. A brace that no {@code #} follows is text.</li>
 * </ul>
 * A reference with another form is incorrect, and the reader continues after it. A text of 1 MB is read without a
 * stack overflow and in a short time. No result shows a part of the text in its text form, because a value of a node
 * can be a credential.
 */
class WorkflowReferenceTest {

	/** 1 MB of characters. */
	private static final int MEGABYTE = 1_000_000;

	@ParameterizedTest(name = "{0}")
	@MethodSource("references")
	void readTextGivesTheReferenceWhenTheTextIsOneReference(String text, WorkflowReference reference) {
		assertEquals(List.of(new Found(reference)), partsOf(text));
	}

	static Stream<Arguments> references() {
		return Stream.of(
				arguments("{#createCI_1.rs.status}", nodeData(NodePart.RESPONSE_STATUS, "$")),
				arguments("{#createCI_1.rs.header.$.Location}", nodeData(NodePart.RESPONSE_HEADER, "$.Location")),
				arguments("{#createCI_1.rs.body.$.id}", nodeData(NodePart.RESPONSE_BODY, "$.id")),
				arguments("{#createCI_1.rs.body.$}", nodeData(NodePart.RESPONSE_BODY, "$")),
				arguments("{#createCI_1.rs.body.$.result[*]}", nodeData(NodePart.RESPONSE_BODY, "$.result[*]")),
				arguments("{#createCI_1.rs.body.$[?(@.state == 'open')].id}",
						nodeData(NodePart.RESPONSE_BODY, "$[?(@.state == 'open')].id")),
				arguments("{#createCI_1.rq.path.$.ticketId}", nodeData(NodePart.REQUEST_PATH, "$.ticketId")),
				arguments("{#createCI_1.rq.query.$.state}", nodeData(NodePart.REQUEST_QUERY, "$.state")),
				arguments("{#createCI_1.rq.header.$['X-Id']}", nodeData(NodePart.REQUEST_HEADER, "$['X-Id']")),
				arguments("{#createCI_1.rq.body.$.Title}", nodeData(NodePart.REQUEST_BODY, "$.Title")),
				arguments("{#loop_1.item.$.id}", new RoundElement("loop_1", path("$.id"), false)),
				arguments("{#loop_1.item.$}", new RoundElement("loop_1", path("$"), false)),
				arguments("{#loop_1.index}", new RoundNumber("loop_1", false)),
				arguments("{#Each-Ticket_2.index}", new RoundNumber("Each-Ticket_2", false)),
				arguments("{#webhook.query.$.id}", new StartData(StartPart.QUERY, path("$.id"), false)),
				arguments("{#webhook.header.$.Host}", new StartData(StartPart.HEADER, path("$.Host"), false)),
				arguments("{#webhook.body.$.id}", new StartData(StartPart.BODY, path("$.id"), false)),
				arguments("{#global.limit}", new GlobalParam("limit", path("$"), false)),
				arguments("{#global.limit.$.max}", new GlobalParam("limit", path("$.max"), false)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("referencesWithoutAPath")
	void readTextGivesTheFullValueWhenTheReferenceHasNoPath(String text, WorkflowReference reference) {
		assertEquals(List.of(new Text("a "), new Found(reference), new Text(" b")), partsOf("a " + text + " b"));
	}

	static Stream<Arguments> referencesWithoutAPath() {
		return Stream.of(arguments("{#createCI_1.rs.body}", nodeData(NodePart.RESPONSE_BODY, "$")),
				arguments("{#createCI_1.rq.body}", nodeData(NodePart.REQUEST_BODY, "$")),
				arguments("{#createCI_1.rs.header}", nodeData(NodePart.RESPONSE_HEADER, "$")),
				arguments("{#createCI_1.rq.path}", nodeData(NodePart.REQUEST_PATH, "$")),
				arguments("{#createCI_1.rq.query}", nodeData(NodePart.REQUEST_QUERY, "$")),
				arguments("{#createCI_1.rq.header}", nodeData(NodePart.REQUEST_HEADER, "$")),
				arguments("{#loop_1.item}", new RoundElement("loop_1", path("$"), false)),
				arguments("{#loop_1.item?}", new RoundElement("loop_1", path("$"), true)),
				arguments("{#webhook.query}", new StartData(StartPart.QUERY, path("$"), false)),
				arguments("{#webhook.header}", new StartData(StartPart.HEADER, path("$"), false)),
				arguments("{#webhook.body}", new StartData(StartPart.BODY, path("$"), false)),
				arguments("{#createCI_1.rs.body?}",
						new NodeData("createCI_1", List.of(), NodePart.RESPONSE_BODY, path("$"), true)),
				arguments("{#webhook.body?}", new StartData(StartPart.BODY, path("$"), true)),
				arguments("{#createCI_1[*][{#loop_2.index}].rs.body}", new NodeData("createCI_1",
						List.of(new EachRound(), new SameRound("loop_2")), NodePart.RESPONSE_BODY, path("$"), false)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("resultsOfAScript")
	void readTextGivesTheResultWhenTheReferenceNamesTheResultOfAScript(String text, WorkflowReference reference) {
		assertEquals(List.of(new Text("a "), new Found(reference), new Text(" b")), partsOf("a " + text + " b"));
	}

	static Stream<Arguments> resultsOfAScript() {
		return Stream.of(arguments("{#script_1.result}", resultOf(List.of(), path("$"), false)),
				arguments("{#script_1.result.$}", resultOf(List.of(), path("$"), false)),
				arguments("{#script_1.result.$.open}", resultOf(List.of(), path("$.open"), false)),
				arguments("{#script_1.result.$.tickets[?(@.state == 'open')].id}",
						resultOf(List.of(), path("$.tickets[?(@.state == 'open')].id"), false)),
				arguments("{#script_1.result?}", resultOf(List.of(), path("$"), true)),
				arguments("{#script_1.result.$.open?}", resultOf(List.of(), path("$.open"), true)),
				arguments("{#script_1[*].result.$.open}", resultOf(List.of(new EachRound()), path("$.open"), false)),
				arguments("{#script_1[-1].result}", resultOf(List.of(new FixedRound(-1)), path("$"), false)),
				arguments("{#script_1[*][{#loop_2.index}].result.$.open}",
						resultOf(List.of(new EachRound(), new SameRound("loop_2")), path("$.open"), false)),
				arguments("{#script_1.result.$.list[{#loop_1.index}].id}",
						resultOf(List.of(), path("$.list[{#loop_1.index}].id", "loop_1"), false)));
	}

	/** The first text is correct, and each other text has 1 difference to a correct one. */
	@Test
	void readTextGivesTheResultOnlyWhenTheReferenceToAResultHasACorrectForm() {
		assertEquals(List.of(new Found(resultOf(List.of(), path("$.open"), false))),
				partsOf("{#script_1.result.$.open}"));
		assertAll(Stream
			.of("{#script_1.result.}", "{#script_1.result.open}", "{#script_1.result[0]}", "{#script_1.result$}",
					"{#script_1.results}", "{#script_1.Result.$.open}", "{#script_1.rs.result}", "{#script_1.result.body}",
					"{#script_1.result.$.a b}", "{#script_1.result.$.list.length()}", "{#script_1[].result}",
					"{#webhook.result}", "{#global.result.open}", "{#run.result}", "{#script_1.result.$.open")
			.map(text -> () -> assertEquals(List.of(new Incorrect()), partsOf(text), text)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			$                                  | 0
			$.open                             | 0
			$.tickets[?(@.id)]                 | 1
			$.tickets[?(@.a && @.b)][?(@.c)]   | 3
			""")
	void filterConditionsGivesTheNumberOfTheConditionsWhenTheReferenceNamesTheResultOfAScript(String path,
			int conditions) {
		assertEquals(conditions, resultOf(List.of(), path(path), false).filterConditions());
	}

	/** The marker is in the alias, in a round selector and in a filter of the path, which can be a credential. */
	@Test
	void scriptResultToStringShowsNoPartOfTheText() {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");
		ScriptResult result = new ScriptResult(marker, List.of(new SameRound(marker)),
				path("$[?(@.key == '" + marker + "')]"), false);

		assertFalse(result.toString().contains(marker), "the text form of a result holds a part of the text");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("roundSelectors")
	void readTextGivesTheRoundSelectorsInTheirOrderWhenTheAliasHasRoundSelectors(String selectors,
			List<RoundSelector> rounds) {
		assertEquals(
				List.of(new Found(new NodeData("createCI_1", rounds, NodePart.RESPONSE_BODY, path("$.id"), false))),
				partsOf("{#createCI_1" + selectors + ".rs.body.$.id}"));
	}

	static Stream<Arguments> roundSelectors() {
		return Stream.of(arguments("[*]", List.of(new EachRound())), arguments("[0]", List.of(new FixedRound(0))),
				arguments("[12]", List.of(new FixedRound(12))), arguments("[-1]", List.of(new FixedRound(-1))),
				arguments("[{#loop_2.index}]", List.of(new SameRound("loop_2"))),
				arguments("[*][-1]", List.of(new EachRound(), new FixedRound(-1))),
				arguments("[{#loop_2.index}][*]", List.of(new SameRound("loop_2"), new EachRound())));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsWithAnIndex")
	void readTextGivesTheLoopOfEachIndexWhenABracketOfThePathHoldsAnIndex(String text, WorkflowReference reference) {
		assertEquals(List.of(new Found(reference)), partsOf(text));
	}

	static Stream<Arguments> pathsWithAnIndex() {
		return Stream.of(
				arguments("{#createCI_1.rs.body.$.result[{#loop_1.index}].id}",
						nodeData(NodePart.RESPONSE_BODY, "$.result[{#loop_1.index}].id", "loop_1")),
				arguments("{#createCI_1.rs.body.$[{#loop_1.index}]}",
						nodeData(NodePart.RESPONSE_BODY, "$[{#loop_1.index}]", "loop_1")),
				arguments("{#createCI_1.rs.body.$[{#loop_1.index}].lines[{#loop_2.index}].id}",
						nodeData(NodePart.RESPONSE_BODY, "$[{#loop_1.index}].lines[{#loop_2.index}].id", "loop_1",
								"loop_2")),
				arguments("{#loop_1.item.$.lines[{#loop_2.index}]}",
						new RoundElement("loop_1", path("$.lines[{#loop_2.index}]", "loop_2"), false)),
				arguments("{#webhook.body.$.ids[{#loop_1.index}]}",
						new StartData(StartPart.BODY, path("$.ids[{#loop_1.index}]", "loop_1"), false)),
				arguments("{#global.teams.$[{#loop_1.index}]}",
						new GlobalParam("teams", path("$[{#loop_1.index}]", "loop_1"), false)));
	}

	/** The question mark is no part of the path. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("optionalReferences")
	void readTextGivesAnOptionalReferenceWhenTheReferenceEndsWithAQuestionMark(String text,
			WorkflowReference reference) {
		assertEquals(List.of(new Found(reference)), partsOf(text));
	}

	static Stream<Arguments> optionalReferences() {
		return Stream.of(
				arguments("{#createCI_1[*].rs.body.$.id?}", new NodeData("createCI_1", List.of(new EachRound()),
						NodePart.RESPONSE_BODY, path("$.id"), true)),
				arguments("{#createCI_1.rs.body.$[?(@.state)]?}", new NodeData("createCI_1", List.of(),
						NodePart.RESPONSE_BODY, path("$[?(@.state)]"), true)),
				arguments("{#loop_1.item.$.email?}", new RoundElement("loop_1", path("$.email"), true)),
				arguments("{#webhook.body.$.id?}", new StartData(StartPart.BODY, path("$.id"), true)),
				arguments("{#global.limit?}", new GlobalParam("limit", path("$"), true)),
				arguments("{#global.limit.$.max?}", new GlobalParam("limit", path("$.max"), true)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$['id?']", "$[?(@.state)]", "$[?(@.state == '?')].id" })
	void readTextGivesNoOptionalReferenceWhenAQuestionMarkIsInsideThePath(String path) {
		assertEquals(List.of(new Found(nodeData(NodePart.RESPONSE_BODY, path))),
				partsOf("{#createCI_1.rs.body." + path + "}"));
	}

	/** Only the end of the reference decides these results: the path dialect permits each path. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$['a}b']", "$[\"a}b\"]", "$['a{b']", "$['a{#b']", "$[?(@.a == '}')]",
			"$[?(@.a == {\"b\":1})]", "$['it\\'s}']", "$.it's" })
	void readTextGivesThePathWithItsBracesWhenABraceOfThePathIsQuotedOrClosesABraceOfThePath(String path) {
		assertEquals(List.of(new Found(nodeData(NodePart.RESPONSE_BODY, path)), new Text(" open")),
				partsOf("{#createCI_1.rs.body." + path + "} open"));
	}

	/**
	 * A filter has 1 condition more than it has {@code &&} and {@code ||}. The count takes these characters in a quoted
	 * text too, so that it is never too low.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{#loop_1.index}                                              | 0
			{#createCI_1.rs.status?}                                     | 0
			{#createCI_1.rs.body.$.id?}                                  | 0
			{#createCI_1.rs.body.$[?(@.a)]}                              | 1
			{#createCI_1.rq.body.$[?(@.a == 1)].id?}                     | 1
			{#createCI_1.rs.body.$[ ?(@.a)][?(@.b)]}                     | 2
			{#createCI_1.rs.body.$[?(@.a && @.b OR !@.c)]}               | 3
			{#createCI_1.rs.body.$[?(@.a[?(@.b)])]}                      | 2
			{#createCI_1.rs.body.$['id?']}                               | 1
			{#createCI_1.rs.body.$[?(@.a == '? && OR')]}                 | 4
			{#loop_1.item.$[?(@.a && @.b)]}                              | 2
			{#webhook.body.$[?(@.a)]}                                    | 1
			{#global.teams.$[?(@.a)][{#loop_1.index}]}                   | 1
			""")
	void filterConditionsGivesTheNumberOfTheConditionsInEachFilterOfThePath(String form, int conditions) {
		String text = form.replace("OR", "||");
		assertEquals(List.of(conditions), partsOf(text)
			.stream()
			.map(part -> ((Found) part).reference().filterConditions())
			.toList());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithReferences")
	void readTextGivesTheTextAroundTheReferencesWhenATextHoldsReferences(String text, List<Part> parts) {
		assertEquals(parts, partsOf(text));
	}

	static Stream<Arguments> textsWithReferences() {
		Found index = new Found(new RoundNumber("loop_1", false));
		Found id = new Found(new RoundElement("loop_1", path("$.id"), false));
		return Stream.of(arguments("Ticket {#loop_1.item.$.id}", List.of(new Text("Ticket "), id)),
				arguments("{#loop_1.item.$.id} == 'open'", List.of(id, new Text(" == 'open'"))),
				arguments("{#loop_1.index}{#loop_1.item.$.id}", List.of(index, id)),
				arguments("a {#loop_1.index} b {#loop_1.item.$.id} c",
						List.of(new Text("a "), index, new Text(" b "), id, new Text(" c"))),
				arguments("{url}/tickets/{#loop_1.index}", List.of(new Text("{url}/tickets/"), index)),
				arguments("{#loop_1.index}}", List.of(index, new Text("}"))));
	}

	/** A placeholder, a brace, a number sign and JSON are text. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "open", " ", "{token}", "Basic {token}", "#loop_1.index", "{ #loop_1.index}", "{", "}{",
			"{\"a\": {\"b\": 1}}", "createCI_1.rs.body.$.id" })
	void readTextGivesOneTextWhenTheTextHoldsNoReference(String text) {
		assertEquals(List.of(new Text(text)), partsOf(text));
	}

	@Test
	void readTextGivesNoPartWhenTheTextIsEmpty() {
		assertEquals(List.of(), partsOf(""));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithTheEscape")
	void readTextGivesTheStartOfAReferenceAsTextWhenASecondNumberSignFollowsIt(String text, List<Part> parts) {
		assertEquals(parts, partsOf(text));
	}

	static Stream<Arguments> textsWithTheEscape() {
		Found index = new Found(new RoundNumber("loop_1", false));
		return Stream.of(arguments("{##", List.of(new Text("{#"))),
				arguments("{##createCI_1.rs.body.$.id}", List.of(new Text("{#createCI_1.rs.body.$.id}"))),
				arguments("a {## b {## c", List.of(new Text("a {# b {# c"))),
				arguments("{###", List.of(new Text("{##"))),
				arguments("{##{#loop_1.index}", List.of(new Text("{#"), index)),
				arguments("{#loop_1.index}{##", List.of(index, new Text("{#"))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {
			// No alias, no data, or an unknown part.
			"{#}", "{#createCI_1}", "{#createCI_1.}", "{#.rs.body.$.id}", "{#createCI_1.rs}", "{#createCI_1.rs.}",
			"{#createCI_1.body.$.id}", "{#createCI_1.text.$.id}", "{#createCI_1.rs.text.$.id}",
			"{#createCI_1.rs.path.$.id}", "{#createCI_1.rs.query.$.id}", "{#createCI_1.rq.status}",
			"{#createCI_1.RS.body.$.id}", "{# createCI_1.rs.body.$.id}", "{#create CI.rs.body.$.id}",
			// A LOOP, the start data and a Global Param.
			"{#loop_1.item.id}", "{#loop_1.number}", "{#loop_1.index.id}", "{#webhook}", "{#webhook.path.$.id}",
			"{#webhook.status}", "{#webhook.rs.body.$.id}", "{#webhook.body.id}", "{#global}", "{#global.}",
			"{#global.limit.max}", "{#global.my limit}",
			// The reserved word run, which no node can have as its alias and which has no data.
			"{#run.rs.body.$.id}", "{#run.startedAt}",
			// A path without its start.
			"{#createCI_1.rs.body.}", "{#createCI_1.rs.body.?}", "{#createCI_1.rs.body.id}", "{#createCI_1.rs.body[0]}",
			"{#createCI_1.rs.body$}", "{#createCI_1.rs.bodyId}", "{#webhook.body.}", "{#createCI_1.rs.header.}",
			"{#createCI_1.rs.header.Location}", "{#createCI_1.rq.queryId}", "{#webhook.query.id}", "{#webhook.header[0]}",
			"{#loop_1.item.}", "{#loop_1.item.?}", "{#loop_1.item[0]}", "{#loop_1.item$}", "{#loop_1.items}",
			// A path for data that has none.
			"{#createCI_1.rs.status.$}", "{#loop_1.index.$}" })
	void readTextGivesIncorrectWhenTheReferenceHasAWrongForm(String text) {
		assertEquals(List.of(new Incorrect()), partsOf(text));
	}

	/** The last row is 1 larger than the largest number that an index of a path can have. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "[a]", "['a']", "[1.5]", "[0:2]", "[0,1]", "[**]", "[?(@.a)]", "[loop_2.index]",
			"[{#loop_2}]", "[{#loop_2.item.$.id}]", "[{#createCI_2.rs.status}]", "[{#global.limit}]", "[0", "0]",
			"[2147483648]" })
	void readTextGivesIncorrectWhenARoundSelectorHasAWrongForm(String selector) {
		assertEquals(List.of(new Incorrect()),
				partsOf("{#createCI_1" + selector + ".rs.body.$.id}"));
	}

	/** Only a node with a request or a response has a value for each round. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#loop_1[*].item.$.id}", "{#loop_1[0].index}", "{#webhook[0].body.$.id}",
			"{#global[0].limit}", "{#loop_1[*].item}", "{#webhook[0].query}" })
	void readTextGivesIncorrectWhenOtherDataThanTheDataOfANodeHasARoundSelector(String text) {
		assertEquals(List.of(new Incorrect()), partsOf(text));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$x", "$.", "$.result[", "$.a b", "$.id ", "$[?(@.a =~ /x/)]", "$['=~']", "$[?(@.a ==)]",
			"$.result[{#loop_1.item.$.id}]", "$.result[{#global.limit}]", "$.result[{#loop_1}]" })
	void readTextGivesIncorrectWhenThePathIsOutsideThePathDialect(String path) {
		assertEquals(List.of(new Incorrect()), partsOf("{#createCI_1.rs.body." + path + "}"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.rs.body.", "{#createCI_1.rs.header.", "{#createCI_1[*].rq.body.",
			"{#loop_1.item.", "{#webhook.body.", "{#global.teams." })
	void readTextGivesIncorrectWhenThePathHasAFunctionOtherThanLengthInAFilter(String start) {
		assertAll(Stream
			.of("$.items.length()}", "$.items.length()?}", "$..id.sum()}", "$.items.first().id}",
					"$.items[?(@.prices.sum() > 100)].id}")
			.map(path -> () -> assertEquals(List.of(new Incorrect()), partsOf(start + path), path)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("referencesWithAFunctionInAFilterOrInAName")
	void readTextGivesTheReferenceWhenAFunctionIsInAFilterOrInAName(String text, WorkflowReference reference) {
		assertEquals(List.of(new Found(reference)), partsOf(text));
	}

	static Stream<Arguments> referencesWithAFunctionInAFilterOrInAName() {
		String filter = "$[?(@.tags.length() == 2)].id";
		String name = "$['length()']";
		return Stream.of(arguments("{#createCI_1.rs.body." + filter + "}", nodeData(NodePart.RESPONSE_BODY, filter)),
				arguments("{#createCI_1.rq.body." + name + "}", nodeData(NodePart.REQUEST_BODY, name)),
				arguments("{#loop_1.item." + filter + "}", new RoundElement("loop_1", path(filter), false)),
				arguments("{#webhook.body." + name + "}", new StartData(StartPart.BODY, path(name), false)),
				arguments("{#global.teams." + filter + "}", new GlobalParam("teams", path(filter), false)));
	}

	/** The limit is the limit of an invoker: 500 characters, from {@code body.$}. */
	@Test
	void readTextGivesTheReferenceOnlyWhenThePathHas500CharactersOrLess() {
		String path500 = "$['" + "a".repeat(500 - "body.$['']".length()) + "']";
		String path501 = "$['" + "a".repeat(501 - "body.$['']".length()) + "']";

		assertEquals(List.of(new Found(nodeData(NodePart.RESPONSE_BODY, path500))),
				partsOf("{#createCI_1.rs.body." + path500 + "}"));
		assertEquals(List.of(new Incorrect()), partsOf("{#createCI_1.rs.body." + path501 + "}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithAnIncorrectReference")
	void readTextContinuesAfterTheReferenceWhenAReferenceIsIncorrect(String text, List<Part> parts) {
		assertEquals(parts, partsOf(text));
	}

	static Stream<Arguments> textsWithAnIncorrectReference() {
		Found index = new Found(new RoundNumber("loop_1", false));
		return Stream.of(
				arguments("a {#x} b {#loop_1.index}",
						List.of(new Text("a "), new Incorrect(), new Text(" b "), index)),
				arguments("{#loop_1.index} {#x}{#y}",
						List.of(index, new Text(" "), new Incorrect(), new Incorrect())));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#", "{#createCI_1.rs.body.$.id", "{#createCI_1.rs.body.$['id}", "{#x and more text",
			"{#createCI_1[{#loop_1.index}.rs.body.$.id" })
	void readTextGivesIncorrectForTheRestOfTheTextWhenAReferenceHasNoClosingBrace(String reference) {
		assertEquals(List.of(new Text("Ticket "), new Incorrect()),
				partsOf("Ticket " + reference));
	}

	/**
	 * A reader that uses recursion overflows the stack for these texts, and a reader that starts again at each opening
	 * brace needs many minutes.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectTextsOf1Megabyte")
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void readTextGivesIncorrectInAShortTimeWhenAnIncorrectReferenceHas1Megabyte(String form, String text) {
		assertEquals(List.of(new Incorrect()), partsOf(text));
	}

	static Stream<Arguments> incorrectTextsOf1Megabyte() {
		return Stream.of(arguments("starts of references without an end", "{#".repeat(MEGABYTE / 2)),
				arguments("round selectors in round selectors", "{#a[".repeat(MEGABYTE / 4)),
				arguments("a path with quoted braces", "{#a.rs.body.$['" + "}{".repeat(MEGABYTE / 2) + "']}"),
				arguments("a path with nested filters", "{#a.rs.body.$" + "[?(@.a".repeat(MEGABYTE / 6) + "}"),
				arguments("a path with many indexes",
						"{#a.rs.body.$" + "[{#loop_1.index}]".repeat(MEGABYTE / 17) + "}"));
	}

	@Test
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void readTextGivesTheTextAndTheReferenceInAShortTimeWhenTheTextHas1MegabyteOfOpeningBraces() {
		String braces = "{".repeat(MEGABYTE) + " ";

		assertEquals(List.of(new Text(braces), new Found(new RoundNumber("loop_1", false))),
				partsOf(braces + "{#loop_1.index}"));
	}

	/** The second column has a star in place of each character of a reference, also of one with a wrong form. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{#global.id}                        | ************
			a {#global.id} b {#x} c             | a ************ b **** c
			{#a.rs.body.$['a}b']}/x             | *********************/x
			{#a.rs.body.$[{#loop_1.index}].id}/x | **********************************/x
			{##global.id} {#global.id}          | {##global.id} ************
			{token} {#global.id                 | {token} ***********
			a {#                                | a **
			{token} abc                         | {token} abc
			""")
	void positionsInGivesEachCharacterOfTheReferencesWhenATextHoldsReferences(String text, String marked) {
		StringBuilder found = new StringBuilder(text);
		WorkflowReference.positionsIn(text).stream().forEach(i -> found.setCharAt(i, '*'));

		assertEquals(marked, found.toString());
	}

	/** The reader of a path needs many seconds for these references. */
	@Test
	@Timeout(value = 4, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void positionsInGivesEachCharacterInAShortTimeWhenTheTextHas200000WrongPaths() {
		String text = "{#webhook.body.$x}".repeat(200_000);

		assertEquals(text.length(), WorkflowReference.positionsIn(text).cardinality());
	}

	/**
	 * The marker is in each place that a text can give to a result: a text, an incorrect reference, a path, an alias, a
	 * round selector, an index and the name of a Global Param. The test examines each value alone too, because a value
	 * can hide the text form of a value in it.
	 */
	@Test
	void readTextGivesValuesWithoutAPartOfTheTextInTheirTextFormWhenTheTextHoldsACredential() {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");
		Text text = new Text("Bearer " + marker + " ");
		ReferencePath filter = path("$[?(@.key == '" + marker + "')]");
		ReferencePath index = path("$[{#" + marker + ".index}]", marker);
		SameRound round = new SameRound(marker);
		List<WorkflowReference> references = List.of(new StartData(StartPart.BODY, filter, false),
				new NodeData(marker, List.of(), NodePart.RESPONSE_BODY, path("$.id"), false),
				new NodeData("createCI_1", List.of(round), NodePart.RESPONSE_BODY, index, false),
				new RoundElement(marker, path("$.id"), false), new RoundNumber(marker, false),
				new GlobalParam(marker, path("$"), false));

		List<Part> parts = partsOf("""
				Bearer MARKER {#MARKER}{#webhook.body.$[?(@.key == 'MARKER')]}{#MARKER.rs.body.$.id}\
				{#createCI_1[{#MARKER.index}].rs.body.$[{#MARKER.index}]}{#MARKER.item.$.id}{#MARKER.index}\
				{#global.MARKER}""".replace("MARKER", marker));

		assertEquals(Stream.concat(Stream.of(text, new Incorrect()), references.stream().map(Found::new)).toList(),
				parts);
		assertAll(Stream.of(parts, references, List.of(filter, index, round))
			.flatMap(List::stream)
			.map(value -> () -> assertFalse(value.toString().contains(marker),
					"the text form of " + value.getClass().getSimpleName() + " holds a part of the text")));
	}

	/** Each part of the text, in the order of the iterator. */
	private static List<Part> partsOf(String text) {
		List<Part> parts = new ArrayList<>();
		WorkflowReference.readText(text).forEach(parts::add);
		return parts;
	}

	/** A part of the request or of the response of {@code createCI_1}, without a round selector. */
	private static NodeData nodeData(NodePart part, String path, String... indexLoops) {
		return new NodeData("createCI_1", List.of(), part, path(path, indexLoops), false);
	}

	/** The result of {@code script_1}. */
	private static ScriptResult resultOf(List<RoundSelector> rounds, ReferencePath path, boolean optional) {
		return new ScriptResult("script_1", rounds, path, optional);
	}

	private static ReferencePath path(String text, String... indexLoops) {
		return new ReferencePath(text, Arrays.asList(indexLoops));
	}

}
