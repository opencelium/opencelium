package io.opencelium.execution.request;

import java.time.Duration;
import java.util.IdentityHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The outcome of a request has a copy of the value of each path. An invoker can have many paths with 1 hash code, and they
 * do not make the copy slow.
 */
class RequestOutcomeTest {

	/** An {@link IdentityHashMap} does not use the hash code of a path, so the test itself makes its map in a short time. */
	@Test
	void constructorEndsInAShortTimeWhenManyPathsHaveOneHashCode() {
		Map<InvokerPath, String> values = new IdentityHashMap<>();
		HashCodes.textsWithOneHashCode(131_072).forEach(name -> values.put(InvokerPath.parse("body.$." + name), "7"));

		RequestOutcome outcome = assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> new RequestOutcome(null, 200, values));

		assertEquals(values.size(), outcome.values().size());
	}

}
