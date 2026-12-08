package io.opencelium.execution.path;

import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.path.StepReference.ExtraText;
import io.opencelium.execution.path.StepReference.Found;
import io.opencelium.execution.path.StepReference.Incorrect;
import io.opencelium.execution.path.StepReference.IncorrectPath;
import io.opencelium.execution.path.StepReference.Reading;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A step reference {@code {#stepId.path}} names an authentication step and a path of the path dialect in its response.
 * The step ID is the text up to the first dot, and the path is the rest. The reference ends at the brace that closes
 * its opening brace: a brace in a quoted text of the path does not count, also when a backslash escapes a quote in the
 * quoted text, and a brace outside a quoted text, for example of a JSON value in a filter, opens or closes a level. The
 * reader of a text that must be exactly 1 step reference tells apart the errors that the check of a file names:
 * <ul>
 * <li>no step reference: no unescaped <code>{#</code>, no closing brace, no step ID or no path;</li>
 * <li>a path outside the path dialect;</li>
 * <li>text before the step reference or after its closing brace.</li>
 * </ul>
 * A result of an incorrect text holds no part of it, because the text comes from an uploaded file. A text of 1 MB is
 * read without a stack overflow.
 */
class StepReferenceTest {

	/** 1 MB of characters. */
	private static final int MEGABYTE = 1_000_000;

	@Test
	void readGivesTheStepIdAndTheBodyPathWhenTheTextIsOneStepReference() {
		Reading reading = StepReference.read("{#method-A.body.$.sessionID}");

		assertEquals(new Found(new StepReference("method-A", InvokerPath.parse("body.$.sessionID"))), reading);
	}

	@Test
	void readGivesTheStepIdAndTheHeaderPathWhenTheTextIsOneStepReference() {
		Reading reading = StepReference.read("{#method-B.header.$.Authorization}");

		assertEquals(new Found(new StepReference("method-B", InvokerPath.parse("header.$.Authorization"))), reading);
	}

	/** Jayway JsonPath reads each of these paths, so only the end of the reference decides the result. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsWithBraces")
	void readGivesThePathWithItsBracesWhenABraceOfThePathIsQuotedOrClosesABraceOfThePath(String form, String path) {
		Reading reading = StepReference.read("{#login." + path + "}");

		assertEquals(new Found(new StepReference("login", InvokerPath.parse(path))), reading);
	}

	static Stream<Arguments> pathsWithBraces() {
		return Stream.of(
				arguments("a closing brace in a quoted name", "body.$['a}b']"),
				arguments("a closing brace in a name in double quotes", "body.$[\"a}b\"]"),
				arguments("an opening brace in a quoted name", "body.$['a{b']"),
				arguments("a closing brace in a quoted value of a filter", "body.$[?(@.a == '}')]"),
				arguments("an opening brace in a quoted value of a filter", "body.$[?(@.a == '{')]"),
				arguments("a closing brace after an escaped quote in a quoted name", "body.$['it\\'s}']"),
				arguments("a closing brace in a nested filter", "body.$[?(@.a[?(@.b == '}')])]"),
				arguments("a JSON object in a filter", "body.$[?(@.a == {\"b\":1})]"),
				arguments("a JSON object with a quoted brace in a filter", "body.$[?(@.a == {\"b\":\"}\"})]"),
				arguments("a quote in a name in dot notation, which opens no quoted text", "body.$.it's"),
				arguments("a quote in a name in dot notation before a bracket", "body.$.it's['a}b']"));
	}

	/** The extra text decides the result, whatever the reference holds. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithExtraText")
	void readGivesExtraTextWhenTheTextHasMoreThanItsStepReference(String form, String text) {
		assertInstanceOf(ExtraText.class, StepReference.read(text));
	}

	static Stream<Arguments> textsWithExtraText() {
		return Stream.of(
				arguments("a text before the reference", "Bearer {#method-B.header.$.Authorization}"),
				arguments("2 step references", "{#a.body.$.x}{#b.body.$.y}"),
				arguments("a placeholder after the reference", "{#a.body.$.x}/{username}"),
				arguments("a space after the reference", "{#a.body.$.x} "),
				arguments("a second closing brace", "{#a.body.$.x}}"),
				arguments("a text after a quoted closing brace", "{#a.body.$['a}b']}x"),
				arguments("an escaped brace before the reference", "\\{x} {#a.body.$.x}"),
				arguments("a text before a reference with a path outside the dialect",
						"Bearer {#login.body.$[?(@.a =~ /x/)]}"),
				arguments("a text after a reference without a path", "{#login}x"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithoutAStepReference")
	void readGivesIncorrectWhenTheTextHasNoClosingBraceNoStepIdOrNoPath(String form, String text) {
		assertInstanceOf(Incorrect.class, StepReference.read(text));
	}

	static Stream<Arguments> textsWithoutAStepReference() {
		return Stream.of(
				arguments("only the start", "{#"),
				arguments("no step ID and no path", "{#}"),
				arguments("no closing brace", "{#login.body.$.x"),
				arguments("no step ID", "{#.body.$.x}"),
				arguments("no dot and no path", "{#login}"),
				arguments("no path after the dot", "{#login.}"),
				arguments("a quoted text without an end", "{#login.body.$['a}"),
				arguments("an opening brace of a filter without its closing brace",
						"{#login.body.$[?(@.a == {\"b\":1)]}"),
				arguments("an escaped opening brace", "\\{#login.body.$.x}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsOutsideTheDialect")
	void readGivesIncorrectPathWhenThePathIsOutsideTheDialect(String form, String path) {
		assertInstanceOf(IncorrectPath.class, StepReference.read("{#login." + path + "}"));
	}

	static Stream<Arguments> pathsOutsideTheDialect() {
		return Stream.of(
				arguments("the filter =~", "body.$[?(@.a =~ /x/)]"),
				arguments("an unknown source", "response.$.x"),
				arguments("no JSONPath after the dot", "body.$."),
				arguments("no dot after the root", "body.$x"),
				arguments("501 characters", "body.$['" + "a".repeat(501 - "body.$['']".length()) + "']"));
	}

	/** The quoted braces do not end the reference, so the path is the whole text, and it is too long. */
	@Test
	void readGivesIncorrectPathWhenThePathOf1MegabyteHasOnlyQuotedBraces() {
		String text = "{#login.body.$['" + "}{".repeat(MEGABYTE / 2) + "']}";

		assertInstanceOf(IncorrectPath.class, StepReference.read(text));
	}

	@Test
	void readGivesExtraTextWhenTheStepReferenceHas1MegabyteOfTextAfterIt() {
		String text = "{#login.body.$.x}" + "y".repeat(MEGABYTE);

		assertInstanceOf(ExtraText.class, StepReference.read(text));
	}

	@Test
	void readGivesIncorrectWhenTheTextHas1MegabyteOfOpeningBracesWithoutAClosingBrace() {
		String text = "{#login.body.$[?(@.a == " + "{".repeat(MEGABYTE);

		assertInstanceOf(Incorrect.class, StepReference.read(text));
	}

	@Test
	void readGivesExtraTextWhenTheStepReferenceComesAfter1MegabyteOfText() {
		String text = "x".repeat(MEGABYTE) + "{#login.body.$.x}";

		assertInstanceOf(ExtraText.class, StepReference.read(text));
	}

	/** {@code %s} is the place of the marker in the text. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectTextsWithAMarker")
	void readGivesAResultWithoutAPartOfTheTextWhenTheTextIsNotExactlyOneCorrectStepReference(String form,
			String text) {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");

		Reading reading = StepReference.read(text.formatted(marker));

		assertFalse(reading instanceof Found, "the text is read as a correct step reference");
		assertFalse(reading.toString().contains(marker), "the result holds the text: " + reading);
	}

	static Stream<Arguments> incorrectTextsWithAMarker() {
		return Stream.of(
				arguments("no closing brace", "{#login.body.$.%s"),
				arguments("a path outside the dialect", "{#login.body.$[?(@.%s =~ /x/)]}"),
				arguments("a text before the reference", "Bearer %s {#login.body.$.x}"),
				arguments("a text after the reference", "{#login.body.$.x}%s"));
	}

}
