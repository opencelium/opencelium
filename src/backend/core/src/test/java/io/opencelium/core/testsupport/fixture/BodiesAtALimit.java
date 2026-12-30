package io.opencelium.core.testsupport.fixture;

import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;

import static org.junit.jupiter.params.provider.Arguments.arguments;

/// JSON bodies with the correct number 5 in `$.id`. Another part of the body is at or above a limit that no setting
/// changes.
public final class BodiesAtALimit {

	private BodiesAtALimit() {
	}

	/// The name of the limit, the body at the limit, and the body above it.
	public static Stream<Arguments> ofEachFixedLimit() {
		return Stream.of(arguments("1,000 levels", withLevels(1_000), withLevels(1_001)),
				arguments("1,000 digits", withDigits(1_000), withDigits(1_001)));
	}

	/// The object is the first level.
	private static String withLevels(int levels) {
		return "{\"id\": 5, \"deep\": " + "[".repeat(levels - 1) + "]".repeat(levels - 1) + "}";
	}

	private static String withDigits(int digits) {
		return "{\"id\": 5, \"number\": " + "7".repeat(digits) + "}";
	}

}
