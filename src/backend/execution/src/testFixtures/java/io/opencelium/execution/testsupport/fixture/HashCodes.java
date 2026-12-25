package io.opencelium.execution.testsupport.fixture;

import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Different texts with 1 hash code, for a test of a time. An HTTP client can choose such names, and a hash table with
 * them can become slow.
 */
public final class HashCodes {

	/** The number of pairs of characters in a text. Each pair is 1 of 2, so there are 131,072 texts. */
	private static final int PAIRS = 17;

	private HashCodes() {
	}

	/**
	 * Different texts of 34 letters with 1 hash code: {@code Aa} and {@code BB} have the same one, so each sequence of
	 * them has it too.
	 * @param count the number of texts, at most 131,072
	 */
	public static Stream<String> textsWithOneHashCode(int count) {
		return textsOf(count, "Aa", "BB");
	}

	/**
	 * The same for a host, which has no upper case: {@code an} and {@code c0} have the same hash code.
	 * @param count the number of host names without a point, at most 131,072
	 */
	public static Stream<String> hostsWithOneHashCode(int count) {
		return textsOf(count, "an", "c0");
	}

	private static Stream<String> textsOf(int count, String pair, String otherPair) {
		return IntStream.range(0, count)
			.mapToObj(number -> IntStream.range(0, PAIRS)
				.mapToObj(bit -> (number >> bit & 1) == 0 ? pair : otherPair)
				.collect(Collectors.joining()));
	}

}
