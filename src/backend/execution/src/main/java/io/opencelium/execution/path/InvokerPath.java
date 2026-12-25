package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.JsonPathException;
import com.jayway.jsonpath.Option;
import com.jayway.jsonpath.internal.function.PathFunctionFactory;
import com.jayway.jsonpath.internal.path.ArrayIndexToken;
import com.jayway.jsonpath.internal.path.CompiledPath;
import com.jayway.jsonpath.internal.path.FunctionPathToken;
import com.jayway.jsonpath.internal.path.PathCompiler;
import com.jayway.jsonpath.internal.path.PathToken;
import com.jayway.jsonpath.internal.path.PredicatePathToken;
import com.jayway.jsonpath.internal.path.PropertyPathToken;

/**
 * A path into a response in the dialect of the invoker format: {@code body.$} or {@code header.$}, followed by a
 * JSONPath of the Jayway dialect without the text {@code =~}, also in a quoted value, and with 500 characters or less
 * in all. The filter {@code =~} is refused because it runs a regular expression of the file without a time limit, and
 * the limit of the length keeps the reader of the path from a stack overflow. The constructor refuses a path outside
 * the dialect, and the refusal holds no part of the path text, because a path comes from an uploaded file.
 * <p>
 * The constructor examines the length before the reader of Jayway sees the text, because the reader of a long or deeply
 * nested path overflows the stack, and an {@link StackOverflowError} is never a result that a caller can use. The
 * messages of the reader repeat the path, so a refusal of the reader gives a fixed message and no cause.
 * <p>
 * A path in the dialect can name more than 1 place, for example with a wildcard. {@link #isDefinite()} tells if the path
 * names 1 place, and {@link #findsNothingIn} tells if a JSON value has nothing at that place.
 * <p>
 * An OpenCelium user can choose many paths with 1 hash code. A {@link java.util.HashMap} still finds a path in a short
 * time, but only because the paths have an order. A map of {@link java.util.Map#copyOf} does not use the order.
 *
 * @param source   the part of the response that the path reads
 * @param jsonPath the JSONPath after the prefix, from its {@code $}
 */
public record InvokerPath(PathSource source, String jsonPath) implements Comparable<InvokerPath> {

	/** The largest number of characters of a path, with the prefix of its source. */
	private static final int MAX_LENGTH = 500;

	private static final String ROOT = "$";

	private static final String REGEX_MATCH = "=~";

	private static final String OPENING_BRACKET = "[";

	private static final String TOO_LONG = "A path has " + MAX_LENGTH + " characters or less.";

	private static final String NO_SOURCE = "A path starts with body. or header.";

	private static final String NO_ROOT = "The JSONPath of a path starts with $.";

	private static final String REGEX_NOT_ALLOWED = "A path has no filter =~ and no text =~.";

	private static final String TRAILING_WHITE_SPACE = "A path does not end with a white space character.";

	private static final String TRAILING_BRACKET = "A path does not end with [.";

	private static final String NOT_A_JSON_PATH = "The path is not a JSONPath of the Jayway dialect.";

	/**
	 * The start of each function of Jayway, but not {@code length()} without arguments. In each path that the reader of
	 * Jayway accepts, 1 of these 4 characters is before the name of a function: {@code . ] ) *}. The exception is a
	 * function in an argument of another function, which quotes can hide. The pattern then finds the other function, so
	 * it must refuse each function that has an argument, also {@code length($.a)}.
	 * <p>
	 * The pattern reads the text and not the filter, because the reader keeps the filter to itself, and because it has
	 * more than 1 way to read quotes: a quote after a name is a part of the name, and it can hide the arguments of a
	 * function. So the pattern finds a function also in a quoted text, for example in {@code 'a.sum(x)'}, but not in
	 * {@code 'sum(x)'}.
	 */
	private static final Pattern OTHER_FUNCTION_THAN_LENGTH = Pattern
		.compile("(?<=[.\\])*])(?!length\\(\\))(?:" + String.join("|", PathFunctionFactory.FUNCTIONS.keySet()) + ")\\(");

