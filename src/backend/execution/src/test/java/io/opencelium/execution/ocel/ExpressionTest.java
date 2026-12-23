package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.ocel.Expression.Comparison;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.NumberValue;
import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.Reference;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.ocel.ExpressionResult.Correct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The tree of an expression gives each part of it as 1 list, so a caller finds each reference, each placeholder and each
 * quoted text at each depth. A part comes before the parts in it, and the parts of 1 kind have the order of the text. The
 * pattern after {@code matches} is no part of its own.
 */
class ExpressionTest {

	private static final Expression A = new TextValue("a");

	private static final Expression B = new TextValue("b");

	private static final Expression C = new TextValue("c");

	@ParameterizedTest(name = "{0}")
	@MethodSource("expressionsWithTheirQuotedTexts")
	void partsGivesEachQuotedTextInTheOrderOfTheTextWhenItIsInEachKindOfAPart(String text, List<Expression> texts) {
		assertEquals(texts, treeOf(text).parts().stream().filter(TextValue.class::isInstance).toList());
	}

	static Stream<Arguments> expressionsWithTheirQuotedTexts() {
		return Stream.of(arguments("'a'", List.of(A)), arguments("['a', ['b'], 'c']", List.of(A, B, C)),
				arguments("concat('a', lower('b'), 'c')", List.of(A, B, C)),
				arguments("'a' orElse 'b' orElse 'c'", List.of(A, B, C)), arguments("!('a' == 'b')", List.of(A, B)),
				arguments("'a' !in ['b', 'c']", List.of(A, B, C)), arguments("'a' matches 'b'", List.of(A)),
				arguments("'a' !matches 'b'", List.of(A)), arguments("'a' exists", List.of(A)),
				arguments("'a' !empty", List.of(A)), arguments("'a' exists && 'b' empty && 'c' exists", List.of(A, B, C)),
				arguments("'a' exists || 'b' empty || 'c' exists", List.of(A, B, C)), arguments("[]", List.of()));
	}

	/** The quoted text looks like a reference and a placeholder, and it is only a text. */
	@Test
	void partsGivesAPartBeforeThePartsInItWhenAnExpressionHasEachKindOfAValue() {
		Expression tree = treeOf("[{#global.a}, {url}, -1.5, null] == '{#global.b} {url}'");
		Comparison comparison = assertInstanceOf(Comparison.class, tree);

		assertEquals(List.of(comparison, comparison.left(), new Reference(1, 12), new Placeholder(14, 19),
				new NumberValue(new BigDecimal("-1.5")), FixedWord.NULL, new TextValue("{#global.b} {url}")),
				tree.parts());
	}

	private static Expression treeOf(String text) {
		return assertInstanceOf(Correct.class, ExpressionReader.read(text)).tree();
	}

}
