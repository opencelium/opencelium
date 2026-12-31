package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
 * Comparable, because an OpenCelium user can choose many paths with 1 hash code: a {@link java.util.HashMap} still
 * finds a path fast then, and a map of {@link java.util.Map#copyOf} does not.
 */
public record InvokerPath(PathSource source, String jsonPath) implements Comparable<InvokerPath> {

	/** The reader of Jayway can overflow the stack with a longer path, so the constructor examines the length first. */
	private static final int MAX_LENGTH = 500;

	private static final String ROOT = "$";

	/** Refused, also in a quoted text: it runs a regular expression of an OpenCelium user without a time limit. */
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
	 * Reads the text, because Jayway keeps the filter to itself. It must also refuse {@code length($.a)}, because the
	 * quotes in an argument can hide another function. It can refuse a quoted text such as {@code 'a.sum(x)'}, but it
	 * misses no function.
	 */
	private static final Pattern OTHER_FUNCTION_THAN_LENGTH = Pattern
		.compile("(?<=[.\\])*])(?!length\\(\\))(?:" + String.join("|", PathFunctionFactory.FUNCTIONS.keySet()) + ")\\(");

	/** Reads the text for the same reason. It can find a {@code $} in a quoted text too, but it misses no root. */
	private static final Pattern ROOT_IN_A_FILTER = Pattern.compile("(?<=[^\\p{L}\\p{N}_.'\"])\\$");

	private static final String FILTER = "?";

	/**
	 * Gives places and not values, because a JSON {@code null} at a place is not the same as no place. Without
	 * {@code SUPPRESS_EXCEPTIONS}, the message of an exception can hold the full value.
	 */
	private static final Configuration PLACES = Configuration.builder()
		.options(Option.AS_PATH_LIST, Option.SUPPRESS_EXCEPTIONS)
		.build();

	public InvokerPath {
		Objects.requireNonNull(source, "source");
		Objects.requireNonNull(jsonPath, "jsonPath");
		if (jsonPath.codePointCount(0, jsonPath.length()) > MAX_LENGTH - source.prefix().length()) {
			throw refusal(TOO_LONG);
		}
		if (!jsonPath.startsWith(ROOT)) {
			throw refusal(NO_ROOT);
		}
		if (jsonPath.contains(REGEX_MATCH)) {
			throw refusal(REGEX_NOT_ALLOWED);
		}
		// Jayway ignores a space at the end, so 2 different texts would be 1 path.
		if (Character.isWhitespace(jsonPath.charAt(jsonPath.length() - 1))) {
			throw refusal(TRAILING_WHITE_SPACE);
		}
		// Jayway takes a last [ after a name for the end of the path, and it reads the name only.
		if (jsonPath.endsWith(OPENING_BRACKET)) {
			throw refusal(TRAILING_BRACKET);
		}
		try {
			JsonPath.compile(jsonPath);
		}
		catch (JsonPathException unreadable) {
			// No cause: the message of Jayway repeats the path, which can hold a credential.
			throw refusal(NOT_A_JSON_PATH);
		}
	}

	public static InvokerPath parse(String text) {
		Objects.requireNonNull(text, "text");
		for (PathSource source : PathSource.values()) {
			if (text.startsWith(source.prefix())) {
				return new InvokerPath(source, text.substring(source.prefix().length()));
			}
		}
		throw refusal(NO_SOURCE);
	}

	public String text() {
		return source.prefix() + jsonPath;
	}

	/** Jayway also calls a path with a function, and a path that ends with a list of names, definite. */
	public boolean isDefinite() {
		return steps().stream().allMatch(InvokerPath::namesOnePlace);
	}

	/** Only for a path that is 1 name, for example {@code count} for {@code $.count}. */
	public Optional<String> onlyName() {
		List<PathToken> steps = steps();
		return steps.size() == 1 && steps.getFirst() instanceof PropertyPathToken names && names.singlePropertyCase()
				? Optional.of(names.getProperties().getFirst()) : Optional.empty();
	}

	public int definiteSteps() {
		List<PathToken> steps = steps();
		// Such a filter needs the full document, so the other steps cannot start at another place.
		if (steps.stream().anyMatch(PredicatePathToken.class::isInstance) && ROOT_IN_A_FILTER.matcher(jsonPath).find()) {
			return 0;
		}
		return (int) steps.stream().takeWhile(InvokerPath::namesOnePlace).count();
	}

	/** Only for a definite path. */
	List<BodyPlace.Step> stepsToThePlace() {
		return steps().stream().map(InvokerPath::stepToThePlace).toList();
	}

	private static BodyPlace.Step stepToThePlace(PathToken step) {
		return switch (step) {
			case PropertyPathToken names -> new BodyPlace.Step.Member(names.getProperties().getFirst());
			case ArrayIndexToken index -> {
				// The token gives its index only in this form: [1].
				String fragment = index.getPathFragment();
				yield new BodyPlace.Step.Element(Integer.parseInt(fragment.substring(1, fragment.length() - 1)));
			}
			default -> throw new IllegalStateException("Only a definite path gives the steps to 1 place.");
		};
	}

	@Override
	public int compareTo(InvokerPath other) {
		int bySource = source.compareTo(other.source);
		return bySource != 0 ? bySource : jsonPath.compareTo(other.jsonPath);
	}

	boolean namesTheFullDocument() {
		return ROOT.equals(jsonPath);
	}

	/**
	 * A function as a step gives another value than the path names for some values. In a filter, a function other than
	 * {@code length()} can copy the values of the body many times in 1 step, which no limit can stop.
	 */
	public boolean hasFunctionThatARunRefuses() {
		return jsonPath.contains(FILTER) && OTHER_FUNCTION_THAN_LENGTH.matcher(jsonPath).find()
				|| steps().stream().anyMatch(FunctionPathToken.class::isInstance);
	}

	public boolean findsNothingIn(Object json) {
		// The evaluation has no limits, so only for a path to 1 place. Another path always gives a value.
		if (!isDefinite()) {
			return false;
		}
		if (json == null) {
			// Jayway evaluates no null.
			return !namesTheFullDocument();
		}
		List<?> places = JsonPath.compile(jsonPath).read(json, PLACES);
		return places.isEmpty();
	}

	private List<PathToken> steps() {
		CompiledPath compiled = (CompiledPath) PathCompiler.compile(jsonPath);
		List<PathToken> steps = new ArrayList<>();
		for (PathToken step = compiled.getRoot().getNext(); step != null; step = step.getNext()) {
			steps.add(step);
		}
		return steps;
	}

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

	/** Only the source: a path can hold a credential, for example in a filter. */
	@Override
	public String toString() {
		return "InvokerPath[source=" + source + "]";
	}

}
