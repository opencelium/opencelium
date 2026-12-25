package io.opencelium.execution.ocel;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The functions of an expression, each with its name, its number of arguments and the rule for its result. A function
 * without a rule is a part of the language, but a calculation does not have it.
 */
public enum ExpressionFunction {

	/** {@code number(value)}: the value as a number. */
	NUMBER("number", 1, TypeFunctions::number),

	/** {@code text(value)}: the value as a text. */
	TEXT("text", 1, ValueText::ofEachType),

	/** {@code boolean(value)}: the value as {@code true} or {@code false}. */
	BOOLEAN("boolean", 1, TypeFunctions::truthValue),

	/** {@code type(value)}: the name of the type of the value as a text. */
	TYPE("type", 1, (argument, _, _) -> ValueType.of(argument).text()),

	/** {@code lower(text)}: the text in small letters. */
	LOWER("lower", 1),

	/** {@code upper(text)}: the text in capital letters. */
	UPPER("upper", 1),

	/** {@code trim(text)}: the text without white space at its 2 ends. */
	TRIM("trim", 1),

	/** {@code replace(text, old, new)}: the text with the new text at each place of the old one. */
	REPLACE("replace", 3),

	/** {@code concat(text, text, ...)}: 1 text from 2 texts or more. */
	CONCAT("concat", 2, Integer.MAX_VALUE),

	/** {@code split(text, separator)}: a list with the parts of the text. */
	SPLIT("split", 2),

	/** {@code join(list, separator)}: 1 text from the elements of the list. */
	JOIN("join", 2),

	/** {@code length(value)}: the number of characters or elements. */
	LENGTH("length", 1),

	/** {@code first(list)}: the first element that is not {@code null}. */
	FIRST("first", 1),

	/** {@code last(list)}: the last element that is not {@code null}. */
	LAST("last", 1),

	/** {@code compact(list)}: the list without {@code null}. */
	COMPACT("compact", 1),

	/** {@code unique(list)}: the list without repeated elements. */
	UNIQUE("unique", 1),

	/** {@code flatten(list)}: the list with 1 level less. */
	FLATTEN("flatten", 1),

	/** {@code sum(list)}: the sum of the numbers in the list. */
	SUM("sum", 1),

	/** {@code entries(object)}: a list with a key and a value for each field of the object. */
	ENTRIES("entries", 1),

	/** {@code parseJson(text)}: the value of a JSON text. */
	PARSE_JSON("parseJson", 1, TypeFunctions::valueOfJson),

	/** {@code toJson(value)}: the JSON text of the value. */
	TO_JSON("toJson", 1, ValueJson::textOf),

	/** {@code base64(text)}: the Base64 form of the text. */
	BASE64("base64", 1),

	/** {@code fromBase64(text)}: the text of a Base64 form. */
	FROM_BASE64("fromBase64", 1);

	private static final Map<String, ExpressionFunction> BY_NAME = Arrays.stream(values())
		.collect(Collectors.toUnmodifiableMap(function -> function.text, Function.identity()));

	/** The name of the function in an expression. */
	private final String text;

	private final int minArguments;

	private final int maxArguments;

	/** {@code null} for a function that a calculation does not have. */
	private final FunctionRule rule;

	ExpressionFunction(String text, int arguments) {
		this(text, arguments, arguments);
	}

	ExpressionFunction(String text, int minArguments, int maxArguments) {
		this(text, minArguments, maxArguments, null);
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

	/** @return the rule for the result; empty for a function that a calculation does not have */
	Optional<FunctionRule> rule() {
		return Optional.ofNullable(rule);
	}

}
