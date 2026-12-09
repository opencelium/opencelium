package io.opencelium.execution.path;

import java.util.Objects;

import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.JsonPathException;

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
 *
 * @param source   the part of the response that the path reads
 * @param jsonPath the JSONPath after the prefix, from its {@code $}
 */
public record InvokerPath(PathSource source, String jsonPath) {

	/** The largest number of characters of a path, with the prefix of its source. */
	private static final int MAX_LENGTH = 500;

	private static final String ROOT = "$";

	private static final String REGEX_MATCH = "=~";

	private static final String TOO_LONG = "A path has " + MAX_LENGTH + " characters or less.";

	private static final String NO_SOURCE = "A path starts with body. or header.";

	private static final String NO_ROOT = "The JSONPath of a path starts with $.";

	private static final String REGEX_NOT_ALLOWED = "A path has no filter =~ and no text =~.";

	private static final String TRAILING_WHITE_SPACE = "A path does not end with a white space character.";

	private static final String NOT_A_JSON_PATH = "The path is not a JSONPath of the Jayway dialect.";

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
	 * @return {@code true} when the path names 1 place: it has no wildcard, no deep scan, no filter, no slice, no list
	 *         of names or indexes and no function; else {@code false}
	 */
	public boolean isDefinite() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	private static IllegalArgumentException refusal(String message) {
		return new IllegalArgumentException(message);
	}

}