	/**
	 * A {@code $} at the start of a value in a filter, which is the root of the document. The {@code $} of a name comes after
	 * a point, a quote or another character of the name. The pattern reads the text, because the reader of Jayway keeps the
	 * filter to itself. So it can find a {@code $} in a quoted text too, for example in {@code 'a $'}, but it misses no root.
	 */
	private static final Pattern ROOT_IN_A_FILTER = Pattern.compile("(?<=[^\\p{L}\\p{N}_.'\"])\\$");

	/** Each filter has this character. */
	private static final String FILTER = "?";

	/**
	 * The evaluation gives the places that a path finds, and not their values, so a JSON {@code null} at a place is not
	 * the same as no place. It gives an empty list for no place. Without this option it throws an exception, whose
	 * message can hold the full value.
	 */
	private static final Configuration PLACES = Configuration.builder()
		.options(Option.AS_PATH_LIST, Option.SUPPRESS_EXCEPTIONS)
		.build();

	/**
	 * @throws NullPointerException     when a component is {@code null}
	 * @throws IllegalArgumentException when the path is outside the dialect; the message holds no part of the path
	 */
	public InvokerPath {
		Objects.requireNonNull(source, "source");
		Objects.requireNonNull(jsonPath, "jsonPath");
		// A character outside the Basic Multilingual Plane is 1 character, as in the other limits of the format.
		if (jsonPath.codePointCount(0, jsonPath.length()) > MAX_LENGTH - source.prefix().length()) {
			throw refusal(TOO_LONG);
		}
		if (!jsonPath.startsWith(ROOT)) {
			throw refusal(NO_ROOT);
		}
		if (jsonPath.contains(REGEX_MATCH)) {
			throw refusal(REGEX_NOT_ALLOWED);
		}
		// The reader of Jayway ignores trailing spaces, so a path with one reads as another text than it has.
		if (Character.isWhitespace(jsonPath.charAt(jsonPath.length() - 1))) {
			throw refusal(TRAILING_WHITE_SPACE);
		}
		// The reader of Jayway takes a last [ after a name for the end of the path, and it reads the name only.
		if (jsonPath.endsWith(OPENING_BRACKET)) {
			throw refusal(TRAILING_BRACKET);
		}
		try {
			JsonPath.compile(jsonPath);
		}
		catch (JsonPathException unreadable) {
			// The exception is not the cause: its message holds the text of the path.
			throw refusal(NOT_A_JSON_PATH);
		}
	}

	/**
	 * @param text the text of a path, for example {@code body.$.items[0].id}
	 * @return the path
	 * @throws IllegalArgumentException when the text is outside the dialect; the message holds no part of the text
	 */
	public static InvokerPath parse(String text) {
		Objects.requireNonNull(text, "text");
		for (PathSource source : PathSource.values()) {
			if (text.startsWith(source.prefix())) {
				return new InvokerPath(source, text.substring(source.prefix().length()));
			}
		}
		throw refusal(NO_SOURCE);
	}

	/**
	 * @return the text of the path as the invoker gives it: the prefix of its source and the JSONPath, for example
	 *         {@code body.$.items[0].id}
	 */
	public String text() {
		return source.prefix() + jsonPath;
	}

	/**
	 * Tells if the path names 1 place in a response. The answer is the answer of this class and not the answer of
	 * Jayway JsonPath, which calls a path with a function, and a path that ends with a list of names, definite. Each
	 * step after the root is 1 name or 1 index, and a step of another kind makes the path indefinite: a wildcard, a deep
	 * scan, a filter, a slice, a list of names or of indexes, and a function. A name in quotes is 1 name, whatever
	 * characters it has, because the answer reads the steps that the reader of Jayway made and never the text.
	 *
	 * @return {@code true} when the path has no wildcard, no deep scan, no filter, no slice, no list of names or
	 *         indexes and no function; else {@code false}
	 */
	public boolean isDefinite() {
		return steps().stream().allMatch(InvokerPath::namesOnePlace);
	}

