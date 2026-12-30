package io.opencelium.core.connector.store;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

/**
 * The kept values of a connector session are valid while the invoker has the same revision number and each global
 * variable the same value ID, until the end of their lifetime. The session decrypts only the values of the valid items
 * that the caller names. Many items whose names have 1 hash code do not make this slow.
 */
class KeptSessionTest {

	private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

	private static final long INVOKER_REVISION = 4;

	/** The items that the reader was called with, in the order of the calls. */
	private final List<Set<String>> reads = new ArrayList<>();

	private final KeptSession session = new KeptSession(INVOKER_REVISION, Map.of(),
			Map.of("accessToken", NOW.plusSeconds(60), "sessionId", NOW.plusSeconds(3600), "endedToken",
					NOW.minusSeconds(1), "endingNow", NOW),
			items -> {
				reads.add(items);
				return Map.of("accessToken", "Token-1", "sessionId", "Session-1");
			}, null);

	@Test
	void validValuesGivesTheValuesOfTheItemsWhoseLifetimeHasNotEndedWhenTheInvokerHasTheSameRevisionNumber() {
		Map<String, String> values = session.validValues(INVOKER_REVISION, Map.of(),
				Set.of("accessToken", "sessionId", "endedToken", "endingNow", "otherToken"), NOW);

		assertThat(values).containsOnlyKeys("accessToken", "sessionId");
		assertThat(reads).as("the items that the reader decrypts").containsExactly(Set.of("accessToken", "sessionId"));
	}

	@Test
	void validValuesGivesNoValueAndDecryptsNothingWhenTheInvokerHasAnotherRevisionNumber() {
		Map<String, String> values = session.validValues(INVOKER_REVISION + 1, Map.of(), Set.of("accessToken"), NOW);

		assertThat(values).isEmpty();
		assertThat(reads).as("the calls of the reader").isEmpty();
	}

	@Test
	void validValuesGivesNoValueAndDecryptsNothingWhenNoNamedItemIsValid() {
		Map<String, String> values = session.validValues(INVOKER_REVISION, Map.of(), Set.of("endedToken", "endingNow"),
				NOW);

		assertThat(values).isEmpty();
		assertThat(reads).as("the calls of the reader").isEmpty();
	}

	@Test
	void validValuesGivesNoValueWhenTheConnectorHasNoKeptValue() {
		assertThat(KeptSession.NONE.validValues(INVOKER_REVISION, Map.of(), Set.of("accessToken"), NOW)).isEmpty();
	}

	@Test
	void validValuesGivesTheValuesUntilTheirEndWhenEachGlobalVariableHasTheSameValueId() {
		KeptSession withValueIds = sessionWith(Map.of("deskUrl", "id-1", "deskTeam", "id-2"));

		Map<String, String> values = withValueIds.validValues(INVOKER_REVISION,
				Map.of("deskTeam", "id-2", "deskUrl", "id-1"), Set.of("accessToken", "endedToken"), NOW);

		assertThat(values).isEqualTo(Map.of("accessToken", "Token-1"));
		assertThat(reads).as("the items that the reader decrypts").containsExactly(Set.of("accessToken"));
	}

	@Test
	void validValuesGivesTheValuesWhenTheGlobalVariableStillHasTheEmptyValueId() {
		KeptSession withTheEmptyValueId = sessionWith(Map.of("deskTeam", ""));

		assertThat(withTheEmptyValueId.validValues(INVOKER_REVISION, Map.of("deskTeam", ""), Set.of("accessToken"), NOW))
			.isEqualTo(Map.of("accessToken", "Token-1"));
	}

	@ParameterizedTest
	@MethodSource("statesAfterAChange")
	void validValuesGivesNoValueAndDecryptsNothingWhenTheInvokerOrAGlobalVariableChanged(
			Map<String, String> atTheWrite, long invokerRevision, Map<String, String> valueIds) {
		KeptSession withValueIds = sessionWith(atTheWrite);

		assertThat(withValueIds.validValues(invokerRevision, valueIds, Set.of("accessToken"), NOW)).isEmpty();
		assertThat(reads).as("the calls of the reader").isEmpty();
	}

	static Stream<Arguments> statesAfterAChange() {
		Map<String, String> atTheWrite = Map.of("deskUrl", "id-1", "deskTeam", "id-2");
		return Stream.of(
				argumentSet("a new value of the first global variable", atTheWrite, INVOKER_REVISION,
						Map.of("deskUrl", "id-3", "deskTeam", "id-2")),
				argumentSet("a new value of the second global variable", atTheWrite, INVOKER_REVISION,
						Map.of("deskUrl", "id-1", "deskTeam", "id-3")),
				argumentSet("a new value after a write with the empty value ID", Map.of("deskTeam", ""),
						INVOKER_REVISION, Map.of("deskTeam", "id-1")),
				argumentSet("an older session, which cannot tell the value that it used", Map.of(), INVOKER_REVISION,
						Map.of("deskTeam", "")),
				argumentSet("a change of the invoker", atTheWrite, INVOKER_REVISION + 1, atTheWrite));
	}

	private KeptSession sessionWith(Map<String, String> valueIds) {
		return new KeptSession(INVOKER_REVISION, valueIds,
				Map.of("accessToken", NOW.plusSeconds(60), "endedToken", NOW.minusSeconds(1)), items -> {
					reads.add(items);
					return Map.of("accessToken", "Token-1");
				}, null);
	}

	/** The time includes the copy of the end times in the connector session. */
	@Test
	void validValuesEndsInAShortTimeWhenManyItemsHaveOneHashCode() {
		Map<String, Instant> ends = HashCodes.textsWithOneHashCode(131_072)
			.collect(Collectors.toMap(Function.identity(), name -> NOW.plusSeconds(60)));

		assertTimeoutPreemptively(Duration.ofSeconds(5), () -> new KeptSession(INVOKER_REVISION, Map.of(), ends, items -> {
			reads.add(items);
			return Map.of();
		}, null).validValues(INVOKER_REVISION, Map.of(), ends.keySet(), NOW));

		assertThat(reads).as("the items that the reader decrypts").containsExactly(ends.keySet());
	}

}
