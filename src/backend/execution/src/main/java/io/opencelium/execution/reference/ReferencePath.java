package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathQuotes;
import io.opencelium.execution.path.PathSource;

/**
 * Comparable, because an HTTP client can choose many paths with 1 hash code: a {@link java.util.HashSet} still finds a
 * path fast then, and a set of {@link java.util.Set#copyOf} does not.
 */
public record ReferencePath(String text, List<String> indexLoops) implements Comparable<ReferencePath> {

	private static final String ROOT = "$";

	static final ReferencePath FULL_VALUE = new ReferencePath(ROOT, List.of());

	private static final String INDEX_START = "{#";

	private static final String INDEX_END = ".index}";

	private static final char POINT = '.';

	private static final char OPEN_BRACKET = '[';

	private static final char CLOSE_BRACKET = ']';

	private static final char FILTER_START = '?';

	private static final String AND = "&&";

	private static final String OR = "||";

	private static final int ANY_NUMBER = 0;

	public ReferencePath {
		Objects.requireNonNull(text, "text");
		indexLoops = List.copyOf(indexLoops);
	}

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

	public String inRound(ToIntFunction<String> roundOf) {
		return withNumbers(text, roundOf)
			.orElseThrow(() -> new IllegalStateException("The path of a reference has an incorrect index."));
	}

	/** Ends also before the first index, so that 1 kept value is sufficient for all rounds. */
	public ReferencePath definitePart() {
		return new ReferencePath(text.substring(0, endOfDefinitePart()), List.of());
	}

	public ReferencePath fromDefinitePart() {
		return new ReferencePath(ROOT + text.substring(endOfDefinitePart()), indexLoops);
	}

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

	/** For Jayway, a bracket directly after a point is in the step of the point, for example in {@code $.['id']}. */
	private boolean startsAStep(int i) {
		char character = text.charAt(i);
		return character == POINT || character == OPEN_BRACKET && text.charAt(i - 1) != POINT;
	}

	private boolean isTheStepOfAnIndex(int start) {
		int bracket = text.charAt(start) == POINT ? start + 1 : start;
		return text.startsWith(OPEN_BRACKET + INDEX_START, bracket);
	}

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

	static Optional<String> loopOfIndex(String text) {
		if (!text.startsWith(INDEX_START) || !text.endsWith(INDEX_END)) {
			return Optional.empty();
		}
		return Optional.of(text.substring(INDEX_START.length(), text.length() - INDEX_END.length()))
			.filter(Alias::isAlias);
	}

	/** As a body path for each part, so that the limit of the length does not depend on the part. */
	private static boolean namesAValue(String jsonPath) {
		try {
			return !new InvokerPath(PathSource.BODY, jsonPath).hasFunctionThatARunRefuses();
		}
		catch (IllegalArgumentException outsideTheDialect) {
			return false;
		}
	}

	/** Also counts a quoted text: with another end of a quoted text than Jayway, a count could miss conditions. */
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
