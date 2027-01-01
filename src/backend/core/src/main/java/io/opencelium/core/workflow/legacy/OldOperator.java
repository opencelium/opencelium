package io.opencelium.core.workflow.legacy;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

enum OldOperator {

	IS_NULL("IsNull", Rule.EXISTS, true),

	NOT_NULL("NotNull", Rule.EXISTS, false),

	IS_EMPTY("IsEmpty", Rule.EMPTY, false),

	NOT_EMPTY("NotEmpty", Rule.EMPTY, true),

	CONTAINS("Contains", Rule.CONTAINS, false),

	NOT_CONTAINS("NotContains", Rule.CONTAINS, true),

	CONTAINS_SUB_STR("ContainsSubStr", Rule.CONTAINS_TEXT, false),

	NOT_CONTAINS_SUB_STR("NotContainsSubStr", Rule.CONTAINS_TEXT, true),

	PROPERTY_EXISTS("PropertyExists", Rule.PROPERTY, false),

	PROPERTY_NOT_EXISTS("PropertyNotExists", Rule.PROPERTY, true),

	LIKE("Like", Rule.PATTERN, false),

	NOT_LIKE("NotLike", Rule.PATTERN, true),

	ALLOW_LIST("AllowList", Rule.LIST_OF_PATTERNS, false),

	DENY_LIST("DenyList", Rule.LIST_OF_PATTERNS, true),

	REG_EXP("RegExp", Rule.REGULAR_EXPRESSION, false),

	MATCHES("Matches", Rule.REGULAR_EXPRESSION, false),

	IS_TYPE_OF("IsTypeOf", Rule.TYPE, false);

	enum Rule {

		EXISTS, EMPTY, CONTAINS, CONTAINS_TEXT, PROPERTY, PATTERN, LIST_OF_PATTERNS, REGULAR_EXPRESSION, TYPE

	}

	private static final Map<String, OldOperator> WORDS = Arrays.stream(values())
		.collect(Collectors.toUnmodifiableMap(operator -> operator.word, Function.identity()));

	private final String word;

	private final Rule rule;

	private final boolean opposite;

	OldOperator(String word, Rule rule, boolean opposite) {
		this.word = word;
		this.rule = rule;
		this.opposite = opposite;
	}

	static @Nullable OldOperator ofWord(String word) {
		return WORDS.get(word);
	}

	Rule rule() {
		return rule;
	}

	/// True when the expression is the opposite of the test of the rule.
	boolean isOpposite() {
		return opposite;
	}

	boolean hasAnArgument() {
		return rule != Rule.EXISTS && rule != Rule.EMPTY;
	}

}
