package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathSource;

/**
 * The path of a reference: a JSONPath of the path dialect of an invoker, in which a bracket can also hold the number of
 * the current round of a LOOP, for example <code>$.result[{#loop_1.index}].id</code>. No step of the path is a function,
 * for example {@code $.result.length()}: a reference names a value of its data. A filter can have only the function
 * {@code length()}.
 * <p>
 * An HTTP client can choose many paths with 1 hash code. A {@link java.util.HashSet} still finds a path in a short time,
 * but only because the paths have an order. A set of {@link java.util.Set#copyOf} does not use the order, so its time
 * grows with the square of the number of such paths.
 *
 * @param text       the path from its {@code $}, as the reference gives it, without the {@code ?} at the end of the
 *                   reference
 * @param indexLoops the alias of the LOOP of each index in a bracket, in the order of the text
 */
public record ReferencePath(String text, List<String> indexLoops) implements Comparable<ReferencePath> {

	private static final String ROOT = "$";

	/** The path of a reference that names no place in its data: it gives the full value. */
	static final ReferencePath FULL_VALUE = new ReferencePath(ROOT, List.of());

	private static final String INDEX_START = "{#";

	private static final String INDEX_END = ".index}";

	private static final char POINT = '.';

	private static final char OPEN_BRACKET = '[';

	private static final char CLOSE_BRACKET = ']';

	private static final char FILTER_START = '?';

	private static final String AND = "&&";

	private static final String OR = "||";

	/** The number in place of an index: each number of a round has the same form as this one. */
	private static final int ANY_NUMBER = 0;

	public ReferencePath {
		Objects.requireNonNull(text, "text");
		indexLoops = List.copyOf(indexLoops);
	}

	/**
	 * Reads a path once, from left to right. A number replaces each index before {@link InvokerPath} examines the path,
	 * because the path dialect has no index. A path has no other reference: a <code>{#</code> outside a quoted text
	 * that is no full bracket is a wrong form, also where the dialect reads it as a name.
	 *
	 * @param text the path from its {@code $}
	 * @return the path; empty when the text is outside the path dialect, has a function that no reference can have, or
	 *         has an incorrect index
	 */
	static Optional<ReferencePath> read(String text) {
		if (!text.startsWith(ROOT)) {
			return Optional.empty();
		}
		List<String> indexLoops = new ArrayList<>();
		return withNumbers(text, loop -> {
			indexLoops.add(loop);
			return ANY_NUMBER;
		}).filter(ReferencePath::namesAValue).map(_ -> new ReferencePath(text, indexLoops));
	}

	/**
	 * Gives the path for 1 round, for example {@code $.result[2].id}.
	 *
	 * @param roundOf gives the number of the current round of a LOOP by the alias of the LOOP
	 * @return the JSONPath with a number in place of each index
	 */
	public String inRound(ToIntFunction<String> roundOf) {
		return withNumbers(text, roundOf)
			.orElseThrow(() -> new IllegalStateException("The path of a reference has an incorrect index."));
	}

	/**
	 * Gives the longest start of the path that names 1 place, and the same place in each round, for example
	 * {@code $.result} for <code>$.result[{#loop_1.index}].id</code>. It ends before the first index, and before the first
	 * step that can name more than 1 place. The value at this place is sufficient for all rounds: {@link #fromDefinitePart()}
	 * reads the rest.
	 *
	 * @return a path without an index; {@code $} when only the full value is sufficient, for example for a filter that reads
	 *         the root
	 */
	public ReferencePath definitePart() {
		return new ReferencePath(text.substring(0, endOfDefinitePart()), List.of());
	}

	/**
	 * @return the path from the value at {@link #definitePart()} to the value of 1 round, for example
	 *         <code>$[{#loop_1.index}].id</code>; it has all indexes of this path
	 */
	public ReferencePath fromDefinitePart() {
		return new ReferencePath(ROOT + text.substring(endOfDefinitePart()), indexLoops);
	}

