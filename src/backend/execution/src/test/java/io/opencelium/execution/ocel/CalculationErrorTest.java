package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMessageHas;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An error of a calculation has its kind, its position and a message, and a missing value also has the reason of the run.
 * The position is the start of the reference, the placeholder, the operator, the function or the list with the error. For
 * a value that a condition or the items of a LOOP cannot have, it is 0.
 * <p>
 * An error of the run, for example a value above a limit, is no missing value, so no operator hides it. An exception of
 * the run is an error of the engine or the end of a cancelled node, and it passes through the calculation.
 * <p>
 * The message is a full sentence with the cause. It shows no value of the run and no quoted text of the expression.
 */
class CalculationErrorTest {

	private final FakeRunValues values = new FakeRunValues().withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withValue("{#global.user}", JsonFixture.valueOf("{\"name\": \"Anna\"}"))
		.withValue("{#global.yes}", true)
		.withValue("{#global.tags}", null)
		.withValue("{#global.list}", JsonFixture.valueOf("[\"a\", null, {\"id\": 1}]"));

	@ParameterizedTest(name = "{0}")
	@EnumSource(MissingReason.class)
	void valueGivesTheReasonOfTheRunWhenAValueIsMissing(MissingReason reason) {
		FakeRunValues missing = new FakeRunValues().withMissing("{#getUser_1.rs.body.$.email}", reason);

		assertMissing(reason, 0, value("{#getUser_1.rs.body.$.email}", missing));
		assertMissing(reason, 8, value("true && {#getUser_1.rs.body.$.email}", missing));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.none}                                    ; 0
			`  {#global.none}`                                ; 2
			({#global.none})                                  ; 1
			!{#global.none}                                   ; 1
			{#global.none} && true                            ; 0
			true && {#global.none}                            ; 8
			{#global.none} || true                            ; 0
			false || {#global.none}                           ; 9
			['\uD83D\uDE00', {#global.none}]                  ; 7
			{#global.yes} && {#global.none} && {#global.none} ; 17
			{#global.none} == 5                               ; 0
			{#global.none} == null                            ; 0
			null == {#global.none}                            ; 8
			5 != {#global.none}                               ; 5
			[1] == [{#global.none}]                           ; 8
			{#global.none} < 5                                ; 0
			5 >= {#global.none}                               ; 5
			{#global.none} contains 'a'                       ; 0
			'a' !contains {#global.none}                      ; 14
			null contains {#global.none}                      ; 14
			{#global.none} startsWith 'a'                     ; 0
			'a' startsWith {#global.none}                     ; 15
			{#global.none} !endsWith null                     ; 0
			'a' endsWith {#global.none}                       ; 13
			{#global.none} like '*'                           ; 0
			{#global.tags} like {#global.none}                ; 20
			{#global.none} in [null]                          ; 0
			5 !in {#global.none}                              ; 6
			null in [{#global.none}]                          ; 9
			{#global.none} matches '.*'                       ; 0
			true && {#global.none} !matches '.*'              ; 8
			""")
	void valueGivesTheStartOfTheReferenceWhenItsValueIsMissing(String expression, int position) {
		assertMissing(MissingReason.NO_VARIABLE, position, value(expression, values));
	}

	/** Also {@code type} and {@code toJson} accept only {@code null}, and an operator around a function hides no error. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number({#global.none})                            ; 7
			boolean({#global.none})                           ; 8
			text({#global.none})                              ; 5
			type({#global.none})                              ; 5
			parseJson({#global.none})                         ; 10
			toJson({#global.none})                            ; 7
			toJson([1, {#global.none}])                       ; 11
			text(({#global.none}))                            ; 6
			text({#global.none} orElse {#global.none})        ; 27
			number({#global.none}) exists                     ; 7
			type({#global.none}) empty                        ; 5
			toJson({#global.none}) orElse 'none'              ; 7
			true && boolean({#global.none})                   ; 16
			lower({#global.none})                             ; 6
			lower({#global.none}) exists                      ; 6
			upper({#global.none})                             ; 6
			trim({#global.none})                              ; 5
			replace({#global.none}, 'a', 'b')                 ; 8
			replace('a', {#global.none}, 'b')                 ; 13
			replace('a', 'b', {#global.none})                 ; 18
			concat({#global.none}, 'a')                       ; 7
			concat('a', {#global.none})                       ; 12
			concat('a', 'b', {#global.none})                  ; 17
			concat({#global.none} orElse 'a', {#global.none}) ; 34
			split({#global.none}, ',')                        ; 6
			split('a', {#global.none})                        ; 11
			join({#global.none}, ',')                         ; 5
			join(['a'], {#global.none})                       ; 12
			join([{#global.none}], ',')                       ; 6
			length({#global.none})                            ; 7
			first({#global.none}) orElse 'none'               ; 6
			last({#global.none})                              ; 5
			compact({#global.none})                           ; 8
			unique({#global.none}) empty                      ; 7
			flatten({#global.none})                           ; 8
			sum({#global.none})                               ; 4
			sum([1, {#global.none}])                          ; 8
			entries({#global.none})                           ; 8
			base64({#global.none})                            ; 7
			fromBase64({#global.none})                        ; 11
			""")
	void valueGivesTheStartOfTheReferenceWhenTheArgumentOfAFunctionIsMissing(String expression, int position) {
		assertMissing(MissingReason.NO_VARIABLE, position, value(expression, values));
	}

	/** In the run, no item has a value. */
	@Test
	void valueGivesTheStartOfThePlaceholderWhenItsValueIsMissing() {
		assertMissing(MissingReason.NO_ITEM, 0, value("{url}", values));
		assertMissing(MissingReason.NO_ITEM, 9, value("false || {url}", values));
	}

	@Test
	void conditionAndItemsGiveTheErrorOfAMissingValueWhenTheirValueIsMissing() {
		assertMissing(MissingReason.NO_VARIABLE, 0, condition("{#global.none}", values));
		assertMissing(MissingReason.NO_VARIABLE, 0, items("{#global.none}", values));
		assertMissing(MissingReason.NO_VARIABLE, 12, items("null orElse {#global.none}", values));
	}

	/** The operators accept no other form of a truth value: the text {@code 'true'} and the number 1 are not one. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			!'open'                   ; 0  ; !   ; text
			!'true'                   ; 0  ; !   ; text
			true && !5                ; 8  ; !   ; number
			!['a']                    ; 0  ; !   ; list
			!{#global.user}           ; 0  ; !   ; object
			!null                     ; 0  ; !   ; null
			'open' && true            ; 7  ; &&  ; text
			true && 1                 ; 5  ; &&  ; number
			{#global.user} && true    ; 15 ; &&  ; object
			true && {#global.tags}    ; 5  ; &&  ; null
			true && true && []        ; 13 ; &&  ; list
			'false' || true           ; 8  ; ||  ; text
			false || 0                ; 6  ; ||  ; number
			false || {#global.user}   ; 6  ; ||  ; object
			false || [true]           ; 6  ; ||  ; list
			(true && 5) || true       ; 6  ; &&  ; number
			""")
	void valueGivesTheOperatorAndTheTypeWhenAnOperatorDoesNotAcceptTheType(String expression, int position,
			String operator, String type) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.WRONG_TYPE, position, result);
		String message = messageOf(result);
		assertAll(() -> assertTrue(message.contains(operator), () -> "the operator is not in: " + message),
				() -> assertTrue(message.contains(type), () -> "the type is not in: " + message));
	}

	/** The message names the operator, the side and the type: its left value is a list. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			true < 5                      ; 5  ; <   ; left   ; boolean
			5 < false                     ; 2  ; <   ; right  ; boolean
			null <= 5                     ; 5  ; <=  ; left   ; null
			5 >= {#global.tags}           ; 2  ; >=  ; right  ; null
			[5] < 6                       ; 4  ; <   ; left   ; list
			'5' > ['5']                   ; 4  ; >   ; right  ; list
			{#global.user} >= 5           ; 15 ; >=  ; left   ; object
			5 <= {#global.user}           ; 2  ; <=  ; right  ; object
			true && 5 > {#global.list}    ; 10 ; >   ; right  ; list
			""")
	void valueGivesTheOperatorTheSideAndTheTypeWhenAnOperatorForNumbersGetsAnotherType(String expression, int position,
			String operator, String side, String type) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.WRONG_TYPE, position, result);
		assertMessageHas(result, "`" + operator + "`", side, type);
	}

	/**
	 * A search in a text accepts texts and numbers. On the left side, {@code contains} also accepts a list and an object,
	 * and {@code like} a list. {@code in} accepts each value on its left side, but only a list on its right side. The error
	 * of the left side is the first one, also before {@code null} on the right side.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			true contains 'a'                    ; 5  ; contains   ; left   ; boolean
			false !contains 'a'                  ; 6  ; contains   ; left   ; boolean
			'true' contains true                 ; 7  ; contains   ; right  ; boolean
			'a' contains ['a']                   ; 4  ; contains   ; right  ; list
			4711 contains {#global.user}         ; 5  ; contains   ; right  ; object
			{#global.user} contains true         ; 15 ; contains   ; right  ; boolean
			{#global.user} contains ['name']     ; 15 ; contains   ; right  ; list
			true startsWith 't'                  ; 5  ; startsWith ; left   ; boolean
			['a'] startsWith 'a'                 ; 6  ; startsWith ; left   ; list
			{#global.user} startsWith 'a'        ; 15 ; startsWith ; left   ; object
			'a' startsWith ['a']                 ; 4  ; startsWith ; right  ; list
			'a' !startsWith {#global.user}       ; 4  ; startsWith ; right  ; object
			true endsWith 'e'                    ; 5  ; endsWith   ; left   ; boolean
			['a'] endsWith 'a'                   ; 6  ; endsWith   ; left   ; list
			{#global.user} !endsWith 'a'         ; 15 ; endsWith   ; left   ; object
			'true' endsWith true                 ; 7  ; endsWith   ; right  ; boolean
			5 endsWith [5]                       ; 2  ; endsWith   ; right  ; list
			true like 'true'                     ; 5  ; like       ; left   ; boolean
			{#global.user} like '*'              ; 15 ; like       ; left   ; object
			'true' like true                     ; 7  ; like       ; right  ; boolean
			'a' like ['a']                       ; 4  ; like       ; right  ; list
			['a'] !like {#global.user}           ; 6  ; like       ; right  ; object
			'a' in 'abc'                         ; 4  ; in         ; right  ; text
			5 in 5                               ; 2  ; in         ; right  ; number
			true !in true                        ; 5  ; in         ; right  ; boolean
			'name' in {#global.user}             ; 7  ; in         ; right  ; object
			true matches 'true'                  ; 5  ; matches    ; value  ; boolean
			['a'] matches 'a'                    ; 6  ; matches    ; value  ; list
			true && {#global.user} !matches '.*' ; 23 ; matches    ; value  ; object
			true contains null                   ; 5  ; contains   ; left   ; boolean
			['a'] startsWith null                ; 6  ; startsWith ; left   ; list
			true like null                       ; 5  ; like       ; left   ; boolean
			""")
	void valueGivesTheOperatorTheSideAndTheTypeWhenASearchGetsATypeThatItDoesNotAccept(String expression, int position,
			String operator, String side, String type) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.WRONG_TYPE, position, result);
		assertMessageHas(result, "`" + operator + "`", side, type);
	}

	/** The error of the left side is the first one, so the search does not need the right side. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			true contains {#global.none}         ; 5
			['a'] startsWith {#global.none}      ; 6
			false endsWith {#global.none}        ; 6
			true like {#global.none}             ; 5
			""")
	void valueAsksForNoValueOfTheRightSideWhenASearchDoesNotAcceptTheLeftSide(String expression, int position) {
		assertFailed(CalculationError.WRONG_TYPE, position, value(expression, values));
		assertEquals(List.of(), values.questions());
	}

	/**
	 * {@code type} and {@code toJson} accept each type, so they have no such error. A list can hold {@code null}, but
	 * {@code join} and {@code sum} need the text or the number of each element.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number(true)                      ; 0  ; number    ; boolean
			number(null)                      ; 0  ; number    ; null
			number({#global.tags})            ; 0  ; number    ; null
			number([5])                       ; 0  ; number    ; list
			number({#global.user})            ; 0  ; number    ; object
			boolean(null)                     ; 0  ; boolean   ; null
			boolean([true])                   ; 0  ; boolean   ; list
			boolean({#global.user})           ; 0  ; boolean   ; object
			text(null)                        ; 0  ; text      ; null
			text({#global.tags})              ; 0  ; text      ; null
			parseJson(null)                   ; 0  ; parseJson ; null
			parseJson(true)                   ; 0  ; parseJson ; boolean
			parseJson([1])                    ; 0  ; parseJson ; list
			parseJson({#global.user})         ; 0  ; parseJson ; object
			true && boolean(null)             ; 8  ; boolean   ; null
			5 == number([5])                  ; 5  ; number    ; list
			toJson([1, text(null)])           ; 11 ; text      ; null
			text(null) orElse 'none'          ; 0  ; text      ; null
			number(parseJson('null'))         ; 0  ; number    ; null
			lower(null)                       ; 0  ; lower     ; null
			lower(true)                       ; 0  ; lower     ; boolean
			lower(['a'])                      ; 0  ; lower     ; list
			lower({#global.tags}) orElse 'a'  ; 0  ; lower     ; null
			upper(null)                       ; 0  ; upper     ; null
			upper({#global.user})             ; 0  ; upper     ; object
			trim(null)                        ; 0  ; trim      ; null
			trim(false)                       ; 0  ; trim      ; boolean
			length(null)                      ; 0  ; length    ; null
			length(true)                      ; 0  ; length    ; boolean
			length({#global.user})            ; 0  ; length    ; object
			first(null)                       ; 0  ; first     ; null
			first('a')                        ; 0  ; first     ; text
			last({#global.user})              ; 0  ; last      ; object
			last(5)                           ; 0  ; last      ; number
			compact(null)                     ; 0  ; compact   ; null
			compact('a')                      ; 0  ; compact   ; text
			unique(null)                      ; 0  ; unique    ; null
			unique({#global.user})            ; 0  ; unique    ; object
			flatten(null)                     ; 0  ; flatten   ; null
			flatten(5)                        ; 0  ; flatten   ; number
			sum(null)                         ; 0  ; sum       ; null
			sum('5')                          ; 0  ; sum       ; text
			sum([1, null])                    ; 0  ; sum       ; null
			sum([true])                       ; 0  ; sum       ; boolean
			sum([{#global.user}])             ; 0  ; sum       ; object
			entries(null)                     ; 0  ; entries   ; null
			entries([1])                      ; 0  ; entries   ; list
			entries('a')                      ; 0  ; entries   ; text
			base64(null)                      ; 0  ; base64    ; null
			base64(true)                      ; 0  ; base64    ; boolean
			fromBase64(null)                  ; 0  ; fromBase64 ; null
			fromBase64([1])                   ; 0  ; fromBase64 ; list
			true && lower(null)               ; 8  ; lower     ; null
			concat('a', lower(null))          ; 12 ; lower     ; null
			""")
	void valueGivesTheFunctionAndTheTypeWhenAFunctionDoesNotAcceptTheType(String expression, int position,
			String function, String type) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.WRONG_TYPE, position, result);
		assertMessageHas(result, "`" + function + "`", "argument", type);
		assertHasNoNumberOfAnArgument(result);
	}

	/**
	 * With more arguments, the message has the number of the incorrect one. {@code concat} and {@code join} read each value
	 * as a text, but the separator of {@code join} must be a text or a number.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			replace(null, 'a', 'b')           ; 0  ; replace   ; 1 ; null
			replace(['a'], 'a', 'b')          ; 0  ; replace   ; 1 ; list
			replace('a', null, 'b')           ; 0  ; replace   ; 2 ; null
			replace('a', true, 'b')           ; 0  ; replace   ; 2 ; boolean
			replace('a', 'b', null)           ; 0  ; replace   ; 3 ; null
			replace('a', 'b', {#global.user}) ; 0  ; replace   ; 3 ; object
			concat(null, 'a')                 ; 0  ; concat    ; 1 ; null
			concat('a', 'b', {#global.tags})  ; 0  ; concat    ; 3 ; null
			split(null, ',')                  ; 0  ; split     ; 1 ; null
			split(['a'], ',')                 ; 0  ; split     ; 1 ; list
			split('a', null)                  ; 0  ; split     ; 2 ; null
			split('a', true)                  ; 0  ; split     ; 2 ; boolean
			join(null, ',')                   ; 0  ; join      ; 1 ; null
			join('a', ',')                    ; 0  ; join      ; 1 ; text
			join({#global.user}, ',')         ; 0  ; join      ; 1 ; object
			join(['a', null], ',')            ; 0  ; join      ; 1 ; null
			join(['a'], null)                 ; 0  ; join      ; 2 ; null
			join([1, 2], true)                ; 0  ; join      ; 2 ; boolean
			join(['a'], ['b'])                ; 0  ; join      ; 2 ; list
			true && split('a', null) exists   ; 8  ; split     ; 2 ; null
			""")
	void valueGivesTheNumberOfTheArgumentAndTheTypeWhenAFunctionWithMoreArgumentsDoesNotAcceptTheType(
			String expression, int position, String function, int argument, String type) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.WRONG_TYPE, position, result);
		assertMessageHas(result, "`" + function + "`", "argument " + argument, type);
	}

	/** The calculation goes from left to right, so an incorrect argument is the first error. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "replace(null, {#global.none}, 'b')", "replace('a', true, {#global.none})",
			"concat(null, {#global.none})", "concat('a', {#global.tags}, {#global.none})", "split(['a'], {#global.none})",
			"join('a', {#global.none})", "join(['a', null], {#global.none})" })
	void valueAsksForNoValueOfTheNextArgumentWhenAFunctionDoesNotAcceptTheTypeOfTheOneBefore(String expression) {
		assertFailed(CalculationError.WRONG_TYPE, 0, value(expression, values));
		assertFalse(values.questions().contains("{#global.none}"), "the calculation asked for the next argument");
	}

	/** The function examines the content of an argument too before it asks for the next one. */
	@Test
	void valueAsksForNoValueOfTheNextArgumentWhenAFunctionDoesNotAcceptTheContentOfTheOneBefore() {
		assertFailed(CalculationError.INCORRECT_VALUE, 0, value("replace('a', '', {#global.none})", values));
		assertEquals(List.of(), values.questions());
	}

	/**
	 * The operators for numbers accept a text, but only with the JSON form of a number. The digit of the last text is
	 * Arabic.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc' < 5             ; 6  ; <   ; left
			5 < 'abc'             ; 2  ; <   ; right
			'5' >= 'abc'          ; 4  ; >=  ; right
			'' <= 5               ; 3  ; <=  ; left
			' 5' < 6              ; 5  ; <   ; left
			5 > '4 '              ; 2  ; >   ; right
			'05' < 6              ; 5  ; <   ; left
			'+5' < 6              ; 5  ; <   ; left
			'5.' < 6              ; 5  ; <   ; left
			'.5' < 6              ; 5  ; <   ; left
			'5d' < 6              ; 5  ; <   ; left
			'0x5' < 6             ; 6  ; <   ; left
			'1,000' > 5           ; 8  ; >   ; left
			'true' < 5            ; 7  ; <   ; left
			'null' < 5            ; 7  ; <   ; left
			'[5]' < 6             ; 6  ; <   ; left
			'\u0665' < 6          ; 4  ; <   ; left
			""")
	void valueGivesTheErrorOfTheContentWhenAnOperatorForNumbersGetsATextWithoutANumber(String expression, int position,
			String operator, String side) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.INCORRECT_VALUE, position, result);
		assertMessageHas(result, "`" + operator + "`", side, "number");
	}

	/**
	 * {@code number} accepts only the JSON form of a number. The digit of the last text of {@code number} is Arabic.
	 * {@code boolean} accepts only {@code true}, {@code false}, 1 and 0. A text must have exactly this form, so
	 * {@code '1.0'} gives the error. The number 1.0 gives none, because it has the value 1.
	 * <p>
	 * {@code fromBase64} accepts only the standard form of a UTF-8 text, and the characters {@code =} at its end are
	 * complete or absent. The last 2 texts have a byte that UTF-8 does not have, and only the start of a character.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number('abc')                 ; 0 ; number
			number('')                    ; 0 ; number
			number(' 5')                  ; 0 ; number
			number('5 ')                  ; 0 ; number
			number('05')                  ; 0 ; number
			number('+5')                  ; 0 ; number
			number('5.')                  ; 0 ; number
			number('.5')                  ; 0 ; number
			number('5d')                  ; 0 ; number
			number('0x5')                 ; 0 ; number
			number('1,000')               ; 0 ; number
			number('true')                ; 0 ; number
			number('null')                ; 0 ; number
			number('[5]')                 ; 0 ; number
			number('\u0665')              ; 0 ; number
			boolean('')                   ; 0 ; boolean
			boolean('yes')                ; 0 ; boolean
			boolean('True')               ; 0 ; boolean
			boolean(' true')              ; 0 ; boolean
			boolean('null')               ; 0 ; boolean
			boolean('2')                  ; 0 ; boolean
			boolean('1.0')                ; 0 ; boolean
			boolean('1e0')                ; 0 ; boolean
			boolean('0.0')                ; 0 ; boolean
			boolean(2)                    ; 0 ; boolean
			boolean(-1)                   ; 0 ; boolean
			boolean(0.5)                  ; 0 ; boolean
			parseJson('{')                ; 0 ; parseJson
			parseJson('')                 ; 0 ; parseJson
			parseJson('abc')              ; 0 ; parseJson
			false || boolean('yes')       ; 9 ; boolean
			5 == number('abc')            ; 5 ; number
			[1, parseJson('{')]           ; 4 ; parseJson
			parseJson('{') orElse 'none'  ; 0 ; parseJson
			text(number('abc'))           ; 5 ; number
			sum(['abc'])                  ; 0 ; sum
			sum([1, ''])                  ; 0 ; sum
			sum([1, ' 5'])                ; 0 ; sum
			sum(['1e99999999999'])        ; 0 ; sum
			5 == sum(['abc'])             ; 5 ; sum
			fromBase64('w6Q*')            ; 0 ; fromBase64
			fromBase64('Pj4-')            ; 0 ; fromBase64
			fromBase64('Pz8_')            ; 0 ; fromBase64
			fromBase64('\u00E4')          ; 0 ; fromBase64
			fromBase64('A')               ; 0 ; fromBase64
			fromBase64('YWJjZ')           ; 0 ; fromBase64
			fromBase64('YQ==YQ==')        ; 0 ; fromBase64
			fromBase64('YQ=')             ; 0 ; fromBase64
			fromBase64('/w==')            ; 0 ; fromBase64
			fromBase64('ww==')            ; 0 ; fromBase64
			""")
	void valueGivesTheFunctionWhenItAcceptsTheTypeAndNotTheContent(String expression, int position, String function) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.INCORRECT_VALUE, position, result);
		assertMessageHas(result, "`" + function + "`", "argument");
		assertHasNoNumberOfAnArgument(result);
	}

	/**
	 * The calculation reads a long form in parts, and the end of the first text can be the end of a part. The {@code =}
	 * characters are correct only at the end of the full form.
	 */
	@ParameterizedTest(name = "{0} groups of 4 characters before the end")
	@ValueSource(ints = { 0, 1, 1023, 2047, 4095 })
	void valueGivesTheErrorOfTheContentWhenALongBase64FormHasMoreCharactersAfterItsEnd(int groups) {
		String form = "YWFh".repeat(groups) + "YQ==";
		FakeRunValues forms = new FakeRunValues().withValue("{#global.form}", form)
			.withValue("{#global.formWithMore}", form + "YWFh");

		assertCalculated(String.valueOf(3 * groups + 1), value("length(fromBase64({#global.form}))", forms));
		assertFailed(CalculationError.INCORRECT_VALUE, 0, value("fromBase64({#global.formWithMore})", forms));
	}

	/** An element without a text is an error of the first argument, so the function does not need its separator. */
	@Test
	void valueAsksForNoSeparatorWhenAnElementOfJoinHasTooManyDigits() {
		FakeRunValues numbers = longNumbers().withMissing("{#global.none}", MissingReason.NO_VARIABLE);

		assertFailed(CalculationError.ABOVE_LIMIT, 0, value("join([{#global.huge}], {#global.none})", numbers));
		assertEquals(List.of("{#global.huge}"), numbers.questions());
	}

	/** {@code replace} and {@code split} cannot search for an empty text, also in an empty text. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			replace('a', '', 'b')         ; 0 ; replace
			replace('', '', 'b')          ; 0 ; replace
			split('a', '')                ; 0 ; split
			split('', '')                 ; 0 ; split
			true && split('a', '') exists ; 8 ; split
			""")
	void valueGivesTheNumberOfTheArgumentWhenAFunctionSearchesForAnEmptyText(String expression, int position,
			String function) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.INCORRECT_VALUE, position, result);
		assertMessageHas(result, "`" + function + "`", "argument 2");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number('1e99999999999')             ; 0
			true && number('1e-99999999999')    ; 8
			""")
	void valueNamesTheExponentWhenTheFunctionNumberGetsATextWithATooLargeExponent(String expression, int position) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.INCORRECT_VALUE, position, result);
		assertMessageHas(result, "`number`", "exponent");
	}

	/** The text is a JSON number, but the JVM cannot keep its exponent. So the message names the exponent as the cause. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'1e99999999999' > 5       ; 16 ; >   ; left
			5 < '1e99999999999'       ; 2  ; <   ; right
			'1e-99999999999' <= 5     ; 17 ; <=  ; left
			5 >= '1e-99999999999'     ; 2  ; >=  ; right
			""")
	void valueNamesTheExponentWhenAnOperatorForNumbersGetsATextWithATooLargeExponent(String expression, int position,
			String operator, String side) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.INCORRECT_VALUE, position, result);
		assertMessageHas(result, "`" + operator + "`", side, "exponent");
	}

	/** The digits before the point, after it and of the exponent count together, but not the signs and the point. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.longest} == {#global.number}      ; true
			{#global.number} != {#global.longest}      ; false
			{#global.longest} > 5                      ; true
			{#global.longestFraction} < 5              ; true
			5 == {#global.longestFraction}             ; false
			{#global.withExponent} == {#global.zero}   ; true
			{#global.withExponent} > 5                 ; true
			{#global.withEachPart} < 5                 ; true
			5 == {#global.withEachPart}                ; false
			""")
	void valueGivesTheResultWhenANumberInATextHasOneThousandDigits(String expression, String json) {
		assertCalculated(json, value(expression, longNumbers()));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.above} == 5            ; 16 ; ==  ; left
			5 != {#global.above}            ; 2  ; !=  ; right
			[5] == [{#global.above}]        ; 4  ; ==  ; right
			{#global.above} < 5             ; 16 ; <   ; left
			5 <= {#global.above}            ; 2  ; <=  ; right
			{#global.above} > '5'           ; 16 ; >   ; left
			5 >= {#global.above}            ; 2  ; >=  ; right
			{#global.fraction} < 5          ; 19 ; <   ; left
			5 == {#global.fraction}         ; 2  ; ==  ; right
			{#global.aboveExponent} == 5    ; 24 ; ==  ; left
			5 > {#global.aboveExponent}     ; 2  ; >   ; right
			5 == {#global.longExponent}     ; 2  ; ==  ; right
			{#global.longExponent} < 5      ; 23 ; <   ; left
			5 in [{#global.above}]          ; 2  ; in  ; right
			{#global.above} !in [5]         ; 16 ; in  ; left
			[{#global.above}] contains 5    ; 18 ; contains ; left
			[5] contains {#global.above}    ; 4  ; contains ; right
			""")
	void valueNamesTheLimitOfTheDigitsWhenANumberInATextHasMoreThanOneThousandDigits(String expression, int position,
			String operator, String side) {
		CalculationResult<Object> result = value(expression, longNumbers());

		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
		assertMessageHas(result, "`" + operator + "`", side, "1,000", "digit");
	}

	/** A text with 1,001 digits and a letter is no number, and 2 texts are equal by their characters. */
	@Test
	void valueAppliesNoLimitOfTheDigitsWhenTheComparisonReadsNoNumberInTheText() {
		FakeRunValues texts = longNumbers();

		assertAll(() -> assertCalculated("true", value("{#global.above} == {#global.above}", texts)),
				() -> assertCalculated("false", value("{#global.above} == '5'", texts)),
				() -> assertCalculated("false", value("{#global.above} == null", texts)),
				() -> assertCalculated("false", value("{#global.above} == true", texts)),
				() -> assertCalculated("false", value("{#global.noNumber} == 5", texts)),
				() -> assertFailed(CalculationError.INCORRECT_VALUE, 19, value("{#global.noNumber} < 5", texts)));
	}

	/** A search in a text reads a number with all of its digits: those before the point and after it count together. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.number} startsWith '11'                ; true
			'11' contains {#global.number}                  ; false
			{#global.numberWithFraction} contains '1.1'     ; true
			{#global.numberWithExponent} endsWith '00'      ; true
			[{#global.numberWithExponent}] like '10*'       ; true
			{#global.numberWithExponent} matches '10{999}'  ; true
			""")
	void valueGivesTheResultWhenASearchReadsANumberWithOneThousandDigits(String expression, String json) {
		assertCalculated(json, value(expression, longNumbers()));
	}

	/**
	 * In the response of an API, each of these numbers has 1,000 digits or less, because it has an exponent. The digits of
	 * the last 2 numbers can fill the memory.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.aboveNumber} contains '1'              ; 22 ; contains   ; left
			'1' contains {#global.aboveNumber}              ; 4  ; contains   ; right
			{#global.aboveWithFraction} startsWith '1'      ; 28 ; startsWith ; left
			'1' !startsWith {#global.aboveNumber}           ; 4  ; startsWith ; right
			{#global.aboveWithExponent} endsWith '0'        ; 28 ; endsWith   ; left
			{#global.aboveWithExponent} like '1*'           ; 28 ; like       ; left
			[{#global.aboveNumber}] like '1*'               ; 24 ; like       ; left
			'1' like {#global.aboveNumber}                  ; 4  ; like       ; right
			{#global.aboveWithExponent} matches '10*'       ; 28 ; matches    ; value
			{#global.huge} contains '1'                     ; 15 ; contains   ; left
			{#global.huge} matches '10*'                    ; 15 ; matches    ; value
			{#global.tiny} like '0.0*'                      ; 15 ; like       ; left
			""")
	void valueNamesTheLimitOfTheDigitsWhenASearchReadsANumberWithMoreThanOneThousandDigits(String expression,
			int position, String operator, String side) {
		CalculationResult<Object> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> value(expression, longNumbers()));

		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
		assertMessageHas(result, "`" + operator + "`", side, "1,000", "digit");
	}

	/** A text stays the same, and a list compares its elements without their texts. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.above} contains '11'                   ; true
			{#global.above} endsWith {#global.longest}      ; true
			{#global.above} like '1*'                       ; true
			{#global.above} matches '1+'                    ; true
			{#global.above} in [{#global.above}]            ; true
			[{#global.huge}] contains {#global.huge}        ; true
			{#global.huge} in [5, {#global.tiny}]           ; false
			""")
	void valueAppliesNoLimitOfTheDigitsWhenASearchReadsNoNumberInATextAndNoTextOfANumber(String expression,
			String json) {
		assertCalculated(json, value(expression, longNumbers()));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number({#global.longest}) == {#global.number}             ; true
			number({#global.withExponent}) == {#global.zero}          ; true
			text({#global.number}) == {#global.longest}               ; true
			toJson({#global.number}) == {#global.longest}             ; true
			text({#global.numberWithFraction}) matches '-1+[.]1+'     ; true
			toJson({#global.numberWithExponent}) matches '10{999}'    ; true
			parseJson({#global.number}) == {#global.number}           ; true
			length({#global.numberWithExponent})                      ; 1000
			concat({#global.number}, '') == {#global.longest}         ; true
			length(join([{#global.number}, 1], ''))                   ; 1001
			sum([{#global.longest}, 0]) == {#global.number}           ; true
			length(text(sum([{#global.number}, 5])))                  ; 1000
			length(text(sum([{#global.numberWithExponent}, 1])))      ; 1000
			sum([{#global.numberWithFraction}, 1]) < 0                ; true
			""")
	void valueGivesTheResultWhenAFunctionReadsOrWritesANumberWithOneThousandDigits(String expression, String json) {
		assertCalculated(json, value(expression, longNumbers()));
	}

	/** The function counts the digits before it makes the text, because the text of a number can fill the memory. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number({#global.above})                    ; 0  ; number
			true && number({#global.fraction}) == 5    ; 8  ; number
			number({#global.aboveExponent})            ; 0  ; number
			number({#global.longExponent})             ; 0  ; number
			text({#global.aboveNumber})                ; 0  ; text
			text({#global.aboveWithFraction})          ; 0  ; text
			text([1, {#global.aboveWithExponent}])     ; 0  ; text
			text({#global.huge})                       ; 0  ; text
			toJson({#global.aboveNumber})              ; 0  ; toJson
			toJson([[{#global.huge}]])                 ; 0  ; toJson
			5 == toJson({#global.tiny})                ; 5  ; toJson
			parseJson({#global.aboveNumber})           ; 0  ; parseJson
			parseJson({#global.huge})                  ; 0  ; parseJson
			parseJson({#global.above}) orElse 5        ; 0  ; parseJson
			lower({#global.aboveNumber})               ; 0  ; lower
			upper({#global.huge})                      ; 0  ; upper
			trim({#global.tiny})                       ; 0  ; trim
			length({#global.huge})                     ; 0  ; length
			base64({#global.aboveNumber})              ; 0  ; base64
			fromBase64({#global.aboveNumber})          ; 0  ; fromBase64
			""")
	void valueNamesTheLimitOfTheDigitsWhenAFunctionReadsOrWritesANumberWithMoreThanOneThousandDigits(String expression,
			int position, String function) {
		CalculationResult<Object> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> value(expression, longNumbers()));

		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
		assertMessageHas(result, "`" + function + "`", "argument", "digit");
		assertHasNoNumberOfAnArgument(result);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			replace({#global.huge}, '0', '')           ; 0  ; replace ; 1
			replace('1', {#global.tiny}, '')           ; 0  ; replace ; 2
			replace('1', '1', {#global.aboveNumber})   ; 0  ; replace ; 3
			concat('a', {#global.huge})                ; 0  ; concat  ; 2
			concat('a', [{#global.aboveNumber}])       ; 0  ; concat  ; 2
			split('1', {#global.aboveNumber})          ; 0  ; split   ; 2
			join([1, {#global.aboveNumber}], ',')      ; 0  ; join    ; 1
			join(['a', 'b'], {#global.aboveNumber})    ; 0  ; join    ; 2
			""")
	void valueGivesTheNumberOfTheArgumentWhenAFunctionWithMoreArgumentsReadsANumberWithMoreThanOneThousandDigits(
			String expression, int position, String function, int argument) {
		CalculationResult<Object> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> value(expression, longNumbers()));

		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
		assertMessageHas(result, "`" + function + "`", "argument " + argument, "digit");
	}

	/**
	 * The sum of 2 numbers can fill the memory too, so the function counts the digits before it makes the sum. In the last
	 * 2 sums, each element has 1,000 digits or less, and only the result has more. The message tells the 2 cases apart.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			sum([1, {#global.above}])                  ; 0  ; false
			sum([1, {#global.aboveNumber}])            ; 0  ; false
			sum([{#global.huge}, 1])                   ; 0  ; false
			sum([1, {#global.tiny}])                   ; 0  ; false
			sum([{#global.zeroWithManyDigits}, 1])     ; 0  ; false
			true && sum([{#global.huge}, 1]) > 5       ; 8  ; false
			sum([{#global.nines}, 1])                  ; 0  ; true
			sum([{#global.numberWithExponent}, 0.1])   ; 0  ; true
			""")
	void valueTellsIfOnlyTheResultHasTooManyDigitsWhenASumGoesAboveTheLimitOfTheDigits(String expression,
			int position, boolean onlyTheResult) {
		CalculationResult<Object> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> value(expression, longNumbers()));

		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
		assertMessageHas(result, "`sum`", "digit");
		assertEquals(onlyTheResult, messageOf(result).contains("result"), () -> "the message: " + messageOf(result));
	}

	/** A number stays a number, and a text with many digits stays a text. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number({#global.huge}) == {#global.huge}                  ; true
			type({#global.huge})                                      ; "number"
			type({#global.above})                                     ; "text"
			text({#global.above}) == {#global.above}                  ; true
			toJson({#global.above}) matches '"1+"'                    ; true
			length({#global.above})                                   ; 1001
			concat({#global.above}, '') == {#global.above}            ; true
			first([null, {#global.huge}]) == {#global.huge}           ; true
			length(compact([{#global.huge}, null]))                   ; 1
			length(flatten([[{#global.huge}], {#global.tiny}]))       ; 2
			""")
	void valueAppliesNoLimitOfTheDigitsWhenAFunctionReadsNoNumberInATextAndMakesNoTextOfANumber(String expression,
			String json) {
		assertCalculated(json, value(expression, longNumbers()));
	}

	/** The comparison stops at the first difference, and the left object gives the order of the fields. */
	@Test
	void valueGivesNoErrorOfTheDigitsWhenADifferenceComesBeforeTheNumberWithTooManyDigits() {
		FakeRunValues objects = longNumbers()
			.withValue("{#global.idFirst}", JsonFixture.valueOf("{\"id\": 1, \"code\": \"" + "1".repeat(1001) + "\"}"))
			.withValue("{#global.codeFirst}", JsonFixture.valueOf("{\"code\": 5, \"id\": 2}"));

		assertAll(() -> assertCalculated("false", value("[1, {#global.above}] == [2, 5]", objects)),
				() -> assertCalculated("false", value("{#global.idFirst} == {#global.codeFirst}", objects)),
				() -> assertCalculated("true", value("{#global.idFirst} != {#global.codeFirst}", objects)),
				() -> assertFailed(CalculationError.ABOVE_LIMIT, 20,
						value("{#global.codeFirst} == {#global.idFirst}", objects)));
	}

	/** To read a number with this many digits needs hours, and nothing can stop it. */
	@Test
	void valueGivesTheErrorOfTheLimitInAShortTimeWhenATextHasMillionsOfDigits() {
		FakeRunValues large = new FakeRunValues().withValue("{#large_1.rs.body.$}", "1".repeat(20 * MB));

		assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
			assertFailed(CalculationError.ABOVE_LIMIT, 21, value("{#large_1.rs.body.$} == 1", large));
			assertFailed(CalculationError.ABOVE_LIMIT, 2, value("1 < {#large_1.rs.body.$}", large));
		});
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'open'", "'true'", "''", "1", "0", "null", "[true]", "[]", "{#global.user}",
			"{#global.tags}", "{#global.none} orElse 'none'", "(((5)))" })
	void conditionGivesTheErrorOfTheResultWhenTheValueIsNoTruthValue(String expression) {
		assertFailed(CalculationError.WRONG_RESULT, 0, condition(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.user}", "'a'", "''", "'[1]'", "1", "true", "false", "{#global.none} orElse 5",
			"{#global.list} exists" })
	void itemsGivesTheErrorOfTheResultWhenTheValueIsNoListAndNotNull(String expression) {
		assertFailed(CalculationError.WRONG_RESULT, 0, items(expression, values));
	}

	/** For the value {@code null}, the LOOP has 0 rounds. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.list}                    ; ["a",null,{"id":1}]
			[1, null, {#global.yes}]          ; [1,null,true]
			[]                                ; []
			{#global.none} orElse ['a']       ; ["a"]
			{#global.tags}                    ; []
			null                              ; []
			""")
	void itemsGivesTheElementOfEachRoundWhenTheValueIsAListOrNull(String expression, String json) {
		assertCalculated(json, items(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'open'                       ; "open"
			5                            ; 5
			null                         ; null
			true                         ; true
			[1, ['a'], null, false]      ; [1,["a"],null,false]
			{#global.user}               ; {"name":"Anna"}
			{#global.list}               ; ["a",null,{"id":1}]
			[{#global.user}]             ; [{"name":"Anna"}]
			""")
	void valueGivesTheJsonValueWhenAFieldAcceptsEachValue(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The reference reads a part of a request with a secret, or its path goes above a limit. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#call_1.rq.body.$.id}                              ; 0
			{#call_1.rq.body.$.id} orElse 'none'                ; 0
			null orElse {#call_1.rq.body.$.id} orElse 'none'    ; 12
			{#call_1.rq.body.$.id} exists                       ; 0
			{#call_1.rq.body.$.id} !exists                      ; 0
			({#call_1.rq.body.$.id}) empty                      ; 1
			true && {#call_1.rq.body.$.id}                      ; 8
			[1, {#call_1.rq.body.$.id}]                         ; 4
			{#call_1.rq.body.$.id} == null                      ; 0
			5 < {#call_1.rq.body.$.id}                          ; 4
			{#call_1.rq.body.$.id} contains 'a'                 ; 0
			null contains {#call_1.rq.body.$.id}                ; 14
			'a' startsWith {#call_1.rq.body.$.id}               ; 15
			{#call_1.rq.body.$.id} endsWith null                ; 0
			{#call_1.rq.body.$.id} !like '*'                    ; 0
			null in {#call_1.rq.body.$.id}                      ; 8
			{#call_1.rq.body.$.id} matches '.*'                 ; 0
			""")
	void valueGivesTheErrorOfTheRunAtTheReferenceWhenAnOperatorAcceptsAMissingValue(String expression, int position) {
		assertFailed(CalculationError.SECRET_IN_REQUEST, position,
				value(expression, withAnswer(new ValueAnswer.SecretInRequest())));
		assertFailed(CalculationError.ABOVE_LIMIT, position,
				value(expression, withAnswer(new ValueAnswer.AboveLimit(ExceededLimit.TIME))));
	}

	/** The reference reads a part of a request with a secret, or its path goes above a limit. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number({#call_1.rq.body.$.id})                      ; 7
			boolean({#call_1.rq.body.$.id})                     ; 8
			text({#call_1.rq.body.$.id}) orElse 'none'          ; 5
			type({#call_1.rq.body.$.id})                        ; 5
			parseJson({#call_1.rq.body.$.id}) exists            ; 10
			toJson([{#call_1.rq.body.$.id}])                    ; 8
			lower({#call_1.rq.body.$.id}) exists                ; 6
			replace('a', 'b', {#call_1.rq.body.$.id})           ; 18
			concat('a', {#call_1.rq.body.$.id})                 ; 12
			join(['a'], {#call_1.rq.body.$.id})                 ; 12
			first([null, {#call_1.rq.body.$.id}])               ; 13
			sum([{#call_1.rq.body.$.id}])                       ; 5
			entries({#call_1.rq.body.$.id})                     ; 8
			base64({#call_1.rq.body.$.id}) orElse 'none'        ; 7
			""")
	void valueGivesTheErrorOfTheRunAtTheReferenceWhenAFunctionReadsIt(String expression, int position) {
		assertFailed(CalculationError.SECRET_IN_REQUEST, position,
				value(expression, withAnswer(new ValueAnswer.SecretInRequest())));
		assertFailed(CalculationError.ABOVE_LIMIT, position,
				value(expression, withAnswer(new ValueAnswer.AboveLimit(ExceededLimit.TIME))));
	}

	@Test
	void valueGivesTheErrorOfTheRunWhenTheReferenceHasAQuestionMark() {
		String reference = "{#call_1.rq.body.$.id?}";

		assertFailed(CalculationError.SECRET_IN_REQUEST, 0,
				value(reference, new FakeRunValues().withAnswer(reference, new ValueAnswer.SecretInRequest())));
		assertFailed(CalculationError.ABOVE_LIMIT, 0, value(reference,
				new FakeRunValues().withAnswer(reference, new ValueAnswer.AboveLimit(ExceededLimit.MEMORY))));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(ExceededLimit.class)
	void valueNamesTheLimitInTheMessageWhenTheRunGoesAboveALimit(ExceededLimit limit) {
		FakeRunValues aboveTheLimit = withAnswer(new ValueAnswer.AboveLimit(limit));

		String message = messageOf(value("{#call_1.rq.body.$.id}", aboveTheLimit));

		assertTrue(wordsOf(limit).stream().anyMatch(message.toLowerCase(Locale.ROOT)::contains),
				() -> "none of the words " + wordsOf(limit) + " is in: " + message);
	}

	/**
	 * Without a {@code default} branch, a new limit without its words does not compile.
	 *
	 * @return the words, or their starts, of which 1 is sufficient to name the limit
	 */
	private static List<String> wordsOf(ExceededLimit limit) {
		return switch (limit) {
			case RESPONSE_SIZE -> List.of("size", "large");
			case LEVELS -> List.of("level");
			case DIGITS -> List.of("digit");
			case TIME -> List.of("time", "second");
			case MEMORY -> List.of("memory");
			case COMPARISON -> List.of("filter", "compar");
		};
	}

	/** The fake has no answer for the reference, as a run whose start did not name it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.other}", "{#global.other} orElse 'none'", "{#global.other} exists",
			"{#global.other} empty", "true && {#global.other}" })
	void valueLetsAnErrorOfTheEnginePassWhenTheRunDoesNotKnowTheReference(String expression) {
		assertThrowsExactly(IllegalStateException.class, () -> value(expression, values));
	}

	@Test
	void eachCalculationLetsTheCancellationPassWhenTheNodeIsCancelled() {
		CancellationException cancelled = new CancellationException();
		RunValues ofACancelledNode = _ -> {
			throw cancelled;
		};

		assertAll(
				() -> assertSame(cancelled, assertThrowsExactly(CancellationException.class,
						() -> value("{#global.name} orElse 'none'", ofACancelledNode))),
				() -> assertSame(cancelled, assertThrowsExactly(CancellationException.class,
						() -> condition("{#global.name} exists", ofACancelledNode))),
				() -> assertSame(cancelled, assertThrowsExactly(CancellationException.class,
						() -> items("{#global.name}", ofACancelledNode))));
	}

	/** MARKER and 8412750936 are in a quoted text, in a number, or in the value of a reference. */
	@ParameterizedTest(name = "{1}")
	@MethodSource("expressionsWithAnError")
	void messageIsASentenceWithoutAValueWhenTheCalculationGivesAnError(
			BiFunction<String, RunValues, CalculationResult<?>> calculation, String expression) {
		assertSentenceWithoutAValue(calculation, expression);
	}

	/** The message of a JSON reader shows a part of the text that it read, so it must not be in the error. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "number('MARKER')", "number({#global.digits})", "number({#global.object})",
			"number('8412750936e99999999999')", "boolean('MARKER')", "boolean(8412750936)", "boolean(['MARKER'])",
			"text({#global.longNumber})", "text(['MARKER', {#global.longNumber}])", "text({#global.none})",
			"type(['MARKER', {#global.none}])", "toJson({#global.longNumber})",
			"toJson(['MARKER', {#global.longNumber}])", "parseJson('MARKER')", "parseJson('{\"MARKER\": 8412750936')",
			"parseJson('{\"MARKER\": \"MARKER\"} MARKER')", "parseJson('[8412750936 8412750936]')",
			"parseJson('8412750936e99999999999')", "parseJson({#global.digits})", "parseJson({#global.object})",
			"parseJson({#global.longNumber})", "lower(['MARKER'])", "upper({#global.object})", "trim({#global.none})",
			"replace('MARKER', '', '8412750936')", "replace('MARKER', 'MARKER', ['MARKER'])", "concat('MARKER', null)",
			"concat('MARKER', {#global.longNumber})", "split('MARKER', '')", "split(['MARKER'], 8412750936)",
			"join('MARKER', 'MARKER')", "join(['MARKER', null], 'MARKER')", "length({#global.object})",
			"first('MARKER')", "last(8412750936)", "compact('MARKER')", "unique({#global.object})",
			"flatten(8412750936)", "sum(['MARKER'])", "sum([{#global.digits}])", "sum([{#global.longNumber}, 1])",
			"sum([{#global.object}])", "entries(['MARKER'])", "base64({#global.object})", "fromBase64('MARKER*')",
			"fromBase64(8412750936)" })
	void messageIsASentenceWithoutAValueWhenAFunctionGivesAnError(String expression) {
		assertSentenceWithoutAValue(CalculationFixture::value, expression);
	}

	static Stream<Arguments> expressionsWithAnError() {
		BiFunction<String, RunValues, CalculationResult<?>> value = CalculationFixture::value;
		BiFunction<String, RunValues, CalculationResult<?>> condition = CalculationFixture::condition;
		BiFunction<String, RunValues, CalculationResult<?>> items = CalculationFixture::items;
		return Stream.of(arguments(value, "!'MARKER'"), arguments(value, "'MARKER' && true"),
				arguments(value, "false || ['MARKER']"), arguments(value, "!8412750936"),
				arguments(value, "!{#global.text}"), arguments(value, "!{#global.number}"),
				arguments(value, "{#global.object} && true"), arguments(value, "['MARKER', {#global.none}]"),
				arguments(value, "null orElse {#global.none}"), arguments(value, "['MARKER', {url}]"),
				arguments(value, "['MARKER', {#call_1.rq.body.$.id}]"),
				arguments(value, "['MARKER', {#call_1.rs.body.$.id}]"), arguments(value, "'MARKER' < 5"),
				arguments(value, "8412750936 >= {#global.text}"), arguments(value, "['MARKER'] <= 8412750936"),
				arguments(value, "{#global.number} > {#global.object}"), arguments(value, "{#global.digits} == 5"),
				arguments(value, "8412750936 > {#global.digits}"), arguments(value, "'8412750936e99999999999' < 5"),
				arguments(value, "'MARKER' == {#global.none}"), arguments(value, "'MARKER' contains true"),
				arguments(value, "8412750936 contains ['MARKER']"),
				arguments(value, "{#global.object} contains [8412750936]"),
				arguments(value, "'MARKER' contains {#global.none}"),
				arguments(value, "[{#global.digits}] contains 8412750936"),
				arguments(value, "8412750936 in {#global.digits}"), arguments(value, "'MARKER' in {#global.object}"),
				arguments(value, "['MARKER'] startsWith 'MARKER'"),
				arguments(value, "8412750936 endsWith ['MARKER']"),
				arguments(value, "{#global.object} like 'MARKER'"),
				arguments(value, "['MARKER'] like {#global.object}"),
				arguments(value, "['MARKER'] matches 'MARKER'"),
				arguments(value, "{#global.object} matches '8412750936'"),
				arguments(condition, "'MARKER'"),
				arguments(condition, "8412750936"), arguments(condition, "{#global.text}"),
				arguments(condition, "{#global.object}"), arguments(items, "'MARKER'"),
				arguments(items, "{#global.number}"), arguments(items, "{#global.object}"));
	}

	/** An exception or a log line can show a result. */
	@Test
	void theTextFormOfAResultShowsNoValueWhenTheCalculationGivesAValue() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		FakeRunValues markers = new FakeRunValues().withValue("{#global.text}", marker);

		assertAll(() -> assertFalse(value("{#global.text}", markers).toString().contains(marker), "a text"),
				() -> assertFalse(value("['" + marker + "']", markers).toString().contains(marker), "a list"),
				() -> assertFalse(items("[{#global.text}]", markers).toString().contains(marker), "the items"));
	}

	private static void assertSentenceWithoutAValue(BiFunction<String, RunValues, CalculationResult<?>> calculation,
			String expression) {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		FakeRunValues markers = new FakeRunValues().withValue("{#global.text}", marker)
			.withValue("{#global.number}", 8412750936L)
			.withValue("{#global.digits}", "8412750936".repeat(101))
			.withValue("{#global.longNumber}", new BigDecimal("8412750936e1000"))
			.withValue("{#global.object}", JsonFixture.valueOf("{\"" + marker + "\": \"" + marker + "\"}"))
			.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
			.withAnswer("{#call_1.rq.body.$.id}", new ValueAnswer.SecretInRequest())
			.withAnswer("{#call_1.rs.body.$.id}", new ValueAnswer.AboveLimit(ExceededLimit.DIGITS));

		CalculationResult<?> result = calculation.apply(expression.replace("MARKER", marker), markers);

		String message = messageOf(result);
		assertAll(() -> assertTrue(message.matches("\\p{Lu}.*\\."), () -> "no full sentence: " + message),
				() -> assertFalse(message.contains(marker), "the message has the text"),
				() -> assertFalse(message.contains("8412750936"), "the message has the number"),
				() -> assertFalse(result.toString().contains(marker), "the text form has the text"),
				() -> assertFalse(result.toString().contains("8412750936"), "the text form has the number"));
	}

	/** A function with 1 argument needs no number to tell which argument is incorrect. */
	private static void assertHasNoNumberOfAnArgument(CalculationResult<?> result) {
		String message = messageOf(result);
		assertFalse(message.matches(".*argument [0-9].*"), () -> "the number of an argument is in: " + message);
	}

	/** Texts and numbers with 1,000 digits, and with more digits, for the full number or for its exponent. */
	private static FakeRunValues longNumbers() {
		return new FakeRunValues().withValue("{#global.number}", new BigInteger("1".repeat(1000)))
			.withValue("{#global.longest}", "1".repeat(1000))
			.withValue("{#global.longestFraction}", "-" + "1".repeat(500) + "." + "1".repeat(500))
			.withValue("{#global.withExponent}", "1".repeat(999) + "e1")
			.withValue("{#global.zero}", new BigInteger("1".repeat(999) + "0"))
			.withValue("{#global.withEachPart}", "-" + "1".repeat(500) + "." + "1".repeat(499) + "E+1")
			.withValue("{#global.above}", "1".repeat(1001))
			.withValue("{#global.aboveExponent}", "1".repeat(1000) + "e1")
			.withValue("{#global.longExponent}", "1e" + "9".repeat(1001))
			.withValue("{#global.fraction}", "-" + "1".repeat(500) + "." + "1".repeat(501))
			.withValue("{#global.noNumber}", "1".repeat(1001) + "a")
			.withValue("{#global.numberWithFraction}", new BigDecimal("-" + "1".repeat(500) + "." + "1".repeat(500)))
			.withValue("{#global.numberWithExponent}", new BigDecimal("1e999"))
			.withValue("{#global.aboveNumber}", new BigDecimal("1".repeat(990) + "e20"))
			.withValue("{#global.aboveWithFraction}", new BigDecimal("1".repeat(990) + "e-1020"))
			.withValue("{#global.aboveWithExponent}", new BigDecimal("1e1000"))
			.withValue("{#global.huge}", new BigDecimal("1e999999999"))
			.withValue("{#global.tiny}", new BigDecimal("1e-999999999"))
			.withValue("{#global.nines}", new BigInteger("9".repeat(1000)))
			.withValue("{#global.zeroWithManyDigits}", new BigDecimal("0e-999999999"));
	}

	private static FakeRunValues withAnswer(ValueAnswer answer) {
		return new FakeRunValues().withAnswer("{#call_1.rq.body.$.id}", answer);
	}

	private static String messageOf(CalculationResult<?> result) {
		return assertInstanceOf(Failed.class, result).message();
	}

}
