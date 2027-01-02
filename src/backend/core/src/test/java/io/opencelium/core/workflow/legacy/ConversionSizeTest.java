package io.opencelium.core.workflow.legacy;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.OldTemplateFiles;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBindingFrom;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// A conversion that reads a text again for each reference needs minutes for these files.
@Timeout(60)
class ConversionSizeTest {

	private static final int LIMIT = 10 * 1024 * 1024;

	private static final int LOOPS_IN_EACH_OTHER = 19;

	private static final int REFUSED_NUMBERS = 250;

	private static final String READER = "objects_make_1";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/// The first conversion of a JVM loads classes, and their bytes count too.
	@BeforeAll
	static void loadTheClasses() {
		convert(ConvertedTemplate.bodyOf(ConvertedCondition.fileWith("<state> AllowList 'op%,a_c'")));
	}

	/// The `rest` comes after the part that is above the limit. A conversion that looks at the limit only at its end
	/// would convert it too, and a file of 10 MB could then fill the memory of core.
	@ParameterizedTest(name = "{0}")
	@MethodSource("growingFiles")
	void convertRefusesTheFileWithoutAWorkForTheRestWhenTheResultGrowsAboveTheLimit(String part,
			GrowingFile growingFile) {
		WorkflowBody onlyAboveTheLimit = ConvertedTemplate.bodyOf(growingFile.withTheRest(false));
		WorkflowBody withTheRest = ConvertedTemplate.bodyOf(growingFile.withTheRest(true));

		Measured first = convert(onlyAboveTheLimit);
		Measured second = convert(withTheRest);

		assertThat(first.result()).isInstanceOf(OldTemplateResult.TooLarge.class);
		assertThat(second.result()).isInstanceOf(OldTemplateResult.TooLarge.class);
		assertThat(second.allocatedBytes()).as("the bytes that the conversion of the longer file allocates")
			.isLessThan(first.allocatedBytes() * 3 / 2);
	}

	static Stream<Arguments> growingFiles() {
		return Stream.of(arguments("a stop script for each element of a list", (GrowingFile) rest -> {
			ObjectNode method = method("0", "tickets.read");
			ArrayNode list = ((ObjectNode) method.at("/request/body/fields")).putArray("ids");
			IntStream.range(0, rest ? 400_000 : 200_000).forEach(_ -> list.add("${}"));
			return withSteps(method);
		}), arguments("a stop script for each value of the query",
				(GrowingFile) rest -> withSteps(withEndpoint(method("0", "tickets.read"),
						"{url}/tickets?" + "a=${}&".repeat(200_000) + "a&".repeat(rest ? 2_000_000 : 0)))),
				arguments("a stop script for each global write", (GrowingFile) rest -> {
					ObjectNode method = method("0", "tickets.read");
					ObjectNode writes = method.putObject("globalWrites");
					IntStream.range(0, rest ? 260_000 : 130_000).forEach(i -> writes.put("w" + i, ""));
					return withSteps(method);
				}), arguments("19 round selectors for each reference", (GrowingFile) rest -> {
					ObjectNode reader = method("1" + "_0".repeat(LOOPS_IN_EACH_OTHER), "objects.make");
					ObjectNode fields = (ObjectNode) reader.at("/request/body/fields");
					IntStream.range(0, rest ? 64_000 : 32_000)
						.forEach(i -> fields.put("f" + i, "#FFCFB5.(response).body.$.a"));
					List<ObjectNode> steps = new ArrayList<>(loopsInEachOther("0"));
					steps.add(method("0" + "_0".repeat(LOOPS_IN_EACH_OTHER), "tickets.read").put("color", "#FFCFB5"));
					steps.addAll(loopsInEachOther("1"));
					steps.add(reader);
					return withSteps(steps.toArray(ObjectNode[]::new));
				}));
	}