	/**
	 * The path dialect says how many steps name 1 place, and this method finds the end of the last one in the text. Each of
	 * these steps starts with a point or with a bracket outside a quoted text.
	 */
	private int endOfDefinitePart() {
		int definiteSteps = new InvokerPath(PathSource.BODY, inRound(_ -> ANY_NUMBER)).definiteSteps();
		PathQuotes quotes = new PathQuotes();
		int steps = 0;
		for (int i = ROOT.length(); i < text.length(); i++) {
			if (quotes.next(text.charAt(i)) || !startsAStep(i)) {
				continue;
			}
			if (steps == definiteSteps || isTheStepOfAnIndex(i)) {
				return i;
			}
			steps++;
		}
		return text.length();
	}

	/** A bracket directly after a point, for example in {@code $.['id']}, is in the step of the point. */
	private boolean startsAStep(int i) {
		char character = text.charAt(i);
		return character == POINT || character == OPEN_BRACKET && text.charAt(i - 1) != POINT;
	}

	/** The bracket of an index can also come after a point, for example in <code>$.names.[{#loop_1.index}]</code>. */
	private boolean isTheStepOfAnIndex(int start) {
		int bracket = text.charAt(start) == POINT ? start + 1 : start;
		return text.startsWith(OPEN_BRACKET + INDEX_START, bracket);
	}

	/** @return the path with a number in place of each index; empty when an index is incorrect */
	private static Optional<String> withNumbers(String text, ToIntFunction<String> roundOf) {
		StringBuilder withNumbers = new StringBuilder(text.length());
		PathQuotes quotes = new PathQuotes();
		int i = 0;
		while (i < text.length()) {
			char character = text.charAt(i);
			if (quotes.next(character) || !text.startsWith(INDEX_START, i)) {
				withNumbers.append(character);
				i++;
				continue;
			}
			int close = text.indexOf(CLOSE_BRACKET, i);
			if (close < 0 || text.charAt(i - 1) != OPEN_BRACKET) {
				return Optional.empty();
			}
			Optional<String> loop = loopOfIndex(text.substring(i, close));
			if (loop.isEmpty()) {
				return Optional.empty();
			}
			withNumbers.append(roundOf.applyAsInt(loop.get()));
			i = close;
		}
		return Optional.of(withNumbers.toString());
	}

	/**
	 * @param text the text in a bracket
	 * @return the alias of the LOOP when the text is an index, for example <code>{#loop_1.index}</code>; else empty
	 */
	static Optional<String> loopOfIndex(String text) {
		if (!text.startsWith(INDEX_START) || !text.endsWith(INDEX_END)) {
			return Optional.empty();
		}
		return Optional.of(text.substring(INDEX_START.length(), text.length() - INDEX_END.length()))
			.filter(Alias::isAlias);
	}

	/** The limit of the length is the same for each part of a request or of a response: the limit of a body path. */
	private static boolean namesAValue(String jsonPath) {
		try {
			return !new InvokerPath(PathSource.BODY, jsonPath).hasFunctionThatARunRefuses();
		}
		catch (IllegalArgumentException outsideTheDialect) {
			return false;
		}
	}

	/**
	 * Counts the conditions in the filters of the path. A {@code ?} starts the first condition of a filter, and
	 * {@code &&} and {@code ||} each start 1 more. A quoted text that holds these characters counts too: Jayway reads
	 * the filter, and a count that sees the end of a quoted text at another place than Jayway could miss conditions.
	 */
	int filterConditions() {
		int conditions = 0;
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character == FILTER_START) {
				conditions++;
			}
			else if (text.startsWith(AND, i) || text.startsWith(OR, i)) {
				conditions++;
				i++;
			}
		}
		return conditions;
	}

	/**
	 * Compares the texts, and then the aliases of the indexes from the first to the last. The result is 0 only for equal
	 * paths.
	 */
	@Override
	public int compareTo(ReferencePath other) {
		int byText = text.compareTo(other.text);
		return byText != 0 ? byText
				: Arrays.compare(indexLoops.toArray(String[]::new), other.indexLoops.toArray(String[]::new));
	}

	/** Only the number of the indexes: a path can hold a credential, for example in a filter. */
	@Override
	public String toString() {
		return "ReferencePath[indexes=" + indexLoops.size() + "]";
	}

}
