package io.opencelium.execution.authentication;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.authentication.StepAddresses.RefusedStep;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.SharedConnector;

import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The public values in the URLs of all authentication steps of a connector have 1 limit together. The step whose URL goes
 * above it has no address. The steps before it do not have to be steps of the request: the answer for a step is the same
 * for each request.
 * <p>
 * The connector has the steps {@code first} and {@code second}, in this order. The URL of each one has the public item with
 * its name in the path. The step items {@code firstToken} and {@code secondToken} tell which step a request needs.
 */
class StepAddressesTest {

	private static final String SYSTEM = "https://tickets.example.com";

	private static final int LIMIT = Math.toIntExact(RequestLimits.MAX_CHARACTERS);

	private static final Set<String> BOTH = Set.of("firstToken", "secondToken");

	private static final Optional<RefusedStep> SECOND_HAS_NO_ADDRESS = Optional
		.of(new RefusedStep("second", new RunOutcome.NoAddress()));

	@Test
	void firstRefusedGivesNoStepWhenTheValuesOf2StepsTogetherAreAtTheLimit() {
		assertEquals(Optional.empty(), StepAddresses.firstRefused(BOTH, aConnectorWith(1_000_000, LIMIT - 1_000_000)));
	}

	@Test
	void firstRefusedGivesTheSecondStepWhenTheValuesOf2StepsTogetherAre1CharacterAboveTheLimit() {
		SharedConnector connector = aConnectorWith(1_000_000, LIMIT - 999_999);

		assertEquals(SECOND_HAS_NO_ADDRESS, StepAddresses.firstRefused(BOTH, connector), "a request with the 2 steps");
		assertEquals(SECOND_HAS_NO_ADDRESS, StepAddresses.firstRefused(Set.of("secondToken"), connector),
				"a request with only the second step");
		assertEquals(Optional.empty(), StepAddresses.firstRefused(Set.of("firstToken"), connector),
				"a request with only the first step");
	}

	/** The second step has no value of an item, and the URL of the first one is above the limit alone. */
	@Test
	void firstRefusedGivesTheSecondStepWhenOnlyTheStepBeforeItIsAboveTheLimit() {
		assertEquals(SECOND_HAS_NO_ADDRESS,
				StepAddresses.firstRefused(Set.of("secondToken"), aConnectorWith(LIMIT + 1, 0)));
	}

	/** @return the connector whose 2 public items have texts with these numbers of characters */
	private static SharedConnector aConnectorWith(int first, int second) {
		return new SharedConnector(
				List.of(publicItem("first"), publicItem("second"), tokenOf("first"), tokenOf("second")), List
					.of(stepWithItsItem("first"), stepWithItsItem("second")),
				Map.of("first", "a".repeat(first), "second", "a".repeat(second)), Set.of(SYSTEM + ":443"));
	}

	private static Operation stepWithItsItem(String id) {
		return step(id, SYSTEM + "/{" + id + "}");
	}

	private static ConfigItem publicItem(String name) {
		return new ConfigItem(name, "public", null, null, null, null);
	}

	private static ConfigItem tokenOf(String step) {
		return new ConfigItem(step + "Token", "private", null, null, null, "{#" + step + ".body.$.token}");
	}

}
