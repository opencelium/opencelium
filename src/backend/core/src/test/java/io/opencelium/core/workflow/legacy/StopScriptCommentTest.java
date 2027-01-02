package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.OldTemplateFiles;
import io.opencelium.core.testsupport.fixture.StopScripts;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.COPY;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.container;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBindingFrom;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.methodOfOpenCelium4;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.webhook;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFromAndTo;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withLanguage;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlBody;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static io.opencelium.core.workflow.legacy.ConvertedTemplate.EACH_CODE_CORRECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The lines for the nodes in the comment of a stop script. `#FFCFB5` is the color of `tickets_read_1`, and no method
/// has the color `#00AA11`. No LOOP has the letter `x`.
class StopScriptCommentTest {

	private static final String MARKER = "Marker4711";

	private static final String READER = "/draft/nodes/objects_make_1";

	private static final String TITLE = READER + "/request/body/title";

	private static final String CONDITION = "/draft/nodes/if_1/condition";

	private static final String ITEMS = "/draft/nodes/loop_1/items";

	private static final String OLD_REFERENCE = "{%#FFCFB5.(response).body.$.result[x].id%}";

	private static final String NODE_LINE = "// #FFCFB5: tickets_read_1";

	private static final String COLOR = "#B3E5FC";

	private static final String LABEL = "The other step";

