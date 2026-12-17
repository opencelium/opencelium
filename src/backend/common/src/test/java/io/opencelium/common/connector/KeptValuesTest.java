package io.opencelium.common.connector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The kept values of an application without an implementation give no value and keep none: the send runs at once with
 * no valid value, its result goes back to the caller, and a value that the send gives to be kept is dropped.
 */
class KeptValuesTest {

	@Test
	void noneRunsTheSendWithNoValueAndGivesItsResultWhenTheSendHasAResult() {
		List<Map<String, String>> seen = new ArrayList<>();

		String result = KeptValues.none().use(Set.of("accessToken"), (kept, keep) -> {
			seen.add(kept);
			return "sent";
		});

		assertEquals("sent", result);
		assertEquals(List.of(Map.of()), seen, "the valid values that the send got");
	}

	@Test
	void noneTakesTheValueWithoutAnErrorWhenTheSendGivesAValueToBeKept() {
		Integer result = KeptValues.none().use(Set.of("accessToken"), (kept, keep) -> {
			keep.value("accessToken", "Token-1", 3600);
			return 1;
		});

		assertEquals(1, result);
	}

	@Test
	void noneDropsAndEndsWithoutAnErrorWhenTheSendDropsItsValues() {
		KeptValues none = KeptValues.none();

		Integer result = none.use(Set.of("accessToken"), (kept, keep) -> {
			keep.value("accessToken", "Token-1", 3600);
			keep.drop();
			return 1;
		});
		none.end();

		assertEquals(1, result);
	}

}
