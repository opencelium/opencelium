package io.opencelium.core.connector.store;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The kept values of a connector session are valid when the invoker still has the revision number that it had when core
 * kept them, and until the end of their lifetime. The session decrypts the values of the valid items that the caller
 * names, and no other.
 */
class KeptSessionTest {

	private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

	private static final long INVOKER_REVISION = 4;

	/** The items that the reader was called with, in the order of the calls. */
	private final List<Set<String>> reads = new ArrayList<>();

	private final KeptSession session = new KeptSession(INVOKER_REVISION,
			Map.of("accessToken", NOW.plusSeconds(60), "sessionId", NOW.plusSeconds(3600), "endedToken",
					NOW.minusSeconds(1), "endingNow", NOW),
			items -> {
				reads.add(items);
				return Map.of("accessToken", "Token-1", "sessionId", "Session-1");
			});

	@Test
	void validValuesGivesTheValuesOfTheItemsWhoseLifetimeHasNotEndedWhenTheInvokerHasTheSameRevisionNumber() {
		Map<String, String> values = session.validValues(INVOKER_REVISION,
				Set.of("accessToken", "sessionId", "endedToken", "endingNow", "otherToken"), NOW);

		assertThat(values).containsOnlyKeys("accessToken", "sessionId");
		assertThat(reads).as("the items that the reader decrypts").containsExactly(Set.of("accessToken", "sessionId"));
	}

	@Test
	void validValuesGivesNoValueAndDecryptsNothingWhenTheInvokerHasAnotherRevisionNumber() {
		Map<String, String> values = session.validValues(INVOKER_REVISION + 1, Set.of("accessToken"), NOW);

		assertThat(values).isEmpty();
		assertThat(reads).as("the calls of the reader").isEmpty();
	}

	@Test
	void validValuesGivesNoValueAndDecryptsNothingWhenNoNamedItemIsValid() {
		Map<String, String> values = session.validValues(INVOKER_REVISION, Set.of("endedToken", "endingNow"), NOW);

		assertThat(values).isEmpty();
		assertThat(reads).as("the calls of the reader").isEmpty();
	}

	@Test
	void validValuesGivesNoValueWhenTheConnectorHasNoKeptValue() {
		assertThat(KeptSession.NONE.validValues(INVOKER_REVISION, Set.of("accessToken"), NOW)).isEmpty();
	}

}
