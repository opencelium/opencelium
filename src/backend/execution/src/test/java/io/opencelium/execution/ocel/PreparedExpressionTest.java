package io.opencelium.execution.ocel;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.PreparationResult.IncorrectExpression;
import io.opencelium.execution.ocel.PreparationResult.IncorrectReference;
import io.opencelium.execution.ocel.PreparationResult.Prepared;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A run prepares each expression 1 time, before its first calculation. The preparation gives the expression in the form
 * for all rounds of a LOOP, with its references, or 1 error: an error of the language, or a reference with a wrong form.
 * The position of the second one is the start of the reference.
 * <p>
 * A function without a calculation gives an exception that names it, at each depth and also at a place that a calculation
 * does not read. So no calculation of such an expression starts.
 */
class PreparedExpressionTest {

	@Test
	void prepareGivesEachReferenceInTheOrderOfTheTextWhenTheExpressionIsCorrect() {
		assertAll(() -> assertReferences("{#getUser_1.rs.body.$.email}", "{#getUser_1.rs.body.$.email}"),
				() -> assertReferences("({#global.b} orElse {#loop_1.item.$.id?}) exists || !{#global.a}",
						"{#global.b}", "{#loop_1.item.$.id?}", "{#global.a}"),
				() -> assertReferences("[{#webhook.body.$['a}b']}, [{#loop_1.index}]]", "{#webhook.body.$['a}b']}",
						"{#loop_1.index}"));
	}

	/** A calculation does not read the references of the second expression, and the run must know them at its start. */
	@Test
	void prepareGivesTheReferencesOfTheRightSideWhenTheLeftSideGivesTheResult() {
		assertAll(() -> assertReferences("false && {#global.a}", "{#global.a}"),
				() -> assertReferences("true || {#global.a} && {#global.b}", "{#global.a}", "{#global.b}"),
				() -> assertReferences("'a' orElse {#global.a}", "{#global.a}"));
	}

	@Test
	void prepareGivesTheReferencesOfTheTwoSidesWhenAnOperatorComparesThem() {
		assertReferences("{#global.a} == [{#global.b}] && 5 < {#global.c}", "{#global.a}", "{#global.b}",
				"{#global.c}");
	}

	@Test
	void prepareGivesTheReferencesOfTheTwoSidesWhenAnOperatorSearchesInAValue() {
		assertAll(
				() -> assertReferences("{#global.a} contains {#global.b} || {#global.c} !in [{#global.d}]",
						"{#global.a}", "{#global.b}", "{#global.c}", "{#global.d}"),
				() -> assertReferences("{#global.a} matches '{#x}'", "{#global.a}"));
	}

