package io.opencelium.core.connector.session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorSessionService;
import io.opencelium.core.connector.store.KeptSession;
import io.opencelium.core.connector.store.KeptValue;
import io.opencelium.core.connector.store.WrittenSession;
import io.opencelium.core.testsupport.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The kept values of 1 test give the valid values of the connector session to the send of the steps, and they keep the
 * values that the send gives to its {@code Keep}, each with the end of its lifetime from the time of the call: the clock
 * of the test moves while the send waits for a response, and the end is the time of the call plus the lifetime. They
 * keep the values in 1 write after the send, and nothing when the send drops its values, when it gives none, and when it
 * throws an exception. A value that the send gives after a drop is dropped too. The end removes the connector session
 * that the last call stored, once, and does nothing when that call stored nothing, when the write stored nothing, and when
 * {@code use} was not called.
 * <p>
 * The connector storage and the connector as the test read it are mocks. The connector storage gives the same connector
 * session to each read of the stored connector session as the read of the connector at the start of the test.
 */
class ConnectorSessionKeepTest {

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	private static final long INVOKER_REVISION = 5;

	private static final Instant START = Instant.parse("2026-12-17T10:00:00Z");

	private final MutableClock clock = new MutableClock(START);

	private final ConnectorSessionService sessions = mock(ConnectorSessionService.class);

	private final ConnectorForTest connector = mock(ConnectorForTest.class);

	private final KeptSession keptSession = mock(KeptSession.class);

	private final KeptValues kept = new ConnectorSessions(sessions, clock).forTest(SENDER, connector, INVOKER_REVISION,
			Map.of());

	{
		given(connector.key()).willReturn("connector-1");
		given(sessions.readSession(any(), any())).willReturn(Optional.of(keptSession));
	}

	@Test
	void useGivesTheValidValuesOfTheConnectorSessionToTheSend() {
		given(keptSession.validValues(INVOKER_REVISION, Map.of(), Set.of("accessToken"), START))
			.willReturn(Map.of("accessToken", "Token-1"));
		List<Map<String, String>> seen = new ArrayList<>();

		String result = kept.use(Set.of("accessToken"), (valid, keep) -> {
			seen.add(valid);
			return "sent";
		});

		assertThat(result).isEqualTo("sent");
		assertThat(seen).containsExactly(Map.of("accessToken", "Token-1"));
		verify(sessions, never()).keep(any(), any(), anyLong(), any(), any());
	}

	@Test
	void useKeepsTheValueWithTheEndOfTheLifetimeFromTheTimeOfTheCallWhenTheClockMovesDuringTheSend() {
		given(sessions.keep(any(), any(), anyLong(), any(), any())).willReturn(Optional.empty());

		kept.use(Set.of("accessToken"), (valid, keep) -> {
			clock.advance(Duration.ofSeconds(5));
			keep.value("accessToken", "Token-1", 3600);
			return "sent";
		});

		ArgumentCaptor<Map<String, KeptValue>> given = valuesGiven();
		verify(sessions).keep(eq(SENDER), eq(connector), eq(INVOKER_REVISION), eq(Map.of()), given.capture());
		assertThat(given.getValue()).containsOnlyKeys("accessToken");
		assertThat(given.getValue().get("accessToken").end()).isEqualTo(START.plusSeconds(5 + 3600));
		assertThat(given.getValue().get("accessToken").value()).isEqualTo("Token-1");
	}

	@Test
	void useKeepsNothingWhenTheSendDropsItsValues() {
		kept.use(Set.of("accessToken"), (valid, keep) -> {
			keep.value("accessToken", "Token-1", 3600);
			keep.drop();
			keep.value("sessionId", "Session-1", 3600);
			return "sent";
		});

		verify(sessions, never()).keep(any(), any(), anyLong(), any(), any());
	}

	@Test
	void useKeepsNothingWhenTheSendGivesNoValue() {
		kept.use(Set.of("accessToken"), (valid, keep) -> "sent");

		verify(sessions, never()).keep(any(), any(), anyLong(), any(), any());
	}

	@Test
	void useKeepsNothingAndThrowsTheExceptionWhenTheSendThrows() {
		assertThatThrownBy(() -> kept.use(Set.of("accessToken"), (valid, keep) -> {
			keep.value("accessToken", "Token-1", 3600);
			throw new IllegalStateException("The send failed.");
		})).isExactlyInstanceOf(IllegalStateException.class);

		verify(sessions, never()).keep(any(), any(), anyLong(), any(), any());
	}

	@Test
	void endEndsTheConnectorSessionThatTheLastUseStoredAndNoOtherTimeWhenItIsCalledTwice() {
		WrittenSession written = mock(WrittenSession.class);
		given(sessions.keep(any(), any(), anyLong(), any(), any())).willReturn(Optional.of(written));
		kept.use(Set.of("accessToken"), (valid, keep) -> {
			keep.value("accessToken", "Token-1", 3600);
			return "sent";
		});

		kept.end();
		kept.end();

		verify(sessions).end(SENDER, "connector-1", written);
	}

	@Test
	void endDoesNothingWhenTheWriteStoredNothing() {
		given(sessions.keep(any(), any(), anyLong(), any(), any())).willReturn(Optional.empty());
		kept.use(Set.of("accessToken"), (valid, keep) -> {
			keep.value("accessToken", "Token-1", 3600);
			return "sent";
		});

		kept.end();

		verify(sessions, never()).end(any(), any(), any());
	}

	@Test
	void endDoesNothingWhenTheLastUseGaveNoValueAndWhenUseWasNotCalled() {
		kept.end();
		kept.use(Set.of("accessToken"), (valid, keep) -> "sent");
		kept.end();

		verify(sessions, never()).end(any(), any(), any());
	}

	@Test
	void endDoesNothingWhenTheSecondUseStoredNothingAfterTheFirstUseStoredASession() {
		WrittenSession written = mock(WrittenSession.class);
		given(sessions.keep(any(), any(), anyLong(), any(), any())).willReturn(Optional.of(written));
		kept.use(Set.of("accessToken"), (valid, keep) -> {
			keep.value("accessToken", "Token-1", 3600);
			return "first";
		});
		kept.use(Set.of("accessToken"), (valid, keep) -> "second");

		kept.end();

		verify(sessions, never()).end(any(), any(), any());
	}

	@SuppressWarnings("unchecked")
	private static ArgumentCaptor<Map<String, KeptValue>> valuesGiven() {
		return ArgumentCaptor.forClass(Map.class);
	}

}