	/// The converter keeps the script 1 time, but the template file has it 1 time for each field.
	@Test
	void convertRefusesTheFileWhenTheResultHasTheScriptOfAFieldBindingForVeryManyFields() {
		ObjectNode file = OldTemplateFiles.withAScriptForManyFields(250, "x".repeat(60_000));

		assertThat(convert(ConvertedTemplate.bodyOf(file)).result()).isInstanceOf(OldTemplateResult.TooLarge.class);
	}

	/// The reference is in the old file only 2 times, but the template file has it 1 time for each field.
	@Test
	void convertRefusesTheFileWhenTheResultHasTheCopiedReferenceOfAFieldBindingForVeryManyFields() {
		ObjectNode binding = fieldBindingFrom(List.of("#FFCFB5.(response).body.$." + "a".repeat(450)), "#9EC798",
				"body.$.limit", OldTemplateFiles.COPY);

		Measured conversion = convert(ConvertedTemplate.bodyOf(OldTemplateFiles.withManyTargets(25_000, binding)));

		assertThat(conversion.result()).isInstanceOf(OldTemplateResult.TooLarge.class);
	}

	/// The size before the repairs is also below the limit, so only the removed numbers could make a count too high.
	@Test
	void convertKeepsTheFileWithItsRepairsWhenItsSizeIsDirectlyBelowTheLimit() {
		int size = sizeOf(ConvertedTemplate.of(withRepairsAndAText(0)));

		ConvertedTemplate converted = ConvertedTemplate.of(withRepairsAndAText(LIMIT - size - 10));

		assertThat(sizeOf(converted)).as("the size of the template file").isBetween(LIMIT - 20, LIMIT);
		assertThat(converted.fieldsOfTheBody(READER).get("id")).isEqualTo("{#tickets_read_1.rs.body.$.id}");
		assertThat(converted.stopScripts().size()).as("the number of the stop scripts").isEqualTo(REFUSED_NUMBERS);
	}

	/// Without the stop scripts of the repairs, the size is below the limit.
	@Test
	void convertRefusesTheFileWhenTheStopScriptsOfTheRepairsMakeItTooLarge() {
		int size = sizeOf(ConvertedTemplate.of(withRepairsAndAText(0)));

		Measured conversion = convert(ConvertedTemplate.bodyOf(withRepairsAndAText(LIMIT - size + 12_000)));

		assertThat(conversion.result()).isInstanceOf(OldTemplateResult.TooLarge.class);
	}

