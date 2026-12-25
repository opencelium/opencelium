package io.opencelium.execution.ocel;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.apache.commons.logging.Log;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.ACCESS_STANDARD_STREAMS;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertSecret;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The value of a secret global variable has the secret mark, and each result from it has the mark too. Only an operation
 * that copies the value accepts it, for example {@code orElse}. Each other operator, each function that gives the value
 * another type, a list, a condition and the items of a LOOP give 1 error. This error is the same for each content of the
 * secret, so that the failure of a node shows no part of it.
 */
class CalculationSecretTest {

	/** A secret is a text. These are texts for which a value without the mark gives different results. */
	private static final List<String> CONTENTS = List.of("", "true", "5", "[]", "Bearer " + UUID.randomUUID(),
			"1".repeat(1001));

	private static final String SECRET = "Secret" + UUID.randomUUID().toString().replace("-", "");

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token}", "({#global.token})", "{#global.token} orElse 'none'",
			"null orElse {#global.token}", "{#global.none} orElse {#global.token}",
			"{#global.none} orElse {#global.token} orElse 'none'", "({#global.token} orElse 'none') orElse 'other'" })
	void valueGivesTheSecretMarkWhenTheResultIsASecret(String expression) {
		assertSecret("\"" + SECRET + "\"", value(expression, withToken(SECRET)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'none' orElse {#global.token}      ; "none"
			false && {#global.token}           ; false
			true || {#global.token} exists     ; true
			""")
	void valueGivesNoSecretMarkAndAsksForNoSecretWhenTheResultDoesNotUseIt(String expression, String json) {
		FakeRunValues values = withToken(SECRET);

		assertCalculated(json, value(expression, values));
		assertEquals(List.of(), values.questions());
	}

	/** The position is the start of the operator or of the list that reads the secret. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.token} exists                         ; 16
			{#global.token} !exists                        ; 16
			{#global.token} empty                          ; 16
			{#global.token} !empty                         ; 16
			!{#global.token}                               ; 0
			{#global.token} && true                        ; 16
			true && {#global.token}                        ; 5
			true && {#global.token} && true                ; 5
			{#global.token} || true                        ; 16
			false || {#global.token}                       ; 6
			[{#global.token}]                              ; 0
			[1, [{#global.token}]]                         ; 4
			({#global.token} orElse 'none') exists         ; 32
			{#global.none} orElse {#global.token} exists   ; 38
			[{#global.token}] orElse 'none'                ; 0
			({#global.token} exists) orElse true           ; 17
			({#global.token} orElse 'none') == 'a'         ; 32
			5 == {#global.none} orElse {#global.token}     ; 2
			5 == [{#global.token}]                         ; 5
			null == {#global.token}                        ; 5
			{#global.token} == {#global.none}              ; 16
			{#global.token} < {#global.none}               ; 16
			{#global.token} matches '5'                    ; 16
			{#global.token} !matches '.*'                  ; 16
			{#global.none} orElse {#global.token} matches '' ; 38
			null contains {#global.token}                  ; 5
			{#global.token} contains null                  ; 16
			null like {#global.token}                      ; 5
			null in {#global.token}                        ; 5
			{#global.token} in null                        ; 16
			[5] contains {#global.token}                   ; 4
			{#global.token} in ['5', true]                 ; 16
			5 in [{#global.token}]                         ; 5
			['5'] like {#global.token}                     ; 6
			""")
	void valueGivesTheSameErrorForEachContentWhenAnOperatorOrAListReadsASecret(String expression, int position) {
		assertSameErrorForEachContent(expression, position);
	}

	/** The secret on the left side is the first error, so the calculation does not need the right side. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "==", "<", "contains", "startsWith", "endsWith", "like", "in" })
	void valueAsksForNoValueOfTheRightSideWhenTheLeftSideIsASecret(String operator) {
		FakeRunValues values = withToken(SECRET);

		value("{#global.token} " + operator + " {#global.none}", values);

		assertEquals(List.of("{#global.token}"), values.questions());
	}

	/**
	 * The position is the start of the function or of the list that reads the secret. For a value without the mark, the
	 * contents give a value, an error of the content or an error of a limit.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number({#global.token})                          ; 0
			boolean({#global.token})                         ; 0
			text({#global.token})                            ; 0
			type({#global.token})                            ; 0
			parseJson({#global.token})                       ; 0
			toJson({#global.token})                          ; 0
			true && number({#global.token}) == 5             ; 8
			number({#global.none} orElse {#global.token})    ; 0
			parseJson({#global.token} orElse '5')            ; 0
			boolean({#global.token}) orElse true             ; 0
			parseJson({#global.token}) exists                ; 0
			type({#global.token}) == 'text'                  ; 0
			type(number({#global.token}))                    ; 5
			toJson([{#global.token}])                        ; 7
			text([1, text({#global.token})])                 ; 9
			""")
	void valueGivesTheSameErrorForEachContentWhenAFunctionReadsASecret(String expression, int position) {
		assertSameErrorForEachContent(expression, position);
	}

	/** An exception or a log line can show the message and the text form of a result. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "number", "boolean", "text", "type", "parseJson", "toJson" })
	void noMessageAndNoTextFormShowsTheSecretWhenAFunctionReadsIt(String function) {
		Failed<?> failed = assertInstanceOf(Failed.class,
				value(function + "({#global.token})", withToken(SECRET)));

		assertAll(() -> assertTrue(failed.message().contains("`" + function + "`"),
						() -> "the function is not in: " + failed.message()),
				() -> assertFalse((failed.message() + failed).contains(SECRET), "the error has the secret"));
	}

	/** 1 of the contents is equal to the number 5. The others are no number, or a number with too many digits. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "==", "!=", "<", "<=", ">", ">=", "contains", "!contains", "startsWith", "!startsWith",
			"endsWith", "!endsWith", "like", "!like", "in", "!in" })
	void valueGivesTheSameErrorForEachContentWhenAnOperatorComparesASecret(String operator) {
		assertAll(() -> assertSameErrorForEachContent("{#global.token} " + operator + " 5", 16),
				() -> assertSameErrorForEachContent("5 " + operator + " {#global.token}", 2),
				() -> assertSameErrorForEachContent("{#global.token} " + operator + " {#global.token}", 16));
	}

	/** An exception or a log line can show the message and the text form of a result. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "==", "!=", "<", "<=", ">", ">=", "contains", "!contains", "startsWith", "!startsWith",
			"endsWith", "!endsWith", "like", "!like", "in", "!in" })
	void noMessageAndNoTextFormShowsTheSecretWhenAnOperatorComparesIt(String operator) {
		FakeRunValues values = withToken(SECRET);

		Failed<?> left = assertInstanceOf(Failed.class, value("{#global.token} " + operator + " 5", values));
		Failed<?> right = assertInstanceOf(Failed.class, value("5 " + operator + " {#global.token}", values));

		assertFalse((left.message() + left).contains(SECRET), "the error of the left side has the secret");
		assertFalse((right.message() + right).contains(SECRET), "the error of the right side has the secret");
	}

	/** The last pattern is the start of the secret, so the pattern itself is no secret here. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token} matches '.*'", "{#global.token} !matches '.*'",
			"{#global.token} matches '[0-9]'", "{#global.token} matches 'Secret.*'" })
	void noMessageAndNoTextFormShowsTheSecretWhenAPatternComparesIt(String expression) {
		Failed<?> failed = assertInstanceOf(Failed.class, value(expression, withToken(SECRET)));

		assertFailed(CalculationError.SECRET_NOT_PERMITTED, 16, failed);
		assertFalse((failed.message() + failed).contains(SECRET), "the error has the secret");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token}", "{#global.token} orElse true", "{#global.none} orElse {#global.token}" })
	void conditionAndItemsGiveTheSameErrorForEachContentWhenTheirValueIsASecret(String expression) {
		List<CalculationResult<?>> results = CONTENTS.stream()
			.<CalculationResult<?>>map(content -> condition(expression, withToken(content)))
			.toList();
		List<CalculationResult<?>> itemResults = CONTENTS.stream()
			.<CalculationResult<?>>map(content -> items(expression, withToken(content)))
			.toList();

		assertFailed(CalculationError.SECRET_NOT_PERMITTED, 0, results.getFirst());
		assertEquals(1, results.stream().distinct().count(), "the number of different errors of the condition");
		assertFailed(CalculationError.SECRET_NOT_PERMITTED, 0, itemResults.getFirst());
		assertEquals(1, itemResults.stream().distinct().count(), "the number of different errors of the items");
	}

	/** An exception or a log line can show the message and the text form of a result. */
	@Test
	void noMessageAndNoTextFormShowsTheSecretWhenAnExpressionReadsIt() {
		FakeRunValues values = withToken(SECRET);
		List<Failed<?>> errors = Stream
			.<CalculationResult<?>>of(value("{#global.token} exists", values), value("{#global.token} empty", values),
					value("!{#global.token}", values), value("{#global.token} && true", values),
					value("{#global.token} || true", values), value("[{#global.token}]", values),
					condition("{#global.token}", values), items("{#global.token}", values))
			.<Failed<?>>map(result -> assertInstanceOf(Failed.class, result))
			.toList();

		assertAll(errors.stream()
			.map(error -> () -> assertFalse((error.message() + error).contains(SECRET), "an error has the secret")));
		assertFalse(value("{#global.token}", values).toString().contains(SECRET), "the value shows the secret");
	}

	/**
	 * A value of a calculation can be a secret, and a package without a logger and without a standard stream cannot write
	 * it. The functions for JSON and for texts give their values to {@code execution.path}. Only the guard of the path
	 * evaluations has a logger there, for 1 fixed message about the JVM. The rule finds a violation in each of the 2
	 * samples, so it does not pass on each code. The samples are in the same package, and the check of the main classes does
	 * not see them.
	 */
	@Test
	void noCalculationWritesALogLineWhenItsPackagesHaveNoLoggerAndNoStandardStream() {
		ArchRule noLogLine = noClasses().that()
			.doNotHaveFullyQualifiedName("io.opencelium.execution.path.EvaluationGuard")
			.should()
			.dependOnClassesThat(resideInAnyPackage("org.apache.commons.logging..", "org.slf4j..", "java.util.logging..")
				.or(equivalentTo(System.Logger.class)))
			.orShould(ACCESS_STANDARD_STREAMS);
		ClassFileImporter classes = new ClassFileImporter();

		assertTrue(noLogLine.evaluate(classes.importClasses(LoggerSample.class)).hasViolation(),
				"the rule does not find a logger");
		assertTrue(noLogLine.evaluate(classes.importClasses(StandardStreamSample.class)).hasViolation(),
				"the rule does not find a standard stream");
		noLogLine.check(classes.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("io.opencelium.execution.ocel", "io.opencelium.execution.path"));
	}

	private static void assertSameErrorForEachContent(String expression, int position) {
		List<CalculationResult<Object>> results = CONTENTS.stream()
			.map(content -> value(expression, withToken(content)))
			.toList();

		assertFailed(CalculationError.SECRET_NOT_PERMITTED, position, results.getFirst());
		assertEquals(1, results.stream().distinct().count(), "the number of different errors");
	}

	private static FakeRunValues withToken(String content) {
		return new FakeRunValues().withSecret("{#global.token}", content)
			.withMissing("{#global.none}", MissingReason.NO_VARIABLE);
	}

	/** Breaks the rule of the log lines with a logger. Only the rule reads it, and no code makes it. */
	private static final class LoggerSample {

		private Log log;

	}

	/** Breaks the rule of the log lines with a standard stream. Only the rule reads it, and no code calls it. */
	private static final class StandardStreamSample {

		private void write() {
			System.out.println();
		}

	}

}
