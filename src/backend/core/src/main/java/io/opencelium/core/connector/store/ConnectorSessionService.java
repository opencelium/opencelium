package io.opencelium.core.connector.store;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.bson.Document;
import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.shared.ConnectorTestSizes;
import io.opencelium.core.connector.store.ConnectorDocument.StoredKept;
import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;

/**
 * The write, the read and the end of the connector session of a connector: the values that a test got from its
 * authentication steps, each as 1 secret of the tenant, and the field {@code session} of the connector, which names the
 * secrets. The connector session is no change of the connector, so no operation changes the revision number. The reset
 * of the connector session by a change and its delete with a delete of the connector are in {@link ConnectorService}.
 * <p>
 * The write reads the connector session again and keeps the values that are still valid and that the test did not
 * replace. The writes go in 1 order: each new secret, then 1 conditional update with the access condition for the access
 * level {@code execute}, the revision number that the test read, and the condition that the stored connector session is
 * still the one that the write read, and then the delete of each secret that the connector session no longer names: a
 * replaced value, a value whose lifetime ended, and each value of a connector session with another revision number of the
 * invoker. An update that matches nothing deletes the new secrets and keeps nothing: the connector changed during the
 * test, or another write of the connector session came first. So a write never deletes a secret that a newer connector
 * session names, and it never leaves a new secret without a connector session that names it. A secret delete that fails
 * leaves the write complete, and core writes 1 warning with the connector key and the number of secrets that it could not
 * delete, never a secret ID or the text of the failure. The bytes of each value are zeroed after its write, also after a
 * write that fails.
 * <p>
 * The read gives the connector session as it is stored now, so that a test that waited for another test finds the values
 * that the other test kept. It reads the connector again with the access condition for the access level {@code execute},
 * and it gives nothing when the revision number is no longer the one that the test read.
 * <p>
 * The end removes the connector session in 1 conditional update, only while the stored connector session is still the one
 * that a write of this service stored or that a read of this service gave, and then deletes the secrets of that connector
 * session. A connector session that another write stored since stays, with its secrets.
 * <p>
 * The operations are public, because the part {@code session} uses them.
 */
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
	 * Keeps the values that a test got from its authentication steps as the connector session of the connector.
	 *
	 * @param sender          the OpenCelium user who tests the connector
	 * @param tested          the connector as {@link ConnectorService#readForTest} gave it to the test
	 * @param invokerRevision the revision number of the invoker when the test started
	 * @param values          the new value of each item, by item name, with the end of its lifetime
	 * @return the connector session that the write stored; nothing when no connector of the current tenant has the key,
	 *         the sender has no access level of at least {@code execute} on it now, its revision number is no longer the
	 *         one that the test read, or another write of the connector session came first: core keeps no value and no
	 *         new secret then
	 * @throws IllegalStateException when a secret write fails; the secrets that this call wrote are deleted, and the
	 *                               connector session stays as it was. Another exception of a write goes on in the same
	 *                               way.
	 */
	public Optional<WrittenSession> keep(UserPrincipal sender, ConnectorForTest tested, long invokerRevision,
			Map<String, KeptValue> values) {
		Optional<ConnectorDocument> found = connectors.findWithAccessByKey(sender.userId(), tested.key());
		if (found.isEmpty() || found.get().revision() != tested.revision()) {
			return Optional.empty();
		}
		StoredSession stored = found.get().session();
		List<StoredKept> retained = retainedKept(stored, invokerRevision, values.keySet(), clock.instant());
		List<SecretReference> written = new ArrayList<>();
		StoredSession after;
		boolean updated;
		try {
			List<StoredKept> kept = new ArrayList<>(retained);
			values.forEach((item, value) -> {
				SecretReference reference = SecretWrites.store(secrets, sender.tenantId(), value.value());
				written.add(reference);
				kept.add(new StoredKept(item, reference.id(), value.end()));
			});
			after = new StoredSession(invokerRevision, kept);
			Document expected = stored == null ? null : stored.toDocument();
			updated = connectors.updateSession(sender.userId(), tested.key(), tested.revision(), expected,
					after.toDocument());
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
		if (!updated) {
			SecretWrites.deleteAll(secrets, written);
			return Optional.empty();
		}
		SecretWrites.deleteSessionSecrets(secrets, log, tested.key(), sender.tenantId(),
				droppedSecretIds(stored, retained));
		return Optional.of(new WrittenSession(after));
	}

	/**
	 * Reads the connector session of the connector as it is stored now, for a test that must find the values that
	 * another test of the connector kept after this test read the connector. The read decrypts no secret: the reader of
	 * the kept values does it when it is called.
	 *
	 * @param sender the OpenCelium user who tests the connector
	 * @param tested the connector as {@link ConnectorService#readForTest} gave it to the test
	 * @return the stored connector session with its reader of the kept values; nothing when no connector of the current
	 *         tenant has the key, the sender has no access level of at least {@code execute} on it now, or its revision
	 *         number is no longer the one that the test read
	 */
	public Optional<KeptSession> readSession(UserPrincipal sender, ConnectorForTest tested) {
		return connectors.findWithExecuteByKey(sender.userId(), tested.key())
			.filter(found -> found.revision() == tested.revision())
			.map(found -> keptSessionOf(found.session(), sender.tenantId()));
	}

	/**
	 * Ends the connector session that {@link #keep} stored or that {@link #readSession} gave: removes it from the
	 * connector and deletes its secrets, only while it is still the stored one.
	 *
	 * @param sender  the OpenCelium user who tested the connector
	 * @param key     the connector key
	 * @param written what {@link #keep} gave, or {@link KeptSession#endToken()}
	 * @return {@code true} when the connector session is removed and its secrets are deleted; {@code false} when the
	 *         stored connector session is another one or none: a newer write or a change of the connector has taken the
	 *         place of the connector session, and that write or change handles its own secrets
	 */
	public boolean end(UserPrincipal sender, String key, WrittenSession written) {
		StoredSession session = written.session();
		if (!connectors.unsetSession(sender.userId(), key, session.toDocument())) {
			return false;
		}
		SecretWrites.deleteSessionSecrets(secrets, log, key, sender.tenantId(), session.secretIds());
		return true;
	}

	/**
	 * The connector session as a test reads it: the ends of the lifetimes, and a reader that decrypts the secrets of the
	 * values that the caller names, each time that it is called, and zeroes the bytes of each secret after the text.
	 * <p>
	 * Tests that overlap can each keep values in the limit of 1 test, so the stored values can be above it together. The
	 * reader then gives no value, as for a connector session without a valid value, and the test sends the steps again.
	 */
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
		return new KeptSession(session.invokerRevision(), ends, items -> {
			Map<String, String> wanted = new LinkedHashMap<>(secretIdsByItem);
			wanted.keySet().retainAll(items);
			return SecretReads.textsUpTo(secrets, tenant, wanted, ConnectorTestSizes.HELD.valueCharacters())
				.orElse(Map.of());
		}, session);
	}

	/**
	 * The kept values that stay in the connector session after a write: those of a connector session that has the
	 * revision number of the invoker of the test, whose lifetime has not ended and that the write does not replace.
	 */
	private static List<StoredKept> retainedKept(StoredSession stored, long invokerRevision, Set<String> replaced,
			Instant now) {
		if (stored == null || stored.invokerRevision() != invokerRevision) {
			return List.of();
		}
		return stored.values()
			.stream()
			.filter(kept -> !replaced.contains(kept.item()) && kept.expiresAt().isAfter(now))
			.toList();
	}

	/** The secret ID of each stored kept value that the connector session no longer names after the write. */
	private static List<String> droppedSecretIds(StoredSession stored, List<StoredKept> retained) {
		if (stored == null) {
			return List.of();
		}
		Set<String> staying = retained.stream().map(StoredKept::secretId).collect(Collectors.toSet());
		return stored.secretIds().stream().filter(id -> !staying.contains(id)).toList();
	}

}
