package io.opencelium.common.connector;

import java.util.function.IntConsumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.ConnectorLimits.Pace;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ConnectorLimitsTest {

	@ParameterizedTest(name = "{0}: {2} is correct, {3} is not")
	@MethodSource("numbersAtALimit")
	void constructorThrowsOnlyForTheNumberOutsideTheLimitWhen2NumbersAreAtALimit(String field, IntConsumer make,
			int correct, int incorrect) {
		assertDoesNotThrow(() -> make.accept(correct));
		assertThrowsExactly(IllegalArgumentException.class, () -> make.accept(incorrect));
	}

	static Stream<Arguments> numbersAtALimit() {
		IntConsumer parallelRequests = number -> new ConnectorLimits(number, null);
		IntConsumer requests = number -> new Pace(number, 60);
		IntConsumer seconds = number -> new Pace(60, number);
		return Stream.of(arguments("maxParallelRequests", parallelRequests, 1, 0),
				arguments("maxParallelRequests", parallelRequests, 100, 101),
				arguments("pace.requests", requests, 1, 0), arguments("pace.requests", requests, 10_000, 10_001),
				arguments("pace.seconds", seconds, 1, 0), arguments("pace.seconds", seconds, 3_600, 3_601));
	}

	@Test
	void constructorThrowsWhenTheLimitsHaveNoField() {
		assertThrowsExactly(IllegalArgumentException.class, () -> new ConnectorLimits(null, null));
	}

}