	/**
	 * Counts the steps from the root that name 1 place together, as {@link #isDefinite()} reads a step. The other steps find
	 * the same values when they start at that place. A filter that reads the root, for example
	 * {@code $.items[?(@.id == $.wanted)]}, needs the full document, so a path with such a filter has no place to start at.
	 *
	 * @return the number of steps before the first step that can name more than 1 place; 0 when a filter reads the root
	 */
	public int definiteSteps() {
		List<PathToken> steps = steps();
		if (steps.stream().anyMatch(PredicatePathToken.class::isInstance) && ROOT_IN_A_FILTER.matcher(jsonPath).find()) {
			return 0;
		}
		return (int) steps.stream().takeWhile(InvokerPath::namesOnePlace).count();
	}

	/** Compares the sources, and then the JSONPaths. The result is 0 only for equal paths. */
	@Override
	public int compareTo(InvokerPath other) {
		int bySource = source.compareTo(other.source);
		return bySource != 0 ? bySource : jsonPath.compareTo(other.jsonPath);
	}

	/** @return {@code true} when the path is only the root, so that it gives the full document */
	boolean namesTheFullDocument() {
		return ROOT.equals(jsonPath);
	}

	/**
	 * Tells if the path has a function that no reference of a workflow can have, and that a run does not call: each
	 * function as a step, for example {@code $.items.length()}, and in a filter each function other than
	 * {@code length()} without arguments. Such a function in a filter can join or copy the values of the body many times
	 * in 1 step, which no limit of the evaluation can stop.
	 *
	 * @return {@code true} when a step of the path is a function, or when a filter has another function than
	 *         {@code length()}, also when a quoted text of a path with a filter looks like it, for example
	 *         {@code 'a.sum(x)'}
	 */
	public boolean hasFunctionThatARunRefuses() {
		return jsonPath.contains(FILTER) && OTHER_FUNCTION_THAN_LENGTH.matcher(jsonPath).find()
				|| steps().stream().anyMatch(FunctionPathToken.class::isInstance);
	}

	/**
	 * Tells if the path finds nothing in a JSON value, for example in the value of a global variable. A JSON
	 * {@code null} at the place of the path is a value. Only a path that names 1 place can find nothing: the result of
	 * each other path is a value too, for example an empty list. A path that names 1 place goes through no other part of
	 * the JSON value, so the evaluation needs no time limit and no memory limit.
	 *
	 * @param json the JSON value: a {@link java.util.Map} for an object, a {@link List} for an array, a text, a number, a
	 *             boolean, or {@code null} for a JSON {@code null}
	 * @return {@code true} when the path names 1 place and the JSON value has no such place; {@code false} when the path
	 *         finds a value, and for each path that is not definite, as {@link #isDefinite()} says
	 */
	public boolean findsNothingIn(Object json) {
		if (!isDefinite()) {
			return false;
		}
		if (json == null) {
			// Jayway evaluates no null. A null has no place in it, so only the path of the full value finds it.
			return !namesTheFullDocument();
		}
		List<?> places = JsonPath.compile(jsonPath).read(json, PLACES);
		return places.isEmpty();
	}

	/** @return each step after the root, as the reader of Jayway made it */
	private List<PathToken> steps() {
		// The constructor has accepted this text with the same reader, so the reader gives a path again.
		CompiledPath compiled = (CompiledPath) PathCompiler.compile(jsonPath);
		List<PathToken> steps = new ArrayList<>();
		for (PathToken step = compiled.getRoot().getNext(); step != null; step = step.getNext()) {
			steps.add(step);
		}
		return steps;
	}

	/** @return {@code true} when the step is 1 name or 1 index; a step of an unknown kind names more than 1 place */
	private static boolean namesOnePlace(PathToken step) {
		return switch (step) {
			case PropertyPathToken names -> names.singlePropertyCase();
			case ArrayIndexToken indexes -> indexes.isTokenDefinite();
			default -> false;
		};
	}

	private static IllegalArgumentException refusal(String message) {
		return new IllegalArgumentException(message);
	}

	/** Only the source: a path can hold a credential, for example in a filter. {@link #text()} gives the full path. */
	@Override
	public String toString() {
		return "InvokerPath[source=" + source + "]";
	}

}
