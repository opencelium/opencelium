package io.opencelium.core.connector.store;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.shared.ConnectorTestSizes;
import io.opencelium.core.connector.store.ConnectorDocument.StoredKept;
import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;
import io.opencelium.core.connector.store.ConnectorDocument.StoredValueId;

@Service
public final class ConnectorSessionService {

	private static final Log log = LogFactory.getLog(ConnectorSessionService.class);

	private final ConnectorRepository connectors;

	private final SecretProvider secrets;

	private final Clock clock;

	ConnectorSessionService(ConnectorRepository connectors, SecretProvider secrets, Clock clock) {
		this.connectors = connectors;
		this.secrets = secrets;
		this.clock = clock;
	}

	/**
	 * The new secrets come before the update, and the replaced ones go after it: the connector must never name a secret
	 * that is gone.
	 */
	public Optional<WrittenSession> keep(UserPrincipal sender, ConnectorForTest tested, long invokerRevision,
			Map<String, String> valueIds, Map<String, KeptValue> values) {
		Optional<ConnectorDocument> found = connectors.findWithAccessByKey(sender.userId(), tested.key());
		if (found.isEmpty() || found.get().revision() != tested.revision()) {
			return Optional.empty();
		}
		StoredSession stored = found.get().session();
		List<StoredKept> retained = retainedKept(stored, invokerRevision, valueIds, values.keySet(), clock.instant());
		List<SecretReference> written = new ArrayList<>();
		List<StoredKept> kept = new ArrayList<>(retained);
		try {
			values.forEach((item, value) -> {
				SecretReference reference = SecretWrites.store(secrets, sender.tenantId(), value.value());
				written.add(reference);
				kept.add(new StoredKept(item, reference.id(), value.end()));
			});
		}
		catch (RuntimeException failure) {
			try {
				SecretWrites.deleteAll(secrets, written);
			}
			catch (RuntimeException cleanup) {
				failure.addSuppressed(cleanup);
			}
			throw failure;
		}
		StoredSession after = new StoredSession(invokerRevision, StoredValueId.listOf(valueIds), kept);
		Document expected = stored == null ? null : stored.toDocument();
		// Not in the try above: after an error the database can have applied the write that names the new secrets.
		boolean updated = connectors.updateSession(sender.userId(), tested.key(), tested.revision(), expected,
				after.toDocument());
		if (!updated) {
			SecretWrites.deleteAll(secrets, written);
			return Optional.empty();
		}
		SecretWrites.deleteSessionSecrets(secrets, log, tested.key(), sender.tenantId(),
				droppedSecretIds(stored, retained));
		return Optional.of(new WrittenSession(after));
	}

	/**
	 * Only for the revision number that the test read: a test with the old values sends to the old address and the old
	 * proxy, which must not get a token of the new values.
	 */
	public Optional<KeptSession> readSession(UserPrincipal sender, ConnectorForTest tested) {
		return connectors.findWithExecuteByKey(sender.userId(), tested.key())
			.filter(found -> found.revision() == tested.revision())
			.map(found -> keptSessionOf(found.session(), sender.tenantId()));
	}

	public boolean end(UserPrincipal sender, String key, WrittenSession written) {
		StoredSession session = written.session();
		if (!connectors.unsetSession(sender.userId(), key, session.toDocument())) {
			return false;
		}
		SecretWrites.deleteSessionSecrets(secrets, log, key, sender.tenantId(), session.secretIds());
		return true;
	}

	private KeptSession keptSessionOf(StoredSession session, TenantId tenant) {
		if (session == null) {
			return KeptSession.NONE;
		}
		Map<String, Instant> ends = new LinkedHashMap<>();
		Map<String, String> secretIdsByItem = new LinkedHashMap<>();
		for (StoredKept kept : session.values()) {
			ends.put(kept.item(), kept.expiresAt());
			secretIdsByItem.put(kept.item(), kept.secretId());
		}
		Map<String, String> valueIds = new HashMap<>();
		session.valueIds().forEach(used -> valueIds.put(used.name(), used.valueId()));
		return new KeptSession(session.invokerRevision(), valueIds, ends, items -> {
			Map<String, String> wanted = new LinkedHashMap<>(secretIdsByItem);
			wanted.keySet().retainAll(items);
			// Tests that overlap can keep more values together than 1 test can hold. A test then gets none of them and
			// sends the steps again.
			return SecretReads.textsUpTo(secrets, tenant, wanted, ConnectorTestSizes.HELD.valueCharacters())
				.orElse(Map.of());
		}, session);
	}

	private static List<StoredKept> retainedKept(@Nullable StoredSession stored, long invokerRevision,
			Map<String, String> valueIds, Set<String> replaced, Instant now) {
		if (stored == null || !stored.isFor(invokerRevision, valueIds)) {
			return List.of();
		}
		return stored.values()
			.stream()
			.filter(kept -> !replaced.contains(kept.item()) && kept.expiresAt().isAfter(now))
			.toList();
	}

	private static List<String> droppedSecretIds(StoredSession stored, List<StoredKept> retained) {
		if (stored == null) {
			return List.of();
		}
		Set<String> staying = retained.stream().map(StoredKept::secretId).collect(Collectors.toSet());
		return stored.secretIds().stream().filter(id -> !staying.contains(id)).toList();
	}

}
