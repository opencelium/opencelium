package io.opencelium.execution.ocel;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The functions of an expression, each with its name, its number of arguments and the rule for its result. A function
 * without a rule does not compile, so a calculation has each function of the language.
 */
public enum ExpressionFunction {

	/** {@code number(value)}: the value as a number. */
	NUMBER("number", TypeFunctions::number),

	/** {@code text(value)}: the value as a text. */
	TEXT("text", ValueText::ofEachType),

	/** {@code boolean(value)}: the value as {@code true} or {@code false}. */
	BOOLEAN("boolean", TypeFunctions::truthValue),

	/** {@code type(value)}: the name of the type of the value as a text. */
	TYPE("type", (argument, _, _) -> ValueType.of(argument).text()),

	/** {@code lower(text)}: the text in small letters. */
	LOWER("lower", TextFunctions::lower),

	/** {@code upper(text)}: the text in capital letters. */
	UPPER("upper", TextFunctions::upper),

	/** {@code trim(text)}: the text without white space at its 2 ends. */
	TRIM("trim", TextFunctions::trim),

	/** {@code replace(text, old, new)}: the text with the new text at each place of the old one. */
	REPLACE("replace", 3, TextFunctions::replace),

	/** {@code concat(text, text, ...)}: 1 text from 2 texts or more. */
	CONCAT("concat", 2, Integer.MAX_VALUE, TextFunctions::concat),

	/** {@code split(text, separator)}: a list with the parts of the text. */
	SPLIT("split", 2, TextFunctions::split),

	/** {@code join(list, separator)}: 1 text from the elements of the list. */
	JOIN("join", 2, TextFunctions::join),

	/** {@code length(value)}: the number of characters or elements. */
	LENGTH("length", ListFunctions::length),

	/** {@code first(list)}: the first element that is not {@code null}. */
	FIRST("first", ListFunctions::first),

	/** {@code last(list)}: the last element that is not {@code null}. */
	LAST("last", ListFunctions::last),

	/** {@code compact(list)}: the list without {@code null}. */
	COMPACT("compact", ListFunctions::compact),

	/** {@code unique(list)}: the list without repeated elements. */
	UNIQUE("unique", ListFunctions::unique),

	/** {@code flatten(list)}: the list with 1 level less. */
	FLATTEN("flatten", ListFunctions::flatten),

	/** {@code sum(list)}: the sum of the numbers in the list. */
	SUM("sum", ListFunctions::sum),

	/** {@code entries(object)}: a list with a key and a value for each field of the object. */
	ENTRIES("entries", ListFunctions::entries),

	/** {@code parseJson(text)}: the value of a JSON text. */
	PARSE_JSON("parseJson", TypeFunctions::valueOfJson),

	/** {@code toJson(value)}: the JSON text of the value. */
	TO_JSON("toJson", ValueJson::textOf),

	/** {@code base64(text)}: the Base64 form of the text. */
	BASE64("base64", 1, TextFunctions::base64),

	/** {@code fromBase64(text)}: the text of a Base64 form. */
	FROM_BASE64("fromBase64", TextFunctions::fromBase64);

	private static final Map<String, ExpressionFunction> BY_NAME = Arrays.stream(values())
		.collect(Collectors.toUnmodifiableMap(function -> function.text, Function.identity()));

	/** The name of the function in an expression. */
	private final String text;

	private final int minArguments;

	private final int maxArguments;

	private final FunctionRule rule;

	/** A function with 1 argument that accepts no value with the secret mark. */
	ExpressionFunction(String text, SingleArgumentRule rule) {
		this(text, 1, (arguments, meter) -> rule.resultOf(arguments.valueAt(0), arguments.placeOf(0), meter));
	}

	ExpressionFunction(String text, int arguments, FunctionRule rule) {
		this(text, arguments, arguments, rule);
	}

	ExpressionFunction(String text, int minArguments, int maxArguments, FunctionRule rule) {
		this.text = text;
		this.minArguments = minArguments;
		this.maxArguments = maxArguments;
		this.rule = rule;
	}

	/** @return the function with the name; empty for each other word. The name is case-sensitive. */
	static Optional<ExpressionFunction> ofName(String name) {
		return Optional.ofNullable(BY_NAME.get(name));
	}

	/** @return the name of the function in an expression */
	String text() {
		return text;
	}

	/** @return {@code true} when the function can have this number of arguments */
	boolean takes(int arguments) {
		return arguments >= minArguments && arguments <= maxArguments;
	}

	/** @return the rule for the result */
	FunctionRule rule() {
		return rule;
	}

}
