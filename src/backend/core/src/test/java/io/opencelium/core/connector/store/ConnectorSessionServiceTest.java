package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.store.ConnectorDocument.StoredKept;
import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;
import io.opencelium.core.connector.values.StoredValues;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The write of the connector session keeps the new values as secrets of the tenant, then replaces the connector session
 * in 1 conditional update, and then deletes the secrets that the connector session no longer names. The update names the
 * connector session that the write read, or none, as the document of its stored form, so that a write that another
 * write overtook matches nothing: the new secrets are deleted then, and no old secret, because a newer connector
 * session can name it. The connector session keeps the values that are valid and that the write does not replace, and a
 * connector session of another revision number of the invoker goes as a whole. A write for a connector that has another
 * revision number than the test read, and for a connector that is gone, writes nothing. The end removes the connector
 * session that a write stored only while it is the stored one, and then deletes its secrets.
 * <p>
 * The repository is a mock, and the secret storage records each write. The connector has the revision number
 * {@value #REVISION} and the invoker the revision number {@value #INVOKER_REVISION}; the time of the clock is
 * {@code 2026-12-17T10:00:00Z}.
 */
class ConnectorSessionServiceTest {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TENANT, "session-1", Set.of());

	private static final String KEY = "connector-1";

	private static final long REVISION = 3;

	private static final long INVOKER_REVISION = 5;

	private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

	private static final String UPDATE = "update";

	private final ConnectorRepository connectors = mock(ConnectorRepository.class);

	private final RecordingSecrets secrets = new RecordingSecrets();

	private final ConnectorSessionService service = new ConnectorSessionService(connectors, secrets,
			Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void keepWritesTheNewSecretThenUpdatesWithNoExpectedSessionWhenTheConnectorHasNoConnectorSession() {
		aStoredConnector(null);
		updatesMatch(true);
		Instant end = NOW.plusSeconds(3600);

		Optional<WrittenSession> written = service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-1", end)));

		StoredSession expected = new StoredSession(INVOKER_REVISION, List.of(new StoredKept("accessToken", "secret-1", end)));
		assertThat(written).hasValueSatisfying(session -> assertThat(session.session()).isEqualTo(expected));
		verify(connectors).updateSession(SENDER.userId(), KEY, REVISION, null, expected.toDocument());
		assertThat(secrets.writes).as("the writes in their order").containsExactly("store:secret-1", UPDATE);
		assertThat(secrets.kept).as("the secrets that the storage keeps").containsEntry("secret-1", "Token-1");
	}

	/**
	 * The stored connector session has {@code accessToken}, {@code sessionId} and {@code endedToken}, whose lifetime
	 * ended. The write replaces {@code accessToken}: the new connector session has {@code sessionId} as it was and the new
	 * {@code accessToken}, and the update expects the stored connector session as it was read.
	 */
	@Test
	void keepKeepsTheValidValuesThatItDoesNotReplaceAndDeletesTheReplacedAndTheEndedSecretsAfterTheUpdate() {
		Instant sessionEnd = NOW.plusSeconds(7200);
		StoredSession stored = new StoredSession(INVOKER_REVISION,
				List.of(new StoredKept("accessToken", "old-token", NOW.plusSeconds(10)),
						new StoredKept("sessionId", "old-session", sessionEnd),
						new StoredKept("endedToken", "old-ended", NOW.minusSeconds(1))));
		aStoredConnector(stored);
		updatesMatch(true);
		Instant end = NOW.plusSeconds(3600);

		Optional<WrittenSession> written = service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-2", end)));

		StoredSession expectedAfter = new StoredSession(INVOKER_REVISION, List.of(
				new StoredKept("sessionId", "old-session", sessionEnd), new StoredKept("accessToken", "secret-1", end)));
		assertThat(written).hasValueSatisfying(session -> assertThat(session.session()).isEqualTo(expectedAfter));
		verify(connectors).updateSession(SENDER.userId(), KEY, REVISION, stored.toDocument(), expectedAfter.toDocument());
		assertThat(secrets.writes).as("the writes in their order")
			.containsExactly("store:secret-1", UPDATE, "delete:old-token", "delete:old-ended");
	}

	@Test
	void keepReplacesAConnectorSessionOfAnotherInvokerRevisionAsAWholeAndDeletesItsSecrets() {
		StoredSession stored = new StoredSession(INVOKER_REVISION - 1,
				List.of(new StoredKept("sessionId", "old-session", NOW.plusSeconds(7200))));
		aStoredConnector(stored);
		updatesMatch(true);
		Instant end = NOW.plusSeconds(60);

		Optional<WrittenSession> written = service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-1", end)));

		StoredSession expectedAfter = new StoredSession(INVOKER_REVISION, List.of(new StoredKept("accessToken", "secret-1", end)));
		assertThat(written).hasValueSatisfying(session -> assertThat(session.session()).isEqualTo(expectedAfter));
		verify(connectors).updateSession(SENDER.userId(), KEY, REVISION, stored.toDocument(), expectedAfter.toDocument());
		assertThat(secrets.writes).containsExactly("store:secret-1", UPDATE, "delete:old-session");
	}

	/** Another write of the connector session came first: the stored session is not the one that this write read. */
	@Test
	void keepDeletesOnlyItsNewSecretsAndGivesNothingWhenTheUpdateMatchesNothing() {
		aStoredConnector(new StoredSession(INVOKER_REVISION,
				List.of(new StoredKept("accessToken", "old-token", NOW.plusSeconds(10)))));
		updatesMatch(false);

		Optional<WrittenSession> written = service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-2", NOW.plusSeconds(3600))));

		assertThat(written).isEmpty();
		assertThat(secrets.writes).as("the writes in their order")
			.containsExactly("store:secret-1", UPDATE, "delete:secret-1");
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEmpty();
	}

	@Test
	void keepWritesNoSecretAndNoUpdateWhenTheConnectorHasAnotherRevisionNumberThanTheTestRead() {
		given(connectors.findWithAccessByKey(SENDER.userId(), KEY))
			.willReturn(Optional.of(document(null, REVISION + 1)));

		Optional<WrittenSession> written = service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-1", NOW.plusSeconds(60))));

		assertThat(written).isEmpty();
		assertThat(secrets.writes).isEmpty();
		verify(connectors, never()).updateSession(any(), any(), anyLong(), any(), any());
	}

	@Test
	void keepWritesNothingWhenNoConnectorIsFound() {
		given(connectors.findWithAccessByKey(SENDER.userId(), KEY)).willReturn(Optional.empty());

		Optional<WrittenSession> written = service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-1", NOW.plusSeconds(60))));

		assertThat(written).isEmpty();
		assertThat(secrets.writes).isEmpty();
	}

	@Test
	void keepDeletesItsNewSecretsAndThrowsWhenTheUpdateFails() {
		aStoredConnector(null);
		willThrow(new IllegalStateException("the database is down")).given(connectors)
			.updateSession(any(), any(), anyLong(), any(), any());

		assertThatThrownBy(() -> service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-1", NOW.plusSeconds(60)))))
			.isExactlyInstanceOf(IllegalStateException.class);

		assertThat(secrets.kept).as("the secrets that the storage keeps").isEmpty();
	}

	@Test
	void keepZeroesTheBytesOfEachValueAfterItsWrite() {
		aStoredConnector(null);
		updatesMatch(true);

		service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-1", NOW.plusSeconds(60))));

		assertThat(secrets.plaintexts).as("the bytes that the service gave to the secret storage")
			.hasSize(1)
			.allSatisfy(bytes -> assertThat(bytes).isNotEmpty().containsOnly((byte) 0));
	}

	@Test
	void keepStaysCompleteWhenTheDeleteOfAnOldSecretFails() {
		aStoredConnector(new StoredSession(INVOKER_REVISION,
				List.of(new StoredKept("accessToken", "old-token", NOW.plusSeconds(10)))));
		updatesMatch(true);
		secrets.failingDelete = "old-token";

		Optional<WrittenSession> written = service.keep(SENDER, tested(), INVOKER_REVISION,
				Map.of("accessToken", new KeptValue("Token-2", NOW.plusSeconds(3600))));

		assertThat(written).as("the write is complete").isPresent();
		assertThat(secrets.kept).as("the secrets that the storage keeps").containsKeys("secret-1");
	}

	@Test
	void endRemovesTheStoredSessionOfTheWriteAndDeletesItsSecretsWhenItIsStillTheStoredOne() {
		StoredSession session = new StoredSession(INVOKER_REVISION, List.of(
				new StoredKept("sessionId", "kept-session", NOW.plusSeconds(7200)),
				new StoredKept("accessToken", "kept-token", NOW.plusSeconds(60))));
		given(connectors.unsetSession(SENDER.userId(), KEY, session.toDocument())).willReturn(true);

		boolean ended = service.end(SENDER, KEY, new WrittenSession(session));

		assertThat(ended).isTrue();
		assertThat(secrets.writes).containsExactly("delete:kept-session", "delete:kept-token");
	}

	@Test
	void endDeletesNoSecretWhenTheStoredSessionIsAnotherOne() {
		StoredSession session = new StoredSession(INVOKER_REVISION,
				List.of(new StoredKept("accessToken", "kept-token", NOW.plusSeconds(60))));
		given(connectors.unsetSession(eq(SENDER.userId()), eq(KEY), any(Document.class))).willReturn(false);

		boolean ended = service.end(SENDER, KEY, new WrittenSession(session));

		assertThat(ended).isFalse();
		assertThat(secrets.writes).isEmpty();
	}

	private ConnectorForTest tested() {
		return new ConnectorForTest(KEY, "invoker-1", 30, true, new StoredValues(Map.of(), Set.of()), Set.of(), REVISION,
				Map::of, ConnectorProxy.INHERIT, () -> null, KeptSession.NONE);
	}

	/** The stored connector that the write reads again, with the revision number that the test read. */
	private void aStoredConnector(StoredSession session) {
		given(connectors.findWithAccessByKey(SENDER.userId(), KEY)).willReturn(Optional.of(document(session, REVISION)));
	}

	private static ConnectorDocument document(StoredSession session, long revision) {
		return new ConnectorDocument(KEY, TENANT.value(), SENDER.userId(), "Desk Prod", "desk prod", null, "invoker-1", 30,
				true, null, List.of(), List.of(), null, session, List.of(), revision);
	}

	/** Each conditional update of the connector session is 1 recorded write. */
	private void updatesMatch(boolean matches) {
		willAnswer(call -> {
			secrets.writes.add(UPDATE);
			return matches;
		}).given(connectors).updateSession(any(), any(), anyLong(), any(), any());
	}

	/** A secret storage that records each write in its order and keeps the values. */
	private static final class RecordingSecrets implements SecretProvider {

		private final List<String> writes = new ArrayList<>();

		/** The kept values by secret ID. */
		private final Map<String, String> kept = new LinkedHashMap<>();

		/** The arrays that the service gave to the storage, to examine them after the write. */
		private final List<byte[]> plaintexts = new ArrayList<>();

		/** The ID of a secret whose delete fails. */
		private String failingDelete;

		@Override
		public SecretReference store(TenantId owner, byte[] plaintext) {
			plaintexts.add(plaintext);
			String id = "secret-" + (plaintexts.size());
			kept.put(id, new String(plaintext, StandardCharsets.UTF_8));
			writes.add("store:" + id);
			return new SecretReference(owner, id);
		}

		@Override
		public byte[] read(SecretReference reference) {
			throw new UnsupportedOperationException("The test reads no secret.");
		}

		@Override
		public void delete(SecretReference reference) {
			writes.add("delete:" + reference.id());
			if (reference.id().equals(failingDelete)) {
				throw new IllegalStateException("The secret storage refuses the delete.");
			}
			kept.remove(reference.id());
		}

	}

}
