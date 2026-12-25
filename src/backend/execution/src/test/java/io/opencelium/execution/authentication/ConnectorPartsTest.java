package io.opencelium.execution.authentication;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.opencelium.execution.testsupport.fixture.HashCodes;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The parts of a connector are a copy of its public values and of its accepted addresses. An OpenCelium user chooses the
 * names of the items and the addresses, and many of them with 1 hash code do not make the copy slow.
 */
class ConnectorPartsTest {

	@Test
	void constructorEndsInAShortTimeWhenManyNamesOfPublicItemsHaveOneHashCode() {
		Map<String, String> publicValues = HashCodes.textsWithOneHashCode(131_072)
			.collect(Collectors.toMap(Function.identity(), name -> "blue"));

		ConnectorParts parts = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> partsWith(publicValues, Set.of()));

		assertEquals(publicValues, parts.publicValues());
	}

	@Test
	void constructorEndsInAShortTimeWhenManyAcceptedAddressesHaveOneHashCode() {
		Set<String> addresses = HashCodes.textsWithOneHashCode(131_072)
			.map(host -> "https://" + host + ".example.com:443")
			.collect(Collectors.toSet());

		ConnectorParts parts = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> partsWith(Map.of(), addresses));

		assertEquals(addresses, parts.acceptedAddresses());
	}

	private static ConnectorParts partsWith(Map<String, String> publicValues, Set<String> acceptedAddresses) {
		return new ConnectorParts(publicValues, acceptedAddresses, Map::of, NodeConnectorFixture.LIMITS, Optional::empty);
	}

}