	@Test
	void prepareGivesNoReferenceWhenTheExpressionHasOnlyPlaceholdersAndQuotedTexts() {
		assertAll(() -> assertReferences("{url} orElse '{#global.a}'"), () -> assertReferences("[]"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			true &&                         ; SYNTAX         ; 7
			{#global.a} = 5                 ; SYNTAX         ; 12
			true && lowercase('A')          ; FUNCTION       ; 8
			'a' matches '['                 ; PATTERN        ; 12
			1e99999                         ; OUTSIDE_LIMITS ; 0
			""")
	void prepareGivesTheErrorOfTheLanguageWhenTheExpressionIsIncorrect(String text, ExpressionError error,
			int position) {
		assertEquals(new IncorrectExpression(error, position), PreparedExpression.prepare(text));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global}                                           ; 0
			{#a b = 'c}                                         ; 0
			true && {#getUser_1.body.$.email}                   ; 8
			['\uD83D\uDE00', {#global.a}, {#global}]            ; 20
			{#global.a} orElse {#global} orElse {#webhook}      ; 19
			""")
	void prepareGivesTheStartOfTheFirstIncorrectReferenceWhenAReferenceHasAWrongForm(String text, int position) {
		assertEquals(new IncorrectReference(position), PreparedExpression.prepare(text));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			lower('A')                     ; lower
			upper('a')                     ; upper
			trim('a')                      ; trim
			replace('a', 'b', 'c')         ; replace
			concat('a', 'b')               ; concat
			split('a', 'b')                ; split
			join(['a'], 'b')               ; join
			length('a')                    ; length
			first(['a'])                   ; first
			last(['a'])                    ; last
			compact(['a'])                 ; compact
			unique(['a'])                  ; unique
			flatten(['a'])                 ; flatten
			sum([1])                       ; sum
			entries({#global.a})           ; entries
			base64('a')                    ; base64
			fromBase64('YQ==')             ; fromBase64
			""")
	void prepareRefusesTheExpressionWithTheNameWhenAFunctionHasNoCalculation(String text, String name) {
		assertRefused(name, text);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "!(lower('A'))", "[1, [lower('A')]]", "lower('A') exists", "(lower('A')) empty",
			"null orElse lower('A')", "true || lower('A')", "false && (true || lower('A') exists)",
			"lower('A') == 'a'", "1 < 2 || 5 >= lower('A')" })
	void prepareRefusesTheExpressionWhenTheFunctionWithoutACalculationIsInAnotherPart(String text) {
		assertRefused("lower", text);
	}

	@Test
	void prepareGivesTheReferencesOfTheArgumentsWhenAFunctionHasACalculation() {
		assertAll(
				() -> assertReferences("number({#global.a}) == 5 && boolean({#global.b})", "{#global.a}", "{#global.b}"),
				() -> assertReferences("type(text([{#global.a}, toJson({#global.b})]))", "{#global.a}", "{#global.b}"),
				() -> assertReferences("true || parseJson({#global.a}) exists", "{#global.a}"));
	}

	/** The refusal names the function without a calculation, and not the one around it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "text(lower('A'))", "toJson([1, lower('A')])", "number(lower('5')) == 5" })
	void prepareRefusesTheExpressionWhenAnArgumentOfAFunctionWithACalculationHasNone(String text) {
		assertRefused("lower", text);
	}

	/** The rounds of a LOOP use 1 prepared expression, each with its own values. */
	@Test
	void aPreparedExpressionGivesTheResultOfEachRoundWhenTheValuesAreDifferent() {
		PreparedExpression expression = prepared("{#loop_1.item.$.name} orElse {#loop_1.item.$.email}");
		Calculation calculation = new Calculation();

		CalculationResult<Object> first = calculation.value(expression, round("Anna", "anna@example.com"),
				DEFAULT_LIMITS);
		CalculationResult<Object> second = calculation.value(expression, round(null, "ben@example.com"),
				DEFAULT_LIMITS);
		CalculationResult<Object> third = calculation.value(expression,
				new FakeRunValues().withMissing("{#loop_1.item.$.name}", MissingReason.NO_PLACE)
					.withMissing("{#loop_1.item.$.email}", MissingReason.NO_PLACE),
				DEFAULT_LIMITS);
		CalculationResult<Object> fourth = calculation.value(expression, round("Anna", "anna@example.com"),
				DEFAULT_LIMITS);

		assertCalculated("\"Anna\"", first);
		assertCalculated("\"ben@example.com\"", second);
		assertMissing(MissingReason.NO_PLACE, 29, third);
		assertCalculated("\"Anna\"", fourth);
	}

	/** A text of a node can be a credential, and an exception or a log line can show a result. */
	@Test
	void prepareShowsNoPartOfTheExpressionInTheTextFormOfTheResultAndInTheRefusal() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		PreparationResult correct = PreparedExpression
			.prepare("['MARKER', {MARKER}, {#MARKER.rs.body.$}, 8412750936]".replace("MARKER", marker));
		PreparationResult incorrect = PreparedExpression.prepare("'MARKER' = 1".replace("MARKER", marker));
		PreparationResult incorrectReference = PreparedExpression.prepare("{#MARKER}".replace("MARKER", marker));
		IllegalArgumentException refused = assertThrowsExactly(IllegalArgumentException.class,
				() -> PreparedExpression.prepare("lower('MARKER')".replace("MARKER", marker)));

		assertInstanceOf(Prepared.class, correct);
		assertFalse(correct.toString().contains(marker), "the text form of the expression has the marker");
		assertFalse(correct.toString().contains("8412750936"), "the text form of the expression has the number");
		assertFalse(incorrect.toString().contains(marker), "the text form of the error has the marker");
		assertFalse(incorrectReference.toString().contains(marker), "the text form of the reference has the marker");
		assertFalse(refused.toString().contains(marker), "the refusal has the marker");
	}

	private static FakeRunValues round(String name, String email) {
		return new FakeRunValues().withValue("{#loop_1.item.$.name}", name).withValue("{#loop_1.item.$.email}", email);
	}

	private static void assertReferences(String expression, String... references) {
		List<WorkflowReference> expected = Arrays.stream(references).map(RunFixture::read).toList();
		assertEquals(expected, prepared(expression).references());
	}

	/** The name is a full word in the message: a longer word does not name the function. */
	private static void assertRefused(String name, String text) {
		String message = assertThrowsExactly(IllegalArgumentException.class, () -> PreparedExpression.prepare(text))
			.getMessage();
		assertTrue(message.matches(".*\\b" + name + "\\b.*"), () -> "the name is not in: " + message);
	}

}