	@ParameterizedTest(name = "{0}")
	@MethodSource("oldParts")
	void convertNamesTheNodeBetweenTheOldPartAndTheLastLineWhenTheOldPartHasAKnownColor(String place, String cause,
			ObjectNode step, String pointer, String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), step));

		assertThat(converted.stopScripts()).containsOnlyKeys(pointer);
		assertThat(converted.stopScripts().get(pointer))
			.isEqualTo("// " + old + "\n" + NODE_LINE + "\n" + StopScripts.lastLine(cause));
	}

	static Stream<Arguments> oldParts() {
		String withoutBraces = "#FFCFB5.(response).body.$.result[x].id";
		String ofAnError = "{%#FFCFB5.(response).fail.href%}";
		String dates = "{%#FFCFB5.(response).body.$.due%} > current_date()";
		String list = "for #FFCFB5.(response).body.$.result[x].ids[]";
		String object = "forin {%#FFCFB5.(response).body.$.groups[x]%}";
		String parts = "{%#FFCFB5.(response).body.$.names%} SplitString '|'";
		String withALongPath = "{%#FFCFB5.(response).body.$." + "a".repeat(495) + "%}";
		return Stream.of(
				arguments("a field of the body without braces", "unknown-round",
						withFields(reader("1"), "{ \"title\": \"" + withoutBraces + "\" }"), TITLE, withoutBraces),
				arguments("a field of the body", "unknown-round",
						withFields(reader("1"), "{ \"title\": \"" + OLD_REFERENCE + "\" }"), TITLE, OLD_REFERENCE),
				arguments("a header", "unknown-round",
						withHeader(reader("1"), "{ \"X-Ticket\": \"" + OLD_REFERENCE + "\" }"),
						READER + "/request/header/X-Ticket", OLD_REFERENCE),
				arguments("a parameter of the query", "unknown-round",
						withEndpoint(reader("1"), "{url}/objects?ticket=" + OLD_REFERENCE),
						READER + "/request/query/ticket", OLD_REFERENCE),
				arguments("the URL", "other", withEndpoint(reader("1"), ofAnError), READER + "/url", ofAnError),
				arguments("a condition", "dates", condition("1", dates), CONDITION, dates),
				arguments("the list of a LOOP", "unknown-round", loop("1").put("expression", list), ITEMS, list),
				arguments("the object of a LOOP", "unknown-round", loop("1").put("expression", object), ITEMS, object),
				arguments("the text of a LOOP", "list", loop("1").put("expression", parts), ITEMS, parts),
				arguments("a long path of the list of a LOOP", "refused",
						loop("1").put("expression", "for " + withALongPath), ITEMS, "for " + withALongPath),
				arguments("a long path of the object of a LOOP", "refused",
						loop("1").put("expression", "forin " + withALongPath), ITEMS, "forin " + withALongPath));
	}

	/// The other texts of such a part can be a credential.
	@ParameterizedTest(name = "{0}")
	@MethodSource("partsWithoutTheirOldText")
	void convertGivesOnlyTheLineOfTheNodeWhenTheStopScriptCannotShowItsOldPart(String part, ObjectNode step,
			String pointer) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), step));

		assertThat(converted.stopScripts()).containsOnlyKeys(pointer);
		assertThat(StopScripts.commentOf(converted.stopScripts().get(pointer))).containsExactly(NODE_LINE);
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	static Stream<Arguments> partsWithoutTheirOldText() {
		String text = MARKER + " {%#FFCFB5.(response).body.$.id%} {%#FFCFB5.(response).body.$.name%}";
		String fields = "{ \"ticket\": { \"title\": \"" + text + "\" } }";
		ObjectNode withAListAsTheType = withFields(reader("1"), fields);
		((ObjectNode) withAListAsTheType.at("/request/body")).put("type", "array");
		ObjectNode withAFormWithoutItsHeader = withFields(reader("1"), fields);
		((ObjectNode) withAFormWithoutItsHeader.at("/request/body")).put("format", "x-www-form-urlencoded");
		ObjectNode withATextAsTheBody = reader("1");
		((ObjectNode) withATextAsTheBody.get("request")).put("body", text);
		ObjectNode withAListAsTheBody = reader("1");
		((ObjectNode) withAListAsTheBody.get("request")).putArray("body").add(text);
		ObjectNode withoutAnHttpMethod = withFields(reader("1"), fields);
		((ObjectNode) withoutAnHttpMethod.get("request")).remove("method");
		String body = READER + "/request/body";
		String script = "/draft/nodes/script_1";
		return Stream.of(arguments("an XML body", withXmlBody(withFields(reader("1"), fields)), body),
				arguments("a body of the type array", withAListAsTheType, body),
				arguments("a form body without its header", withAFormWithoutItsHeader, body),
				arguments("a text as the body", withATextAsTheBody, body),
				arguments("a list as the body", withAListAsTheBody, body),
				arguments("a field with the key of a script",
						withFields(reader("1"),
								"{ \"title\": { \"$oc_script\": { \"code\": \"" + text + "\" } } }"),
						TITLE),
				arguments("a URL with a paging value",
						withEndpoint(reader("1"), "{url}/" + MARKER + "/@{page}/{%#FFCFB5.(response).body.$.id%}"),
						READER + "/url"),
				arguments("a parameter of the query with an encoded placeholder",
						withEndpoint(reader("1"),
								"{url}/objects?note=" + MARKER + "%7Btoken%7D{%#FFCFB5.(response).body.$.id%}"),
						READER + "/request/query/note"),
				arguments("a webhook step", withFields(webhook("1", "start.billing"), fields), script),
				arguments("a step with an unknown type",
						withFields(method("1", "files.copy").put("methodType", "FTP"), fields), script),
				arguments("a step without an HTTP method", withoutAnHttpMethod, script),
				arguments("an operator with an unknown type",
						condition("1", "{%#FFCFB5.(response).body.$.state%} = '" + MARKER + "'").put("type", "switch"),
						script));
	}

	/// These parts have another form than their field, and each of them can hold a credential.
	@ParameterizedTest(name = "{0}")
	@MethodSource("partsInAnotherForm")
	void convertNamesTheNodesAndShowsNoOtherTextWhenAPartHasAnotherForm(String part, ObjectNode file, String pointer,
			List<String> comment) {
		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(pointer);
		assertThat(StopScripts.commentOf(converted.stopScripts().get(pointer))).containsExactlyElementsOf(comment);
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	static Stream<Arguments> partsInAnotherForm() {
		String otherNode = "// #E6A8D7: users_read_1";
		String variableLine = "// VAR_0 = #FFCFB5.(response).body.$.result[0].id";
		String reference = "#E6A8D7.(response).body.$." + MARKER;
		String script = "RESULT_VAR = VAR_0.trim();";

		ObjectNode condition = condition("1");
		condition.putArray("expression").add("#FFCFB5.(response).body.$.id").add(MARKER);
		ObjectNode loop = loop("1");
		loop.putObject("expression").put("list", "#FFCFB5.(response).body.$.ids").put("note", MARKER);

		ObjectNode otherLine = fieldBinding("#9EC798", "body.$.title", script);
		withVariables(otherLine,
				otherLine.at("/enhancement/expertVar").stringValue() + "\n//var total = " + reference + ";");
		ObjectNode noObject = fieldBinding("#9EC798", "body.$.title").put("enhancement", reference);
		ObjectNode noCode = fieldBinding("#9EC798", "body.$.title");
		((ObjectNode) noCode.get("enhancement")).putArray("expertCode").add(reference);
		ObjectNode noList = fieldBinding("#9EC798", "body.$.title", script);
		((ObjectNode) noList.get("enhancement")).putArray("expertVar").add("//var VAR_0 = " + reference + ";");

		return Stream.of(
				arguments("the expression of an IF that is no text", withSteps(tickets(), condition), CONDITION,
						List.of(NODE_LINE)),
				arguments("the expression of a LOOP that is no text", withSteps(tickets(), loop), ITEMS,
						List.of(NODE_LINE)),
				arguments("a variable line in another form", withTheBinding(otherLine), TITLE,
						List.of("// " + script, variableLine, NODE_LINE, otherNode)),
				arguments("an enhancement that is no object", withTheBinding(noObject), TITLE,
						List.of(NODE_LINE, otherNode)),
				arguments("a code that is no text", withTheBinding(noCode), TITLE,
						List.of(variableLine, NODE_LINE, otherNode)),
				arguments("a list of variables that is no text", withTheBinding(noList), TITLE,
						List.of("// " + script, NODE_LINE, otherNode)));
	}

	/// The body itself has no reference: only the field binding reads the other step.
	@Test
	void convertNamesTheNodeOfAFieldBindingWhenTheStopScriptStandsForTheFullBody() {
		ObjectNode reader = withXmlBody(withFields(reader("1").put("color", "#9EC798"), "{ \"title\": \"a\" }"));
		ObjectNode file = withFieldBindings(withSteps(tickets(), reader),
				fieldBindingFrom(List.of("#FFCFB5.(response).body.$.id"), "#9EC798", "body.$.title", COPY));

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(READER + "/request/body");
		assertThat(StopScripts.commentOf(converted.stopScripts().get(READER + "/request/body")))
			.containsExactly(NODE_LINE);
	}

	@Test
	void convertNamesTheNodeOfEachFieldBindingWhen2OfThemFillTheSameField() {
		ObjectNode reader = withFields(reader("2").put("color", "#9EC798"), "{ \"title\": \"New\" }");
		ObjectNode file = withFieldBindings(withSteps(tickets(), theOtherStep("1", "users.read"), reader),
				fieldBindingFrom(List.of("#FFCFB5.(response).body.$.id"), "#9EC798", "body.$.title", COPY),
				fieldBindingFrom(List.of(COLOR + ".(response).body.$.id"), "#9EC798", "body.$.title", COPY));

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(StopScripts.commentOf(converted.stopScripts().get(TITLE))).contains(NODE_LINE,
				"// " + COLOR + ": users_read_1");
	}

	/// The stop script takes the place of the list, also of the element that no field binding fills.
	@Test
	void convertNamesTheNodeOfEachElementWhenAStopScriptTakesThePlaceOfAListWithAPagingValue() {
		ObjectNode reader = withFields(reader("2").put("color", "#9EC798"),
				"{ \"ids\": [ \"a\", \"" + COLOR + ".(response).body.$.id\", \"@{page}\" ] }");
		ObjectNode file = withFieldBindings(withSteps(tickets(), theOtherStep("1", "users.read"), reader),
				fieldBindingFrom(List.of("#FFCFB5.(response).body.$.id"), "#9EC798", "body.$.ids[0]", COPY));

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(READER + "/request/body/ids");
		assertThat(StopScripts.commentOf(converted.stopScripts().get(READER + "/request/body/ids")))
			.contains(NODE_LINE, "// " + COLOR + ": users_read_1");
	}

	/// The converter removes the header with the paging value, so the node that it makes has no reference.
	@Test
	void convertNamesTheNodeOfARemovedPagingValueWhenAStopScriptTakesThePlaceOfTheStep() {
		ObjectNode step = withHeader(reader("1"), "{ \"X-Page\": \"{%#FFCFB5.(response).body.$.id%}@{page}\" }");
		((ObjectNode) step.get("request")).remove("method");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), step));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1");
		assertThat(StopScripts.commentOf(converted.stopScripts().get("/draft/nodes/script_1")))
			.containsExactly(NODE_LINE);
	}

	@Test
	void convertNamesTheNodeOfItsOwnEntryInEachStopScriptWhenAStepChanges2GlobalVariables() {
		ObjectNode step = method("1", "users.read").put("color", "#E6A8D7");
		step.putObject("globalWrites")
			.put("global.lastTicket", "#FFCFB5.(response).body.$.id")
			.put("global.lastUser", "#E6A8D7.(response).body.$.id");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), step));

		assertThat(converted.stopScripts().values()).extracting(StopScripts::commentOf)
			.containsExactlyInAnyOrder(List.of(NODE_LINE), List.of("// #E6A8D7: users_read_1"));
	}

	/// The text around a reference can be a credential.
	@Test
	void convertNamesTheNodeWithoutTheTextAroundTheReferenceWhenAValueHasMoreText() {
		ObjectNode reader = withFields(
				withHeader(withEndpoint(reader("1"), "{url}/" + MARKER + "/" + OLD_REFERENCE),
						"{ \"X-Token\": \"Bearer " + MARKER + OLD_REFERENCE + "\" }"),
				"{ \"title\": \"" + OLD_REFERENCE + " " + MARKER + "\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), reader));

		assertThat(converted.stopScripts())
			.containsOnlyKeys(READER + "/url", READER + "/request/header/X-Token", TITLE)
			.allSatisfy((_, code) -> assertThat(StopScripts.commentOf(code)).containsExactly(NODE_LINE));
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	/// 2 methods have the color `#B3E5FC`, so it names neither of them.
	@Test
	void convertGives1LineForEachKnownColorAndNoneForAnotherColorWhenAConditionHasMoreReferences() {
		String old = "{%#FFCFB5.(response).body.$.state%} = 'a' || {%#FFCFB5.(response).body.$.due%} > current_date()"
				+ " || {%#E6A8D7.(response).body.$.state%} = 'b' || {%#00AA11.(response).body.$.state%} = 'c'"
				+ " || {%#B3E5FC.(response).body.$.state%} = 'd'";

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), withXmlResponse(method("1", "users.read").put("color", "#E6A8D7")),
					method("2", "tickets.find").put("color", "#B3E5FC"),
					method("3", "tickets.close").put("color", "#B3E5FC"), condition("4", old)));

		assertThat(converted.stopScripts()).containsOnlyKeys(CONDITION);
		assertThat(StopScripts.commentOf(converted.stopScripts().get(CONDITION)))
			.containsExactlyInAnyOrder("// " + old, NODE_LINE, "// #E6A8D7: users_read_1")
			.startsWith("// " + old);
	}

	@Test
	void convertGivesALineOnlyForTheOtherColorWhenAColorHasMoreCharactersThanAReadableReference() {
		String longColor = "#" + "F".repeat(2_000);
		String old = "{%" + longColor + ".(response).body.$.due%} > current_date()"
				+ " || {%#FFCFB5.(response).body.$.due%} = 'a'";

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), method("1", "users.read").put("color", longColor), condition("2", old)));

		assertThat(StopScripts.commentOf(converted.stopScripts().get(CONDITION))).containsExactly("// " + old,
				NODE_LINE);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesWithTheOtherStep")
	void convertNamesTheAliasThatTheStepHasInTheDraftWhenTheStepStandsBeforeOrAfterItsReader(String place,
			ObjectNode file) {
		ConvertedTemplate converted = ConvertedTemplate.of(file);

		List<String> withTheLabel = converted.aliasesOf("operation")
			.stream()
			.filter(alias -> LABEL.equals(converted.node(alias).get("name")))
			.toList();
		assertThat(withTheLabel).as("the nodes with the label").hasSize(1);
		assertThat(StopScripts.commentOf(converted.stopScripts().get(TITLE))).containsExactly(
				"// #B3E5FC.(response).body.$.result[x].id", "// #B3E5FC: " + withTheLabel.getFirst());
	}

	static Stream<Arguments> filesWithTheOtherStep() {
		return Stream.of(
				arguments("directly before", withSteps(theOtherStep("0", "tickets.find"), readerOfTheOtherStep("1"))),
				arguments("directly after", withSteps(readerOfTheOtherStep("0"), theOtherStep("1", "tickets.find"))),
				arguments("later in a LOOP, with the name of an earlier step",
						withSteps(tickets(), readerOfTheOtherStep("1"), loop("2"),
								theOtherStep("2_0", "tickets.read"))),
				arguments("before a later step with the same name",
						withSteps(readerOfTheOtherStep("0"), theOtherStep("1", "tickets.read"),
								method("2", "tickets.read"))),
				arguments("later, with the name of the earlier IF",
						withSteps(tickets(), condition("1"), readerOfTheOtherStep("2"), theOtherStep("3", "if"))),
				arguments("the reader itself",
						withSteps(tickets(), readerOfTheOtherStep("1").put("color", COLOR).put("label", LABEL))),
				arguments("in the other container",
						withFromAndTo(
								container(OldTemplateFiles.DESK, "Service Desk",
										withTheReference(methodOfOpenCelium4("0", "objects.make"))),
								container(OldTemplateFiles.CMDB, "CMDB",
										methodOfOpenCelium4("0", "tickets.find").put("color", COLOR)
											.put("label", LABEL)))));
	}

	/// A stop script replaces such a step, so its alias names no node.
	@ParameterizedTest(name = "{0}, at the index {1}")
	@MethodSource("stepsThatAStopScriptReplaces")
	void convertGivesNoLineForTheStepWhenAStopScriptReplacesIt(String rule, String index, ObjectNode step) {
		String old = "{%#B3E5FC.(response).body.$.state%} = 'a' || {%#FFCFB5.(response).body.$.state%} = 'b'";

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(tickets(), step, condition("2", old)));

		assertThat(StopScripts.commentOf(converted.stopScripts().get(CONDITION))).containsExactly("// " + old,
				NODE_LINE);
	}

	static Stream<Arguments> stepsThatAStopScriptReplaces() {
		return Stream.of("1", "3").flatMap(index -> {
			ObjectNode withoutAnHttpMethod = theOtherStep(index, "tickets.close");
			((ObjectNode) withoutAnHttpMethod.get("request")).remove("method");
			ObjectNode withoutAUrl = theOtherStep(index, "tickets.close");
			((ObjectNode) withoutAUrl.get("request")).remove("endpoint");
			return Stream.of(arguments("without an HTTP method", index, withoutAnHttpMethod),
					arguments("without a URL", index, withoutAUrl),
					arguments("a webhook step", index, webhook(index, "start.billing").put("color", COLOR)),
					arguments("a step with an unknown type", index,
							theOtherStep(index, "files.copy").put("methodType", "FTP")));
		});
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "x", "\n", "\uD83D\uDE00" })
	void convertCutsTheOldTextAndNotTheLineOfTheNodeWhenTheCommentIsTooLongForAScript(String character) {
		String start = "{%#FFCFB5.(response).body.$.due%} > current_date()";

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(tickets(), condition("1", start + character.repeat(60_000))));

		String code = converted.stopScripts().get(CONDITION);
		assertThat(code).startsWith("// " + start);
		assertThat(StopScripts.commentOf(code)).contains(NODE_LINE);
		assertThat(code.codePointCount(0, code.length())).as("the number of the characters").isBetween(49_000, 50_000);
	}

	/// The 60 lines have more than 56,000 characters.
	@Test
	void convertLeavesOutTheLastLinesAndCutsNoOtherOneWhenTheLinesOfTheVariablesAloneAreTooLong() {
		List<String> references = IntStream.range(0, 60)
			.mapToObj(i -> "#FFCFB5.(response).body.$." + "a".repeat(900) + i)
			.toList();

		ConvertedTemplate converted = ConvertedTemplate.of(
				ConvertedScript
					.fileWith(withLanguage(ConvertedScript.bindingFrom(references, "RESULT_VAR = VAR_0"), "python3")),
				EACH_CODE_CORRECT);

		String code = ConvertedScript.stopScriptOf(converted);
		assertAreTheFirstLines(linesWith("// VAR_", code), 50,
				IntStream.range(0, 60).mapToObj(i -> "// VAR_" + i + " = " + references.get(i)).toList());
		assertThat(code.length()).as("the number of the characters").isLessThanOrEqualTo(50_000);
	}

	/// The 2,500 lines have more than 70,000 characters.
	@Test
	void convertLeavesOutTheLastLinesAndCutsNoOtherOneWhenTheLinesOfTheNodesAloneAreTooLong() {
		List<String> colors = IntStream.range(0, 2_500).mapToObj("#%06X"::formatted).toList();
		String old = colors.stream()
			.map(color -> "{%" + color + ".(response).fail.code%} = 1")
			.collect(Collectors.joining(" || "));
		Stream<ObjectNode> methods = IntStream.range(0, 2_500)
			.mapToObj(i -> method(String.valueOf(i), "tickets.read").put("color", colors.get(i)));

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(Stream.concat(methods, Stream.of(condition("2500", old))).toArray(ObjectNode[]::new)));

		String code = converted.stopScripts().get(CONDITION);
		assertAreTheFirstLines(linesWith("// #", code), 1_600,
				IntStream.range(0, 2_500).mapToObj(i -> "// " + colors.get(i) + ": tickets_read_" + (i + 1)).toList());
		assertThat(code.length()).as("the number of the characters").isLessThanOrEqualTo(50_000);
	}

	private static List<String> linesWith(String start, String code) {
		return StopScripts.commentOf(code).stream().filter(line -> line.startsWith(start)).toList();
	}

	private static void assertAreTheFirstLines(List<String> lines, int least, List<String> all) {
		assertThat(lines.size()).as("the number of the lines").isBetween(least, all.size() - 1);
		assertThat(lines).isEqualTo(all.subList(0, lines.size()));
	}

	private static ObjectNode tickets() {
		return method("0", "tickets.read").put("color", "#FFCFB5");
	}

	private static ObjectNode reader(String index) {
		return method(index, "objects.make");
	}

	private static ObjectNode readerOfTheOtherStep(String index) {
		return withTheReference(reader(index));
	}

	private static ObjectNode withTheReference(ObjectNode reader) {
		return withFields(reader, "{ \"title\": \"" + COLOR + ".(response).body.$.result[x].id\" }");
	}

	/// `binding` fills the field `title` of the reader, and `users_read_1` has the color `#E6A8D7`.
	private static ObjectNode withTheBinding(ObjectNode binding) {
		ObjectNode reader = withFields(reader("2").put("color", "#9EC798"), "{ \"title\": \"New\" }");
		return withFieldBindings(withSteps(tickets(), method("1", "users.read").put("color", "#E6A8D7"), reader),
				binding);
	}

	private static ObjectNode theOtherStep(String index, String name) {
		return method(index, name).put("color", COLOR).put("label", LABEL);
	}

}