	@Test
	void convertGivesEachReferenceInTimeWhenATextHasVeryManyOfThem() {
		ObjectNode reader = method("1", "objects.make");
		((ObjectNode) reader.at("/request/body/fields")).put("title",
				"{%#FFCFB5.(response).body.$.a%}".repeat(330_000));

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), reader));

		assertIsTheTitle("{#tickets_read_1.rs.body.$.a}".repeat(330_000), converted);
	}

	/// Only the last reference reads the XML response, and its cause is the first one of the table.
	@Test
	void convertGivesTheCauseAndTheNodeInTimeWhenATextAndAConditionHaveVeryManyReferencesWithoutARule() {
		String unknown = "{%#00AA11.(response).body.$.a%}";
		String ofXml = "{%#E6A8D7.(response).body.$.a%}";
		ObjectNode users = withXmlResponse(method("0", "users.read").put("color", "#E6A8D7"));
		ObjectNode reader = method("1", "objects.make");
		((ObjectNode) reader.at("/request/body/fields")).put("title", unknown.repeat(300_000) + ofXml);

		ConvertedTemplate text = ConvertedTemplate.of(withSteps(users, reader));
		ConvertedTemplate oldCondition = ConvertedTemplate
			.of(withSteps(users, condition("1", (unknown + " = 1 || ").repeat(200_000) + ofXml + " = 1")));

		assertThat(text.causes())
			.isEqualTo(Map.of("/draft/nodes/" + READER + "/request/body/title", "xml-response"));
		assertThat(oldCondition.causes()).isEqualTo(Map.of("/draft/nodes/if_1/condition", "xml-response"));
		assertThat(StopScripts.commentOf(text.stopScripts().get("/draft/nodes/" + READER + "/request/body/title")))
			.containsExactly("// #E6A8D7: users_read_1");
		assertThat(StopScripts.commentOf(oldCondition.stopScripts().get("/draft/nodes/if_1/condition"))).hasSize(2)
			.contains("// #E6A8D7: users_read_1");
	}

	/// The variables fill the comment of each stop script, so the size limit must stop the file after some hundred
	/// targets.
	@Test
	void convertRefusesTheFileInTimeWhenAFieldBindingHasVeryManyVariablesAndVeryManyTargets() {
		ObjectNode file = OldTemplateFiles.withManyTargets(20_000, withVeryManyVariables());

		assertThat(convert(ConvertedTemplate.bodyOf(file)).result()).isInstanceOf(OldTemplateResult.TooLarge.class);
	}

	/// The codes of a draft have 500,000 characters or less together, and each of these 9 has almost 50,000.
	@Test
	void convertGivesTheCauseAndTheFirstVariablesInTimeWhenAFieldBindingHasVeryManyVariables() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(OldTemplateFiles.withManyTargets(8, withVeryManyVariables()));

		assertThat(converted.stopScripts()).hasSize(9).allSatisfy((_, code) -> {
			assertThat(StopScripts.lastLineOf(code)).isEqualTo(StopScripts.lastLine("unknown-source"));
			assertThat(StopScripts.commentOf(code)).contains("// VAR_0 = #00AA11.(response).body.$.a0",
					"// VAR_999 = #00AA11.(response).body.$.a999");
			assertThat(code.length()).as("the number of the characters").isLessThanOrEqualTo(50_000);
		});
	}

	/// A stop script shows no variable here, so it is short, and the size limit does not stop the file.
	@Test
	@Timeout(10)
	void convertGivesEachStopScriptInTimeWhenTheFirstVariableIsTooLongAndVeryManyFieldsHave2Bindings() {
		ObjectNode file = withASecondBindingForEachTarget("#FFCFB5.(response).body.$.id",
				OldTemplateFiles.withManyTargets(10_000, withATooLongFirstVariable()));

		assertEachStopScriptHasTheComment(10_001, file, "// RESULT_VAR = VAR_0 + 1;", "// #FFCFB5: tickets_read_1");
	}

	@Test
	@Timeout(10)
	void convertGivesEachStopScriptInTimeWhenTheFirstVariableIsTooLongAndTheTargetsAreInVeryManySteps() {
		ObjectNode binding = withATooLongFirstVariable();
		ArrayNode targets = (ArrayNode) binding.get("to");
		targets.removeAll();
		List<ObjectNode> steps = new ArrayList<>();
		IntStream.range(0, 10_000).forEach(i -> {
			steps.add(method(String.valueOf(i), "objects.make").put("color", colorOf(i)));
			targets.addObject().put("color", colorOf(i)).put("type", "request").put("field", "body.$.limit");
		});
		ObjectNode file = OldTemplateFiles.withFieldBindings(withSteps(steps.toArray(ObjectNode[]::new)), binding);

		assertEachStopScriptHasTheComment(10_000, file, "// RESULT_VAR = VAR_0 + 1;");
	}

	/// The line of a color with 49,880 characters fits into a code alone, but not below the line of the variable. The
	/// lines of the short colors must fill each stop script, so that the size limit stops the file.
	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 49_880, 60_000 })
	@Timeout(10)
	void convertRefusesTheFileInTimeWhenAColorIsTooLongAndVeryManyFieldsHaveABindingWithVeryManyColors(int characters) {
		String longColor = "#" + "F".repeat(characters);
		ObjectNode file = withASecondBindingForEachTarget(longColor + ".(response).body.$.id",
				OldTemplateFiles.withManyTargets(30_000, withTheVariables(linesInAnotherForm(3_000))));
		((ObjectNode) file.at("/connection/fromConnector/methods/0")).put("color", longColor);
		addMethodsWithAColor(3_000, file);

		assertThat(convert(ConvertedTemplate.bodyOf(file)).result()).isInstanceOf(OldTemplateResult.TooLarge.class);
	}

	/// The stop script of the outer list takes the place of all elements, so the size of the file does not count them.
	@Test
	@Timeout(10)
	void convertMakesNoStopScriptForAnElementWhenListsWithAPagingValueHaveVeryManyElementsWith2Bindings() {
		ObjectNode file = withASecondBindingForEachTarget("#FFCFB5.(response).body.$.id",
				OldTemplateFiles.withManyTargets(0, withTheVariables(linesInAnotherForm(3_000))));
		ArrayNode groups = ((ObjectNode) file.at("/connection/fromConnector/methods/1/request/body/fields"))
			.putArray("groups");
		ArrayNode targets = (ArrayNode) file.at("/connection/fieldBinding/0/to");
		for (int i = 0; i < 10; i++) {
			ArrayNode group = groups.addArray();
			for (int j = 0; j < 50; j++) {
				ArrayNode list = group.addArray();
				for (int k = 0; k < 20; k++) {
					list.add(5);
					targets.addObject()
						.put("color", "#9EC798")
						.put("type", "request")
						.put("field", "body.$.groups[" + i + "][" + j + "][" + k + "]");
				}
				list.add("@{page}");
			}
			group.add("@{page}");
		}
		groups.add("@{page}");
		addMethodsWithAColor(3_000, file);

		Measured conversion = convert(ConvertedTemplate.bodyOf(file));

		assertThat(conversion.result()).isInstanceOfSatisfying(OldTemplateResult.Converted.class,
				result -> assertThat(new ConvertedTemplate(result.body(), result.warnings()).stopScripts())
					.containsOnlyKeys("/draft/nodes/objects_make_1/request/body/limit",
							"/draft/nodes/objects_make_1/request/body/groups"));
		assertThat(conversion.allocatedBytes()).as("the bytes that the conversion allocates").isLessThan(30L * LIMIT);
	}

	@Test
	@Timeout(10)
	void convertReadsTheElements1TimeWhenVeryManyListsInEachOtherHaveAPagingValue() {
		String marker = "the lists";
		int levels = 450;
		ObjectNode binding = fieldBindingFrom(List.of("#FFCFB5.(response).body.$.id"), "#9EC798",
				"body.$.ids" + "[0]".repeat(levels), OldTemplateFiles.COPY);
		ObjectNode reader = withFields(method("1", "objects.make").put("color", "#9EC798"),
				"{ \"ids\": \"" + marker + "\" }");
		String file = OldTemplateFiles
			.withFieldBindings(withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), reader), binding)
			.toString()
			.replace("\"" + marker + "\"",
					"[".repeat(levels) + "5" + ",\"#\"".repeat(1_500_000) + ",\"@{page}\"]".repeat(levels));

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/objects_make_1/request/body/ids");
	}

	/// Only the first lines fit into the code, and the other ones would fill the memory.
	@Test
	void convertKeepsNoLineThatDoesNotFitWhenTheQueryHasMoreThan1MillionNamesWithAPlaceholder() {
		String query = IntStream.range(1_000_000, 2_200_000)
			.mapToObj(i -> "{" + Integer.toString(i, 36) + "}")
			.collect(Collectors.joining("&"));
		String name = "n".repeat(100);

		Measured conversion = convert(
				ConvertedTemplate.bodyOf(withSteps(withEndpoint(method("0", name), "{url}/tickets?" + query))));

		assertThat(conversion.result()).isInstanceOfSatisfying(OldTemplateResult.Converted.class,
				result -> assertThat(new ConvertedTemplate(result.body(), result.warnings()).stopScripts())
					.containsOnlyKeys("/draft/nodes/script_1"));
		assertThat(conversion.allocatedBytes()).as("the bytes that the conversion allocates").isLessThan(60L * LIMIT);
	}

	/// No stop script can stand in a name, so 1 stop script before the node is for all these parameters.
	@Test
	void convertNamesTheFirstMissingParametersInTimeWhenTheQueryHasVeryManyNamesWithAReference() {
		String query = IntStream.range(0, 200_000)
			.mapToObj(i -> "{%#00AA11.(response).body.$.a" + i + "%}=5")
			.collect(Collectors.joining("&"));

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), "{url}/tickets?" + query)));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1").allSatisfy((_, code) -> {
			assertThat(StopScripts.commentOf(code))
				.startsWith("// Missing in tickets_read_1: /request/query/{%#00AA11.(response).body.$.a0%}",
						"// Missing in tickets_read_1: /request/query/{%#00AA11.(response).body.$.a1%}",
						"// Missing in tickets_read_1: /request/query/{%#00AA11.(response).body.$.a2%}")
				.contains("// Missing in tickets_read_1: /request/query/{%#00AA11.(response).body.$.a500%}");
			assertThat(code.length()).as("the number of the characters").isLessThanOrEqualTo(50_000);
		});
	}

	/// A selector with the letter becomes 6 times as long. A selector with a number shows the work without this growth.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "#FFCFB5.(response).body.$.a<selectors>", "{{global.a<selectors>}}", "${a<selectors>}" })
	void convertDoesNotMakeTheLongPathWhen1ReferenceGrows(String reference) {
		WorkflowBody withNumbers = ConvertedTemplate
			.bodyOf(withAReferenceInALoop(reference.replace("<selectors>", "[1]".repeat(1_000_000))));
		WorkflowBody withLetters = ConvertedTemplate
			.bodyOf(withAReferenceInALoop(reference.replace("<selectors>", "[i]".repeat(1_000_000))));

		Measured numbers = convert(withNumbers);
		Measured letters = convert(withLetters);

		assertThat(letters.result()).isInstanceOf(OldTemplateResult.Converted.class);
		assertThat(letters.allocatedBytes()).as("the bytes that the conversion of the letters allocates")
			.isLessThan(numbers.allocatedBytes() * 3 / 2);
	}

	/// A comparison of the letters for each reference needs more than 20 seconds.
	@Test
	@Timeout(10)
	void convertGivesEachReferenceInTimeWhen2LoopsHaveTheSameVeryLongLetter() {
		String letter = "i".repeat(2_000_000);
		ObjectNode reader = method("2_0", "objects.make");
		((ObjectNode) reader.at("/request/body/fields")).put("title", "{%#1.(response).status%}".repeat(200_000));

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(
				method("0", "tickets.read").put("color", "#FFCFB5"), loop("1").put("iterator", letter),
				method("1_0", "a").put("color", "#1"), loop("2").put("iterator", letter), reader));

		assertIsTheTitle("{#a_1[{#loop_2.index}].rs.status?}".repeat(200_000), converted);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{%", "{{", "${" })
	void convertKeepsTheTextInTimeWhenVeryManyReferencesInItHaveNoEnd(String opening) {
		String openings = opening.repeat(2_000_000);
		ObjectNode reader = method("1", "objects.make");
		((ObjectNode) reader.at("/request/body/fields")).put("title",
				"{%#FFCFB5.(response).body.$.id%} " + openings);

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), reader));

		assertIsTheTitle("{#tickets_read_1.rs.body.$.id} " + openings, converted);
	}

	/// A read of each level would fill the stack, and a copy of the long texts would need more memory than the texts.
	@ParameterizedTest(name = "{0}")
	@MethodSource("hostileConditions")
	void convertGivesAStopScriptWithoutACopyOfTheTextWhenTheConditionIsVeryLongOrVeryDeep(String rule, String old) {
		Measured conversion = convert(ConvertedTemplate.bodyOf(ConvertedCondition.fileWith(old)));

		assertThat(conversion.result()).isInstanceOfSatisfying(OldTemplateResult.Converted.class,
				result -> ConvertedCondition
					.assertIsTheOnlyStopScript(new ConvertedTemplate(result.body(), result.warnings())));
		assertThat(conversion.allocatedBytes()).as("the bytes that the conversion allocates").isLessThan(LIMIT / 2);
	}

	static Stream<Arguments> hostileConditions() {
		int almost10Mb = LIMIT - 10_000;
		String correct = "{%#FFCFB5.(response).body.$.state%} = 'open'";
		return Stream.of(arguments("a text of 10 MB", "<state> = '" + "x".repeat(almost10Mb) + "'"),
				arguments("an AllowList of 10 MB", "<state> AllowList '" + "a,".repeat(almost10Mb / 2) + "a'"),
				arguments("9,000 parentheses in each other", "(".repeat(9_000) + correct + ")".repeat(9_000)),
				arguments("6,000 `!` in each other", "!(".repeat(6_000) + correct + ")".repeat(6_000)),
				arguments("19,000 `!`", "!".repeat(19_000) + "<active>"),
				arguments("2,000 comparisons in each other", correct + " = 'true'".repeat(2_000)));
	}

	/// The expression of each comparison has the left value 50 times, and each ` = 1` would copy it.
	@Test
	void convertReadsOnlyTheReferencesWhenAVeryLongConditionHasVeryManyComparisonsWithALongExpression() {
		String comparison = "{%#FFCFB5.(response).body.$." + "a".repeat(126) + "%} AllowList '" + "a,".repeat(49) + "a'"
				+ "=1".repeat(190);

		Measured conversion = convert(ConvertedTemplate
			.bodyOf(ConvertedCondition.fileWith((comparison + " || ").repeat(14_000) + "{token} = 1")));

		assertThat(conversion.result()).isInstanceOfSatisfying(OldTemplateResult.Converted.class,
				result -> assertThat(new ConvertedTemplate(result.body(), result.warnings()).causes())
					.isEqualTo(Map.of("/draft/nodes/if_1/condition", "condition")));
		assertThat(conversion.allocatedBytes()).as("the bytes that the conversion allocates").isLessThan(10L * LIMIT);
	}

	/// The expression has the left value 1 time for each part, so a long path makes it many times as long.
	@Test
	void convertDoesNotMakeTheLongExpressionWhenAnAllowListHasVeryManyParts() {
		String parts = "a,".repeat(9_000) + "a'";
		WorkflowBody withAShortPath = ConvertedTemplate
			.bodyOf(ConvertedCondition.fileWith("<state> AllowList '" + parts));
		WorkflowBody withALongPath = ConvertedTemplate.bodyOf(ConvertedCondition
			.fileWith("{%#FFCFB5.(response).body.$." + "a".repeat(450) + "%} AllowList '" + parts));

		Measured shortPath = convert(withAShortPath);
		Measured longPath = convert(withALongPath);

		assertThat(longPath.result()).isInstanceOfSatisfying(OldTemplateResult.Converted.class,
				result -> ConvertedCondition
					.assertIsTheOnlyStopScript(new ConvertedTemplate(result.body(), result.warnings())));
		assertThat(longPath.allocatedBytes()).as("the bytes that the conversion of the long path allocates")
			.isLessThan(shortPath.allocatedBytes() * 3 / 2);
	}

	/// A failure shows no text of some megabytes.
	private static void assertIsTheTitle(String title, ConvertedTemplate converted) {
		assertThat(title.equals(converted.fieldsOfTheBody(READER).get("title"))).as("the title is the expected text")
			.isTrue();
	}

	private static Measured convert(WorkflowBody file) {
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		long before = threads.getCurrentThreadAllocatedBytes();
		OldTemplateResult result = OldTemplateConverter.convert(file, ConvertedTemplate.EACH_CODE_CORRECT);
		return new Measured(result, threads.getCurrentThreadAllocatedBytes() - before);
	}

	private static ObjectNode withVeryManyVariables() {
		return withTheVariables(IntStream.range(0, 60_000)
			.mapToObj(i -> "//var VAR_" + i + " = #00AA11.(response).body.$.a" + i + ";")
			.collect(Collectors.joining("\n")));
	}

	/// The first variable is longer than a code, and the other ones are short.
	private static ObjectNode withATooLongFirstVariable() {
		return withTheVariables("//var VAR_0 = {{" + "a".repeat(60_000) + "}};\n" + IntStream.range(1, 40_000)
			.mapToObj(i -> "//var VAR_" + i + " = #00AA11.(response).body.$.a" + i + ";")
			.collect(Collectors.joining("\n")));
	}

	private static ObjectNode withTheVariables(String variables) {
		return withVariables(fieldBindingFrom(List.of("#00AA11.(response).body.$.a"), "#9EC798", "body.$.limit",
				"RESULT_VAR = VAR_0 + 1;"), variables);
	}

	/// With 2 bindings for a field, each field gets a stop script of its own.
	private static ObjectNode withASecondBindingForEachTarget(String reference, ObjectNode file) {
		ArrayNode bindings = (ArrayNode) file.at("/connection/fieldBinding");
		ObjectNode second = fieldBindingFrom(List.of(reference), "#9EC798", "body.$.limit", OldTemplateFiles.COPY);
		second.set("to", bindings.get(0).get("to"));
		bindings.insert(0, second);
		return file;
	}

	/// A short line of a variable, and a line with the color of each of very many methods.
	private static String linesInAnotherForm(int colors) {
		return "//var VAR_0 = {{" + "a".repeat(100) + "}};\n" + IntStream.range(2, colors)
			.mapToObj(i -> "//var total = " + colorOf(i) + ".(response).body.$.a;")
			.collect(Collectors.joining("\n"));
	}

	private static void addMethodsWithAColor(int colors, ObjectNode file) {
		ArrayNode methods = (ArrayNode) file.at("/connection/fromConnector/methods");
		IntStream.range(2, colors)
			.forEach(i -> methods.add(method(String.valueOf(i), "users.read").put("color", colorOf(i))));
	}

	private static String colorOf(int step) {
		return "#%06X".formatted(0x100000 + step);
	}

	/// With so many scripts, a save refuses the draft, so only the converter reads this file.
	private static void assertEachStopScriptHasTheComment(int scripts, ObjectNode file, String... comment) {
		assertThat(convert(ConvertedTemplate.bodyOf(file)).result()).isInstanceOfSatisfying(
				OldTemplateResult.Converted.class,
				result -> assertThat(new ConvertedTemplate(result.body(), result.warnings()).stopScripts().values())
					.hasSize(scripts)
					.allSatisfy(code -> assertThat(StopScripts.commentOf(code)).containsExactly(comment)));
	}

	private static ObjectNode withAReferenceInALoop(String reference) {
		ObjectNode reader = method("1_0", "objects.make");
		((ObjectNode) reader.at("/request/body/fields")).put("title", reference);
		return withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), loop("1"), reader);
	}

	private static List<ObjectNode> loopsInEachOther(String index) {
		return IntStream.range(0, LOOPS_IN_EACH_OTHER).mapToObj(i -> loop(index + "_0".repeat(i))).toList();
	}

	/// The database keeps 34 digits of a number, so a save refuses each of the numbers.
	private static ObjectNode withRepairsAndAText(int characters) {
		String numbers = IntStream.range(0, REFUSED_NUMBERS)
			.mapToObj(i -> "\"n" + i + "\": 12345678901234567890123456789012345")
			.collect(Collectors.joining(", "));
		ObjectNode reader = withFields(method("1", "objects.make"),
				"{ \"id\": \"#FFCFB5.(response).body.$.id\", " + numbers + " }");
		((ObjectNode) reader.at("/request/body/fields")).put("title", "x".repeat(characters));
		return withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), reader);
	}

	private static int sizeOf(ConvertedTemplate converted) {
		return JSON.writeValueAsBytes(converted.body().fields()).length;
	}

	private interface GrowingFile {

		ObjectNode withTheRest(boolean rest);

	}

	private record Measured(OldTemplateResult result, long allocatedBytes) {
	}

}
