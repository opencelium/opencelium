package io.opencelium.execution.ocel;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum ExpressionFunction {

	NUMBER("number", TypeFunctions::number),

	TEXT("text", ValueText::ofEachType),

	BOOLEAN("boolean", TypeFunctions::truthValue),

	TYPE("type", (argument, _, _) -> ValueType.of(argument).text()),

	LOWER("lower", TextFunctions::lower),

	UPPER("upper", TextFunctions::upper),

	TRIM("trim", TextFunctions::trim),

	REPLACE("replace", 3, TextFunctions::replace),

	CONCAT("concat", 2, Integer.MAX_VALUE, TextFunctions::concat),

	SPLIT("split", 2, TextFunctions::split),

	JOIN("join", 2, TextFunctions::join),

	LENGTH("length", ListFunctions::length),

	FIRST("first", ListFunctions::first),

	LAST("last", ListFunctions::last),

	COMPACT("compact", ListFunctions::compact),

	UNIQUE("unique", ListFunctions::unique),

	FLATTEN("flatten", ListFunctions::flatten),

	SUM("sum", ListFunctions::sum),

	ENTRIES("entries", ListFunctions::entries),

	PARSE_JSON("parseJson", TypeFunctions::valueOfJson),

	TO_JSON("toJson", ValueJson::textOf),

	BASE64("base64", 1, TextFunctions::base64),

	FROM_BASE64("fromBase64", TextFunctions::fromBase64);

	private static final Map<String, ExpressionFunction> BY_NAME = Arrays.stream(values())
		.collect(Collectors.toUnmodifiableMap(function -> function.text, Function.identity()));

	private final String text;

	private final int minArguments;

	private final int maxArguments;

	private final FunctionRule rule;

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

	static Optional<ExpressionFunction> ofName(String name) {
		return Optional.ofNullable(BY_NAME.get(name));
	}

	String text() {
		return text;
	}

	boolean takes(int arguments) {
		return arguments >= minArguments && arguments <= maxArguments;
	}

	FunctionRule rule() {
		return rule;
	}

}
