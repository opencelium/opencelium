package io.opencelium.execution.engine.limits;

import java.time.Duration;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;
import io.opencelium.common.tenant.TenantId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class ConnectorCountsTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final String TICKETS = "6f1c2a";

	private static final ConnectorLimits ONLY_1 = new ConnectorLimits(1, null);

	private static final Optional<Duration> ITS_TURN = Optional.of(Duration.ZERO);

	private final AtomicLong now = new AtomicLong();

	@Test
	void ofGivesTheSameCountOnlyWhenTheTenantAndTheConnectorAreTheSame() {
		ConnectorCounts counts = new ConnectorCounts(now::get, InstantSource.system());
		CountedRequest open = sent(counts, ACME, TICKETS);

		assertEquals(Optional.empty(), counts.of(ACME, TICKETS).nextRequest(ONLY_1).takeTheTurn(), "the same connector");
		assertEquals(ITS_TURN, counts.of(GLOBEX, TICKETS).nextRequest(ONLY_1).takeTheTurn(),
				"a connector of another tenant with the same connector key");
		assertEquals(ITS_TURN, counts.of(ACME, "8b20d4").nextRequest(ONLY_1).takeTheTurn(), "another connector");
		open.ended(null);
	}

	@Test
	void removeTheOldCountsKeepsACountWhenItsLastRequestWasLessThan1HourAgo() {
		ConnectorCounts counts = new ConnectorCounts(now::get, InstantSource.system());
		sent(counts, ACME, TICKETS).ended(null);
		pass(Duration.ofMinutes(30));
		sent(counts, ACME, TICKETS).ended(null);
		ConnectorCount count = counts.of(ACME, TICKETS);

		pass(Duration.ofMinutes(59));
		counts.removeTheOldCounts();

		assertSame(count, counts.of(ACME, TICKETS));
	}

	@Test
	void removeTheOldCountsRemovesACountWhenItsLastRequestWasMoreThan1HourAgo() {
		ConnectorCounts counts = new ConnectorCounts(now::get, InstantSource.system());
		sent(counts, ACME, TICKETS).ended(null);
		ConnectorCount count = counts.of(ACME, TICKETS);

		pass(Duration.ofMinutes(61));
		counts.removeTheOldCounts();

		assertNotSame(count, counts.of(ACME, TICKETS));
	}

	/// Else the next requests would not count the open one.
	@Test
	void removeTheOldCountsKeepsTheCountWhenARequestIsOpenForMoreThan1Hour() {
		ConnectorCounts counts = new ConnectorCounts(now::get, InstantSource.system());
		CountedRequest open = sent(counts, ACME, TICKETS);

		pass(Duration.ofMinutes(61));
		counts.removeTheOldCounts();
		CountedRequest next = counts.of(ACME, TICKETS).nextRequest(ONLY_1);

		assertEquals(Optional.empty(), next.takeTheTurn(), "during the open request");
		open.ended(null);
		assertEquals(ITS_TURN, next.takeTheTurn(), "after its end");
	}

	/// Else the start of another run removes the count directly before the request goes out, and a new count does not know
	/// this request.
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "it waits for its turn, 1, PT1H", "it has its turn, 2, PT0S" })
	void removeTheOldCountsKeepsTheCountUntilTheRequestLeavesWhenTheRequestDidNotGoOut(String description,
			int requestsInAnHour, Duration untilItsTurn) {
		ConnectorCounts counts = new ConnectorCounts(now::get, InstantSource.system());
		sent(counts, ACME, TICKETS).ended(null);
		ConnectorCount count = counts.of(ACME, TICKETS);
		CountedRequest second = count.nextRequest(new ConnectorLimits(null, new Pace(requestsInAnHour, 3_600)));
		assertEquals(Optional.of(untilItsTurn), second.takeTheTurn());

		pass(Duration.ofMinutes(61));
		counts.removeTheOldCounts();
		assertSame(count, counts.of(ACME, TICKETS), "before the request leaves");
		second.giveBack();
		pass(Duration.ofMinutes(61));
		counts.removeTheOldCounts();
		assertNotSame(count, counts.of(ACME, TICKETS), "more than 1 hour after it left");
	}

	private void pass(Duration time) {
		now.addAndGet(time.toNanos());
	}

	private static CountedRequest sent(ConnectorCounts counts, TenantId tenant, String connector) {
		CountedRequest request = counts.of(tenant, connector).nextRequest(ONLY_1);
		assertEquals(ITS_TURN, request.takeTheTurn());
		request.wentOut();
		return request;
	}

}
