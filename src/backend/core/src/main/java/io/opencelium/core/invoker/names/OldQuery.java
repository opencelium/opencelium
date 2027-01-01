package io.opencelium.core.invoker.names;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.invoker.model.XmlCharacters;

/// The query of a URL in the files of OpenCelium 5. An old invoker file and an old template file must give the same
/// name for 1 parameter: else a paging writes its value into another parameter.
public final class OldQuery {

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char QUESTION_MARK = '?';

	private static final char AMPERSAND = '&';

	private static final char EQUALS = '=';

	private static final char REPLACEMENT_CHARACTER = '\uFFFD';

	private OldQuery() {
	}

	/// The position of the question mark that starts the query, or -1. A question mark in braces starts none.
	public static int startOf(String url) {
		int i = 0;
		while (i < url.length()) {
			char character = url.charAt(i);
			if (character == QUESTION_MARK) {
				return i;
			}
			int close = character == OPEN ? closingBrace(url, i) : -1;
			i = close < 0 ? i + 1 : close + 1;
		}
		return -1;
	}

	/// The position of the brace that closes the one at `open`, or -1 when another brace opens first.
	public static int closingBrace(String text, int open) {
		for (int i = open + 1; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character == CLOSE) {
				return i;
			}
			if (character == OPEN) {
				return -1;
			}
		}
		return -1;
	}

	/// `query` is the text after the question mark. A name can occur more than 1 time.
	public static List<Pair> pairsOf(String query) {
		return streamOf(query).toList();
	}

	/// The pairs of {@link #pairsOf}, 1 at a time, for a caller that stops at a size limit.
	public static Stream<Pair> streamOf(String query) {
		return Stream.iterate(0, start -> start <= query.length(), start -> endOfPair(query, start) + 1)
			.map(start -> query.substring(start, endOfPair(query, start)))
			.filter(pair -> !pair.isEmpty() && pair.charAt(0) != EQUALS)
			.map(OldQuery::pairOf);
	}

	/// The decoded text, or `null` when it must stay encoded.
	public static @Nullable String decoded(String text) {
		if (text.indexOf('%') < 0) {
			return text;
		}
		String decoded;
		try {
			// A plus sign must stay, but URLDecoder reads it as a space.
			decoded = URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException incorrectSequence) {
			return null;
		}
		// For bytes that are not UTF-8, URLDecoder gives U+FFFD without an error. A character that XML 1.0 cannot
		// hold could not go into an invoker file.
		return decoded.indexOf(REPLACEMENT_CHARACTER) < 0 && XmlCharacters.holdsOnly(decoded) ? decoded : null;
	}

	private static int endOfPair(String query, int start) {
		int end = query.indexOf(AMPERSAND, start);
		return end < 0 ? query.length() : end;
	}

	private static Pair pairOf(String pair) {
		int equals = pair.indexOf(EQUALS);
		String name = equals < 0 ? pair : pair.substring(0, equals);
		String value = equals < 0 ? "" : pair.substring(equals + 1);
		return new Pair(decodedOrOld(name), decodedOrOld(value), value);
	}

	private static String decodedOrOld(String old) {
		String decoded = decoded(old);
		return decoded != null ? decoded : old;
	}

	/// `oldValue` is the value as the URL has it, without a decoding: only it shows if a brace was encoded. The 2 values
	/// are empty for a pair without an equals sign.
	public record Pair(String name, String value, String oldValue) {

		/// Without the texts, which can be a credential.
		@Override
		public String toString() {
			return "Pair[]";
		}

	}

}
