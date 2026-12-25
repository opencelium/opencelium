package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.listsInEachOther;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The functions that read a list, and {@code entries}, which gives a list from an object:
 * <ul>
 * <li>{@code first} and {@code last} give the first or the last element that is not {@code null}, or else
 * {@code null}.</li>
 * <li>{@code compact} removes only {@code null}, and {@code flatten} removes 1 level.</li>
 * <li>{@code unique} keeps the first of equal elements. Equal numbers can have different forms, for example 1 and 1.0.
 * A number is never equal to a text here, also in a list or in an object.</li>
 * <li>{@code sum} is exact, and it accepts the values that the function {@code number} accepts.</li>
 * <li>{@code entries} keeps the order of the fields.</li>
 * </ul>
 * No function changes the list that it reads, because another round can read the same list.
 */
class CalculationListFunctionTest {

	private final FakeRunValues values = new FakeRunValues()
		.withValue("{#global.user}", JsonFixture.valueOf("{\"name\": \"Anna\", \"tags\": null, \"ids\": [1, 2]}"))
		.withValue("{#global.empty}", JsonFixture.valueOf("{}"))
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE);

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			length([])                      ; 0
			length(['a'])                   ; 1
			length([1, null, [1, 2]])       ; 3
			length({#global.none} orElse []) ; 0
			""")
	void lengthGivesTheNumberOfElementsWhenItReadsAList(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			first(['a', 'b'])                 ; "a"
			first([null, null, 'b', 'c'])     ; "b"
			first([null, false, true])        ; false
			first(['', 'a'])                  ; ""
			first([[], 'a'])                  ; []
			first([null, {#global.user}])     ; {"name":"Anna","tags":null,"ids":[1,2]}
			last(['a', 'b'])                  ; "b"
			last(['a', 'b', null, null])      ; "b"
			last([1, 0, null])                ; 0
			last(['a', ''])                   ; ""
			last(['a', [null]])               ; [null]
			""")
	void firstAndLastGiveTheElementAtTheirEndWhenAnElementIsNotNull(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			first([])                         ; null
			first([null, null])               ; null
			last([])                          ; null
			last([null])                      ; null
			first([]) orElse 'none'           ; "none"
			last([null]) exists               ; false
			""")
	void firstAndLastGiveNullWhenTheListHasNoOtherElement(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			compact([null, 1, null, 'a', null])  ; [1,"a"]
			compact([0, '', false, []])          ; [0,"",false,[]]
			compact([[null], null])              ; [[null]]
			compact([null])                      ; []
			compact([])                          ; []
			""")
	void compactGivesTheListWithoutNullWhenItReadsAList(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** 1 and 1.0 are equal, and the first of them stays. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			unique([1, 1.0, '1'])                     ; [1,"1"]
			unique([1.0, 1, 1.00])                    ; [1.0]
			unique(['1', 1, '1.0', 1])                ; ["1",1,"1.0"]
			unique(['b', 'a', 'b', 'a'])              ; ["b","a"]
			unique(['a', 'A', 'a '])                  ; ["a","A","a "]
			unique([0, 0.0, 0.00])                    ; [0]
			unique([100, 1e2, 10e1, 1000e-1])         ; [100]
			unique([null, 'null', null])              ; [null,"null"]
			unique([true, 'true', true, 1, false, 0]) ; [true,"true",1,false,0]
			unique([[1, 2], [1.0, 2], [2, 1]])        ; [[1,2],[2,1]]
			unique([[], '', null, []])                ; [[],"",null]
			unique([['a', 'b'], ['a\\'1:b']])        ; [["a","b"],["a'1:b"]]
			unique([[5], ['5']])                      ; [[5],["5"]]
			unique([[5], [5.0]])                      ; [[5]]
			unique([12345678901234567890, 12345678901234567891]) ; [12345678901234567890,12345678901234567891]
			unique([])                                ; []
			""")
	void uniqueGivesTheFirstOfEqualElementsWhenItReadsAList(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** Objects are equal with the same fields and equal values, in each order. A field with {@code null} is a field. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			[{"a": 1, "b": 2}, {"b": 2.0, "a": 1}]        ; [{"a":1,"b":2}]
			[{"a": 1}, {"a": 2}, {"b": 1}, {"a": 1.0}]    ; [{"a":1},{"a":2},{"b":1}]
			[{"a": null}, {}, {"b": null}, {"a": null}]   ; [{"a":null},{},{"b":null}]
			[{"a": {"b": [1]}}, {"a": {"b": [1.0]}}]      ; [{"a":{"b":[1]}}]
			[{}, [], {}]                                  ; [{},[]]
			[{"a": 5}, {"a": "5"}, {"a": 5.0}]            ; [{"a":5},{"a":"5"}]
			""")
	void uniqueGivesTheFirstOfEqualObjectsWhenTheirFieldsHaveAnotherOrder(String list, String json) {
		FakeRunValues objects = new FakeRunValues().withValue("{#global.list}", JsonFixture.valueOf(list));

		assertCalculated(json, value("unique({#global.list})", objects));
	}

	/** A run gives numbers of different Java types, and for Java these are different values. */
	@Test
	void uniqueGivesOneNumberWhenEqualNumbersHaveDifferentJavaTypes() {
		FakeRunValues numbers = new FakeRunValues().withValue("{#global.list}",
				List.of(7, 7L, new BigInteger("7"), new BigDecimal("7"), new BigDecimal("7.00"),
						new BigDecimal("70e-1")));

		assertCalculated("[7]", value("unique({#global.list})", numbers));
	}

	/** The full text of each of these numbers needs 1 GB. */
	@Test
	void uniqueGivesTheFirstOfEqualNumbersInAShortTimeWhenTheyHaveALargeExponent() {
		FakeRunValues numbers = new FakeRunValues().withValue("{#global.list}",
				List.of(new BigDecimal("1e999999999"), new BigDecimal("10e999999998"), new BigDecimal("1e-999999999"),
						new BigDecimal("1.0e-999999999"), 1));

		CalculationResult<Object> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> value("length(unique({#global.list}))", numbers));

		assertCalculated("3", result);
	}

	/** A value that a run keeps can have 1,100 levels, and the calculation is on the virtual thread of the node. */
	@Test
	void uniqueGivesTheFirstOfEqualElementsWhenTheyHaveVeryManyLevels() throws Exception {
		FakeRunValues deep = new FakeRunValues().withValue("{#global.first}", listsInEachOther(1100))
			.withValue("{#global.second}", listsInEachOther(1100))
			.withValue("{#global.third}", listsInEachOther(1099));

		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			assertCalculated("2", nodes
				.submit(() -> value("length(unique([{#global.first}, {#global.second}, {#global.third}]))", deep))
				.get());
		}
	}

	/** Without the zeros at its end, the first number has an exponent that Java cannot keep in a number. */
	@Test
	void uniqueGivesTheFirstOfEqualNumbersWhenTheyHaveTheLargestExponent() {
		FakeRunValues numbers = new FakeRunValues().withValue("{#global.list}",
				List.of(new BigDecimal("100e2147483647"), new BigDecimal("1000e2147483646"),
						new BigDecimal("1e2147483647"), new BigDecimal("0e2147483647"), 0));

		assertCalculated("3", value("length(unique({#global.list}))", numbers));
	}

	/** Only 1 level goes away, and an element that is no list stays the same. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			flatten([[1, 2], [3]])                 ; [1,2,3]
			flatten([[1, 2], 3, 'a', [[4]], []])   ; [1,2,3,"a",[4]]
			flatten([null, [null]])                ; [null,null]
			flatten([{#global.user}, [true]])      ; [{"name":"Anna","tags":null,"ids":[1,2]},true]
			flatten([1, 2])                        ; [1,2]
			flatten([[]])                          ; []
			flatten([])                            ; []
			flatten(flatten([[[1]], [[2]]]))       ; [1,2]
			""")
	void flattenGivesTheListWithOneLevelLessWhenItReadsAList(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The sum has each digit. The numbers of the processor give 0.30000000000000004 for the sum of 0.1 and 0.2. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			sum([1.5, 1.5])                    ; 3.0
			sum([1, 2, 3])                     ; 6
			sum([])                            ; 0
			sum([1.50])                        ; 1.50
			sum([0.1, 0.2])                    ; 0.3
			sum([5, -7])                       ; -2
			sum([1, '2'])                      ; 3
			sum(['1.50', 2])                   ; 3.50
			sum([12345678901234567890, 1])     ; 12345678901234567891
			sum([9007199254740993, 0.5])       ; 9007199254740993.5
			sum(split('1,2,3', ','))           ; 6
			""")
	void sumGivesTheExactSumWhenTheListHasNumbersAndTheirTexts(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The form of the result is free: 1e3 and 1000 are the same number. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			sum([1e3, 1])         ; 1001
			sum(['1e3'])          ; 1000
			sum([1e-3, 1])        ; 1.001
			sum([1.5, -1.5])      ; 0
			""")
	void sumGivesTheNumberWhenAnElementHasAnExponentOrTheSumIsZero(String expression, String number) {
		Object result = assertInstanceOf(Calculated.class, value(expression, values)).value();

		BigDecimal exact = new BigDecimal(assertInstanceOf(Number.class, result).toString());
		assertEquals(0, exact.compareTo(new BigDecimal(number)), () -> "the number is " + exact);
	}

	@Test
	void sumGivesTheExactSumWhenTheNumbersHaveDifferentJavaTypes() {
		FakeRunValues numbers = new FakeRunValues().withValue("{#global.list}",
				List.of(Integer.MAX_VALUE, 1, Long.MAX_VALUE, new BigInteger("1"), new BigDecimal("0.25")));

		assertCalculated("9223372039002259456.25", value("sum({#global.list})", numbers));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			entries(parseJson('{"a":1}'))                   | [{"key":"a","value":1}]
			entries(parseJson('{"b": 1.50, "a": [null]}'))  | [{"key":"b","value":1.50},{"key":"a","value":[null]}]
			entries({#global.user})  | [{"key":"name","value":"Anna"},{"key":"tags","value":null},{"key":"ids","value":[1,2]}]
			entries({#global.empty})                        | []
			entries(first(entries({#global.user})))         | [{"key":"key","value":"name"},{"key":"value","value":"Anna"}]
			""")
	void entriesGivesTheKeyAndTheValueOfEachFieldInTheirOrderWhenItReadsAnObject(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The lists and the object refuse each change with an exception, as a value that the rounds of a LOOP read. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			length({#global.list})         | 5
			first({#global.list})          | [2,1]
			last({#global.list})           | [2,1]
			compact({#global.list})        | [[2,1],1,[2,1]]
			unique({#global.list})         | [null,[2,1],1]
			flatten({#global.list})        | [null,2,1,1,null,2,1]
			sum({#global.numbers})         | 6
			join({#global.numbers}, ',')   | 3,1,2
			entries({#global.object})      | [{"key":"b","value":[2,1]},{"key":"a","value":null}]
			""")
	void eachListFunctionLeavesTheListAsItIsWhenAnotherRoundReadsItToo(String expression, String result) {
		List<Object> inner = List.of(2, 1);
		List<Object> list = Collections.unmodifiableList(Arrays.asList(null, inner, 1, null, inner));
		Map<?, ?> object = Collections
			.unmodifiableMap((Map<?, ?>) JsonFixture.valueOf("{\"b\": [2, 1], \"a\": null}"));
		FakeRunValues shared = new FakeRunValues().withValue("{#global.list}", list)
			.withValue("{#global.numbers}", List.of(3, 1, 2))
			.withValue("{#global.object}", object);

		Object calculated = assertInstanceOf(Calculated.class, value(expression, shared)).value();

		assertEquals(result, calculated instanceof String text ? text : jsonOf(calculated));
		assertEquals("[null,[2,1],1,null,[2,1]]", jsonOf(list));
		assertEquals("{\"b\":[2,1],\"a\":null}", jsonOf(object));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			sum([1, 2]) == '3.0'                                  ; true
			length([1, 2]) >= 2                                   ; true
			compact([null]) empty                                 ; true
			first(['a', 'b']) in ['a']                            ; true
			unique([1, 1]) == [1]                                 ; true
			flatten([['vip'], ['new']]) contains 'new'            ; true
			entries({#global.user}) contains {#global.user}       ; false
			""")
	void valueUsesTheResultOfAFunctionWhenAnOperatorReadsIt(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@Test
	void conditionAndItemsAcceptTheResultOfAFunctionOnlyWhenItHasTheirType() {
		assertAll(() -> assertCalculated("true", condition("first([null, true])", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0, condition("length(['a'])", values)),
				() -> assertCalculated("[1,2]", items("compact([1, null, 2])", values)),
				() -> assertCalculated("[]", items("first([])", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0, items("sum([1])", values)));
	}

}
