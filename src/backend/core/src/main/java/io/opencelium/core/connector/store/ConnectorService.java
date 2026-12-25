package io.opencelium.core.connector.store;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.config.TerminalText;
import io.opencelium.core.connector.shared.ConnectorFields;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.shared.ConnectorProxyRules;
import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.ProxyChange;
import io.opencelium.core.connector.shared.SessionState;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.store.ConnectorDocument.StoredProxy;
import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;
import io.opencelium.core.connector.store.ConnectorDocument.StoredValue;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.ShownValues;
import io.opencelium.core.connector.values.StoredValues;
import io.opencelium.core.connector.values.ValueChange;
import io.opencelium.core.connector.values.ValueCheck;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.user.UsernameLookup;

/**
 * The connectors of an OpenCelium user: the make of a connector from an invoker, the read of 1 connector, the list of
 * the connectors, the change of the fields and of the values of a connector, and the delete of 1 connector or of a list
 * of connectors.
 * <p>
 * A make examines the body against the body table, reads the items and the request URLs of the invoker for the
 * OpenCelium user, and examines the values against the value rules. Only a body without an error reaches the writes.
 * The connector document gets the accepted addresses of the connector from the requests of the invoker and the public
 * values, which the read and the responses show. The writes go in 1 order: each protected value and the proxy password
 * of the field {@code proxy}, when the body gives one, becomes 1 secret of the tenant of the owner, and then the
 * connector document is inserted with its proxy. A read thus never finds a connector without its credentials. The bytes
 * of each value are zeroed after its write, also after a write that fails. A make that stops after a secret write
 * deletes the secrets that it wrote: when a secret write fails, it deletes the earlier secrets and inserts nothing, and
 * when the insert meets a connector name of the owner, which the unique index of the database refuses also for 2 makes
 * at the same time, it deletes all new secrets. A make that core stops between the last secret write and the insert,
 * for example by a crash, leaves ciphertexts that no connector refers to. They give no access, and no operation reads
 * them.
 * <p>
 * A make with {@code tlsCertificateCheck} set to {@code false} writes 1 warning after the insert. A refused make
 * writes none. The warning has the connector key, the connector name in quotes and the username of the owner. The
 * name and the username go through {@link TerminalText#printable}, so that a control character in either, for
 * example a line feed or a bidi control, cannot fake a log line or change the order of its text. The name also shows
 * {@code ?} in place of each quote, so that it cannot close its own quotes and fake another part of the line.
 * <p>
 * A read finds the connector with the access condition of the access control, so that the database returns a connector
 * only for an OpenCelium user with an access level on it, and then asks the access control for the access level
 * {@code view}. A connector key that no connector of the current tenant has and a connector without an access level
 * for the reader give the same result. The read takes the items of the invoker at the time of the read, also when the
 * reader has no access level on the invoker, and shows the value of a protected item and each value in the secret
 * storage as the mask. It decrypts no secret and gives no secret ID to its caller. An invoker that is gone gives no
 * item, so the read shows no value and names no missing item.
 * <p>
 * The read shows the stored result of the last test only while the invoker has the revision number that it had at the
 * start of that test. The revision number of the invoker at the time of the read comes without an access level on the
 * invoker, and an invoker that changed since the test, or that is gone, gives the result {@code not-tested}. A change
 * of the values, of the proxy and of the time limit removes the stored result in the write itself, so that the read
 * after it shows {@code not-tested}, and a change of the name or of the description keeps the result.
 * <p>
 * The list finds the connectors with the list condition of the access control: the connectors that the OpenCelium user
 * owns and the connectors with an ACL entry for the user or for each OpenCelium user. The tenant admin gets this list
 * too, and the list of each connector of the tenant is {@link #listAll}. Both lists ask the access control for the
 * access level of the reader on each connector and show it in each entry, and a connector without an access level is
 * no entry, so that a list never shows a connector that a read refuses. They read only the fields of a list entry, and
 * the usernames of the owners with 1 query. They decrypt no secret and show no value. Each entry shows the result of
 * the last test by the rule of the read, and the list reads the revision numbers of all invokers of the entries that
 * have a stored result with 1 query.
 * <p>
 * The change of the fields takes the fields as {@link ConnectorFields}, which examines its own rules, so no caller can
 * store a connector name that breaks them. It is 1 conditional update that carries the access condition with the access
 * level {@code edit} and the revision number that the caller read, and it changes the name, the name key, the
 * description, the time limit and the revision number only. The unique index of the owner refuses the connector name of
 * another connector of the owner, also for 2 changes at the same time. An update that matches nothing reads the
 * connector again with the same access condition, to tell a connector that is gone or no longer open to the sender
 * from another revision number. The same update removes the stored result of the last test when the new time limit
 * differs from the time limit that the caller read with the revision number. The revision number in the condition
 * makes that comparison sure: each change of the time limit adds 1 to it, so the stored time limit is the one that the
 * caller read. A change that keeps the time limit keeps the result.
 * <p>
 * The change of the values, of the TLS certificate check, of the accepted addresses and of the proxy is complete in 1
 * call. It reads the connector with the access level {@code edit}, compares the revision number, reads the items and
 * the request URLs of the invoker for the sender, and examines the values and the rule of a kept credential before it
 * writes anything. The rule applies to each sender who is not the owner, and also to the owner of a connector with the
 * move mark, which a move from a deleted OpenCelium user puts on the connector. A change that gives each kept
 * credential again removes the mark in its update. The update also needs the owner of the read, because a move can keep
 * the revision number: a change that a move overtakes keeps nothing, as after another revision number. A change of the
 * proxy to another proxy counts for that rule, as the end of the TLS certificate check does. The accepted addresses
 * stay as they are, unless the change accepts the addresses: then they are the ones that the invoker and the public
 * values after the change give. The proxy stays as it is, unless the change gives one. The writes go in 1 order: each
 * new secret and the new proxy password, then 1 conditional update with the access condition and the revision number,
 * which also removes the stored result of the last test and the connector session, then the delete of each secret that
 * the stored values, the stored proxy and the connector session name and the new ones do not keep. So a connector never
 * names a secret that core deleted, and a refused or overtaken change keeps no new secret. A secret write that fails,
 * or an update that matches nothing, deletes the new secrets of the change and no old secret. The update gives the
 * connector as it was before it, from the same operation of the database, so the connector session whose secrets the
 * change deletes is the connector session that the update removed, also when a test wrote a connector session after the
 * read of the change. A delete of an old secret that fails after the update leaves the change kept: the connector no
 * longer names that secret, so core only writes 1 warning with the connector key and the number of secrets that it
 * could not delete, never a secret ID or the text of the failure. A change that turns the TLS certificate check off
 * writes 1 warning after the update, with the connector key, the connector name and the usernames of the owner and of
 * the sender, in the same form as the warning of a make. A change that core stops between the last secret write and the
 * update, for example by a crash, leaves ciphertexts that no connector refers to, as a make does. The change decrypts
 * no secret.
 * <p>
 * The read for a connector test finds the connector with the access condition and the access level {@code execute}. It
 * gives the stored values, the accepted addresses and the revision number, and no secret ID. It also gives a supplier
 * that decrypts each secret of the connector when it is called, so that the caller decrypts only after it examined the
 * request, and zeroes the bytes of each secret after it made the text. The write of the result of a test is 1
 * conditional update on the connector key, the access condition with the access level {@code execute} and the revision
 * number that the test read. It keeps the revision number, and a change that the connector got in the meantime makes it
 * match nothing, so that core keeps no result of that test.
 * <p>
 * The start of a run uses the access levels of the owner of the workflow, and never those of the sender of the request,
 * so its 2 reads carry no access condition, which is for the sender. The first read decides which connectors the run
 * can use: it gives those on which the owner has the access level {@code execute}, each only with its invoker key. The
 * second read gives the data of these connectors, 1 connector at a time, because the values of 1 connector can have
 * some megabytes and a workflow can have very many connectors. So the access level and the data come from 2 reads
 * that are some milliseconds apart. A change of the access between them has no effect on this start, the same as a
 * change after the start, which does not stop a run. The 2 reads decrypt no secret. The second one gives the secret
 * references, because the secrets feature reads each secret at the moment of its encryption for the run.
 * <p>
 * The connector session is the field {@code session} of the connector: the revision number of the invoker when core kept
 * the values, and for each kept value of a step item the item name, the ID of its secret and the end of its lifetime.
 * Each kept value is 1 secret of the tenant, and the document holds no value. The read shows the status {@code active}
 * with the first end of a lifetime while the connector session has the revision number that the invoker has now and a
 * value whose lifetime has not ended, and else the status {@code none}. {@link ConnectorSessionService} writes and ends
 * the connector session.
 * <p>
 * The change of the values, of the TLS certificate check and of the proxy, and the change of the time limit, remove the
 * connector session in the same update that removes the result of the last test, and then delete each secret that the
 * removed connector session named, as the update gives it. The change of the name or of the description and a change of
 * the ACL entries keep the connector session.
 * <p>
 * The delete of 1 connector reads and deletes the connector document in 1 operation of the database, with the access
 * condition and the access level {@code delete}, and then deletes each secret that the deleted document names, also the
 * secrets of its connector session. So no connector document names a deleted secret, also when a change of the same
 * connector runs at the same time: the delete gets the document that the change left, or the change finds the connector
 * gone and deletes its own new secrets. A secret delete that fails after the document is gone leaves the delete
 * complete: core deletes each other secret of the document, and writes 1 warning with the connector key and the number
 * of secrets that it could not delete, never a secret ID or the text of the failure.
 * <p>
 * The delete of a list examines each key before the first delete, with 1 read of the owner and the ACL entries of the
 * connectors of the list, and it deletes nothing when 1 key has no connector for the sender, or the access level of the
 * sender on 1 connector is below {@code delete}. Else it deletes each connector with its secrets, 1 after the other
 * and without a transaction. A connector that another delete removed, or whose access level for the sender dropped
 * below {@code delete} after the examination, stays out of the delete as the conditional delete decides, and the
 * delete of the others goes on. The delete decrypts no secret.
 * <p>
 * The service is also the {@link SharedResource} of the connectors: the share service reads and replaces the owner and
 * the stored ACL entries through it, and each of the 2 operations asks the access control for the access level
 * {@code admin}. A connector accepts each access level in an ACL entry, also {@code execute}.
 * <p>
 * The operations {@link #readForChange}, {@link #changeFields}, {@link #changeValues}, {@link #delete},
 * {@link #deleteMany} and {@link #invokerOpenTo} are public, because the part {@code edit} uses them, and so are
 * {@link #readForTest} and {@link #keepTestResult}, because the part {@code test} uses them, and
 * {@link #keysWithExecute} and {@link #invokerKeysWithExecute}, because the part {@code nodes} uses them, and
 * {@link #invokerKeysForRun} and {@link #forEachForRun}, because the part {@code runs} uses them. The operations
 * of {@link SharedResource} are public, because the part {@code access} gives this service to the share service. The
 * other operations are for the endpoints of this part.
 */
@Service
public final class ConnectorService implements SharedResource {

	private static final Log log = LogFactory.getLog(ConnectorService.class);

	private static final long FIRST_REVISION = 1;

	/** The number of random bytes of a connector key: 128 bits. */
	private static final int KEY_BYTES = 16;

	/**
	 * The source of the connector keys. The key gives no access and holds no secret, but the next key must not be
	 * guessable from the last one, so that a connector key shows nothing about another make.
	 */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	/** In a log line for the owner of a connector when the tenant has no such OpenCelium user any more. */
	private static final String GONE_USERNAME = "(no longer a user)";

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final SecretProvider secrets;

	private final ConnectorRepository connectors;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final Clock clock;

	/**
	 * @param clock tells the time that the end of a lifetime of a kept value is compared with
	 */
	ConnectorService(InvokerItems invokerItems, ConnectorValues values, SecretProvider secrets,
			ConnectorRepository connectors, UsernameLookup users, ResourceAccess access, Clock clock) {
		this.invokerItems = invokerItems;
		this.values = values;
		this.secrets = secrets;
		this.connectors = connectors;
		this.users = users;
		this.access = access;
		this.clock = clock;
	}

	/**
	 * Makes a new connector of the owner, with the accepted addresses of its invoker and its public values. Core
	 * examines the body against the body table and the values against the value rules, and 1 result names each field
	 * and each item that breaks a rule. When the field {@code invoker} breaks a rule, core reads no invoker and
	 * examines no value. When the field {@code values} is neither a JSON object nor {@code null}, core examines no
	 * value. A JSON {@code null} in an optional field means that the body does not give the field, and in a necessary
	 * field that the field is missing. An invoker that the owner cannot read gives the result
	 * {@link MakeResult.InvokerNotFound}, also when the body breaks another rule.
	 *
	 * @param owner the OpenCelium user who makes the connector; its owner
	 * @param body  the body of the make, not examined yet
	 * @return what the make did; core keeps nothing for each result other than {@link MakeResult.Made}
	 * @throws IllegalStateException when the owner is no user of the current tenant, or when a secret write fails; the
	 *                               secrets that the make wrote are deleted, and no connector is inserted. Another
	 *                               exception of a write goes on in the same way.
	 */
	MakeResult make(UserPrincipal owner, MakeBody body) {
		BodyTable.Examined table = BodyTable.examine(body);
		ValueCheck check = null;
		InvokerParts invoker = null;
		if (table.invoker() != null) {
			Optional<InvokerParts> found = invokerItems.partsForView(owner, table.invoker());
			if (found.isEmpty()) {
				return new MakeResult.InvokerNotFound(table.invoker());
			}
			invoker = found.get();
			if (table.values() != null) {
				check = values.check(invoker.items(), table.values());
			}
		}
		if (check instanceof ValueCheck.Accepted accepted && table.errors().isEmpty()) {
			return keep(owner, table, accepted, values.addresses(invoker, accepted.publicValues()));
		}
		List<ValueError> itemErrors = check instanceof ValueCheck.Refused refused ? refused.errors() : List.of();
		return new MakeResult.Invalid(table.errors(), itemErrors);
	}

	/**
	 * Reads 1 connector of the current tenant for an OpenCelium user with an access level on it. The values and the
	 * missing items follow the items that the invoker has now, also when the reader has no access level on the
	 * invoker. The read decrypts no secret.
	 *
	 * @param reader the OpenCelium user who reads the connector
	 * @param key    the connector key
	 * @return the read form with the revision number; nothing when no connector of the current tenant has the key and
	 *         when the reader has no access level on it, so that the caller cannot tell the 2 cases apart
	 * @throws IllegalStateException when a stored ACL entry of the connector is unreadable
	 */
	Optional<ConnectorView> read(UserPrincipal reader, String key) {
		return findWithLevel(reader.userId(), key, AccessLevel.VIEW).map(this::viewOf);
	}

	/**
	 * Reads 1 connector of the current tenant for an OpenCelium user who changes it, as {@link #read} does, but with the
	 * access level {@code edit} as the needed one. The revision number of the result is the revision number that a
	 * change must give.
	 *
	 * @param sender the OpenCelium user who changes the connector
	 * @param key    the connector key
	 * @return the read form with the revision number; nothing when no connector of the current tenant has the key and
	 *         when the sender has no access level on it, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the connector is below
	 *                                       {@link AccessLevel#EDIT}
	 * @throws IllegalStateException         when a stored ACL entry of the connector is unreadable
	 */
	public Optional<ConnectorView> readForChange(UserPrincipal sender, String key) {
		return findWithLevel(sender.userId(), key, AccessLevel.EDIT).map(this::viewOf);
	}

	/**
	 * Changes the name, the description and the time limit of the connector, and nothing else of it, in 1 conditional
	 * update: only when the access level of the sender on the connector contains {@link AccessLevel#EDIT} and the stored
	 * revision number is the given one. The connector gets the next revision number. A new time limit also removes the
	 * result of the last test and the connector session in that update, and then deletes the secrets of the removed
	 * connector session; a change that gives the stored time limit keeps both. An update that matches nothing reads the
	 * connector again, so that the result tells whether the connector is gone or no longer open to the sender, or has
	 * another revision number.
	 *
	 * @param sender               the OpenCelium user who changes the connector
	 * @param key                  the connector key
	 * @param revision             the revision number that the caller read
	 * @param fields               the fields after the change
	 * @param storedTimeoutSeconds the time limit that the connector had when the caller read the revision number
	 * @return what the change did; core keeps nothing for each result other than {@link FieldsChangeResult.Changed},
	 *         which tells whether the change removed the result of the last test
	 * @throws ResourceAccessDeniedException when the update matched nothing and the access level of the sender on the
	 *                                       connector is below {@link AccessLevel#EDIT} now
	 */
	public FieldsChangeResult changeFields(UserPrincipal sender, String key, long revision, ConnectorFields fields,
			int storedTimeoutSeconds) {
		boolean testReset = fields.timeoutSeconds() != storedTimeoutSeconds;
		try {
			Optional<ConnectorDocument> before = connectors.updateFields(sender.userId(), key, revision, fields,
					testReset);
			if (before.isPresent()) {
				if (testReset) {
					SecretWrites.deleteSessionSecrets(secrets, log, key, sender.tenantId(),
							sessionSecretIdsOf(before.get()));
				}
				return new FieldsChangeResult.Changed(revision + 1, testReset);
			}
		}
		catch (DuplicateKeyException inUse) {
			return new FieldsChangeResult.NameInUse();
		}
		// Throws when the access level of the sender dropped below edit after the read.
		return findWithLevel(sender.userId(), key, AccessLevel.EDIT).isPresent()
				? new FieldsChangeResult.RevisionMismatch() : new FieldsChangeResult.NotFound();
	}

	/**
	 * Changes the values, the TLS certificate check and the proxy of the connector, and with {@code acceptAddresses} its
	 * accepted addresses, and nothing else of it. The sender needs the access level {@link AccessLevel#EDIT} on the
	 * connector and the access level {@code view} on its invoker. The change keeps each new secret first, which is also
	 * the new proxy password when the change gives one, then writes the connector in 1 conditional update, which also
	 * removes the result of the last test and the connector session, and then deletes each replaced or removed secret,
	 * also the secrets of the removed connector session. The stored proxy password is a replaced secret, unless the
	 * change keeps it. The read form of the changed connector shows {@code not-tested} and the session {@code none}. A
	 * change to another proxy counts for the rule of a kept credential. The rule applies when the sender is not the
	 * owner, and when the connector has the move mark. A change that gives each kept credential again removes the mark.
	 *
	 * @param sender              the OpenCelium user who changes the connector
	 * @param key                 the connector key
	 * @param revision            the revision number that the caller read
	 * @param body                the field {@code values} of the body by item name, as the JSON form gives them: a
	 *                            {@link String} for a text, {@code null} to remove the value, and each other value
	 *                            breaks a rule
	 * @param tlsCertificateCheck the TLS certificate check after the change
	 * @param acceptAddresses     {@code true} sets the accepted addresses again from the invoker as it is now and the
	 *                            public values after the change; {@code false} keeps the stored ones. An address that
	 *                            the connector lacks counts for the rule of a kept credential.
	 * @param proxy               the connector proxy after the change, as the rules of the field accepted it;
	 *                            {@code null} when the change does not give the field, and the proxy stays
	 * @return what the change did; core keeps nothing for each result other than {@link ValuesChangeResult.Changed}
	 * @throws ResourceAccessDeniedException when the access level of the sender on the connector is below
	 *                                       {@link AccessLevel#EDIT}
	 */
	public ValuesChangeResult changeValues(UserPrincipal sender, String key, long revision, Map<String, ?> body,
			boolean tlsCertificateCheck, boolean acceptAddresses, ProxyChange proxy) {
		Optional<ConnectorDocument> found = findWithLevel(sender.userId(), key, AccessLevel.EDIT);
		if (found.isEmpty()) {
			return new ValuesChangeResult.NotFound();
		}
		ConnectorDocument stored = found.get();
		if (stored.revision() != revision) {
			return new ValuesChangeResult.RevisionMismatch();
		}
		Optional<InvokerParts> invoker = invokerItems.partsForView(sender, stored.invoker());
		if (invoker.isEmpty()) {
			return new ValuesChangeResult.InvokerNotFound(stored.invoker());
		}
		boolean controls = stored.credentialsControlledBy(sender.userId());
		boolean tlsTurnedOff = stored.tlsCertificateCheck() && !tlsCertificateCheck;
		boolean otherProxy = proxy != null
				&& ConnectorProxyRules.sendsThroughAnotherProxy(ConnectorDocument.proxyOf(stored.proxy()), proxy);
		return switch (values.change(invoker.get(), storedValuesOf(stored.values()), stored.addresses(), body, controls,
				tlsTurnedOff || otherProxy, acceptAddresses)) {
			case ValueChange.Refused refused -> new ValuesChangeResult.Invalid(refused.errors());
			case ValueChange.Accepted accepted -> writeChange(sender, stored, invoker.get(), accepted,
					tlsCertificateCheck, tlsTurnedOff, proxy);
		};
	}

	/**
	 * Deletes the connector and then each secret that the deleted connector names. The sender needs the access level
	 * {@link AccessLevel#DELETE} on the connector. The service deletes the connector with the access condition and the
	 * access level {@code delete} in 1 operation. When that deletes nothing, the service reads the connector with the
	 * same access condition, to tell a connector that is gone or not open to the sender from an access level that is too
	 * low.
	 *
	 * @param sender the OpenCelium user who deletes the connector
	 * @param key    the connector key
	 * @return {@code true} when the service deleted the connector; {@code false} when no connector of the current
	 *         tenant has the key, when the sender has no access level on it, and when another delete removed it first,
	 *         so that the caller cannot tell these cases apart
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the connector is
	 *                                       below {@link AccessLevel#DELETE}; the service deletes nothing
	 */
	public boolean delete(UserPrincipal sender, String key) {
		Optional<ConnectorDocument> deleted = connectors.deleteWithAccessByKey(sender.userId(), key);
		if (deleted.isEmpty()) {
			// Throws when the access level of the sender on the connector is below delete.
			findWithLevel(sender.userId(), key, AccessLevel.DELETE);
			return false;
		}
		deleteSecretsOf(deleted.get(), sender.tenantId());
		return true;
	}

	/**
	 * Deletes the connectors with the keys, each with its secrets, or none of them. A key that the list names 2 times
	 * counts 1 time. The service examines each key before the first delete. The sender needs the access level
	 * {@link AccessLevel#DELETE} on each connector.
	 *
	 * @param sender the OpenCelium user who deletes the connectors
	 * @param keys   the connector keys
	 * @return the keys that no connector of the current tenant has or that the sender has no access level on, each 1
	 *         time, in the order of the list; empty when the service deleted each connector
	 * @throws ResourceAccessDeniedException with the keys of the connectors whose access level for the sender is below
	 *                                       {@link AccessLevel#DELETE}, each 1 time, in the order of the list; the
	 *                                       service deletes nothing
	 */
	public List<String> deleteMany(UserPrincipal sender, Collection<String> keys) {
		List<String> distinct = List.copyOf(new LinkedHashSet<>(keys));
		DeleteExamination examined = examineDelete(sender, distinct);
		if (!examined.withoutAccess().isEmpty()) {
			return examined.withoutAccess();
		}
		if (!examined.tooLow().isEmpty()) {
			throw new ResourceAccessDeniedException(examined.tooLow());
		}
		for (String key : distinct) {
			connectors.deleteWithAccessByKey(sender.userId(), key)
				.ifPresent(deleted -> deleteSecretsOf(deleted, sender.tenantId()));
		}
		return List.of();
	}

	/**
	 * Reads the owner and the stored ACL entries of the connector, of any owner in the current tenant, for the share
	 * service. The read asks the access control for the access level {@link AccessLevel#ADMIN} of the sender.
	 */
	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return connectors.findStoredAccessByKey(key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), AccessLevel.ADMIN).isPresent());
	}

	/**
	 * Replaces the stored ACL entries of the connector for the share service, with the access condition for the access
	 * level {@link AccessLevel#ADMIN}, so a sender whose access level drops after the read writes nothing.
	 */
	@Override
	public boolean replaceAcl(UserPrincipal sender, String key, List<Document> expected, List<Document> entries) {
		return connectors.replaceAcl(sender.userId(), key, expected, entries);
	}

	@Override
	public Set<AccessLevel> levels() {
		return EnumSet.allOf(AccessLevel.class);
	}

	@Override
	public String noun() {
		return "connector";
	}

	/**
	 * @param sender     the OpenCelium user who changes the values of a connector of the invoker
	 * @param invokerKey the invoker key of the connector
	 * @return {@code true} when an invoker of the current tenant has the key and the sender has the access level
	 *         {@code view} on it; {@code false} for a key that no invoker has and for an invoker without an access
	 *         level for the sender, so that the caller cannot tell the 2 cases apart
	 */
	public boolean invokerOpenTo(UserPrincipal sender, String invokerKey) {
		return invokerItems.itemsForView(sender.userId(), invokerKey).isPresent();
	}

	/**
	 * Reads 1 connector of the current tenant for an OpenCelium user who tests it, with the access level
	 * {@link AccessLevel#EXECUTE}. The read decrypts no secret: the result gives a supplier that does it when called.
	 *
	 * @param sender the OpenCelium user who tests the connector
	 * @param key    the connector key
	 * @return the connector as a test needs it; nothing when no connector of the current tenant has the key and when
	 *         the sender has no access level on it, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the connector is below
	 *                                       {@link AccessLevel#EXECUTE}
	 * @throws IllegalStateException         when a stored ACL entry of the connector is unreadable
	 */
	public Optional<ConnectorForTest> readForTest(UserPrincipal sender, String key) {
		return findWithLevel(sender.userId(), key, AccessLevel.EXECUTE)
			.map(stored -> forTest(stored, sender.tenantId()));
	}

	/**
	 * Keeps the result of a test of the connector, in 1 conditional update: only when the access level of the sender on
	 * the connector contains {@link AccessLevel#EXECUTE} and the stored revision number is still the one that the test
	 * read. The update keeps the revision number, because the result is no change of the connector. So a change that
	 * the connector got during the test makes the update match nothing, and core keeps no result of that test.
	 *
	 * @param sender          the OpenCelium user who tested the connector
	 * @param tested          the connector as {@link #readForTest} gave it to the test
	 * @param result          the result of the test
	 * @param invokerRevision the revision number of the invoker when the test started
	 * @return {@code true} when the connector kept the result; {@code false} when no connector of the current tenant has
	 *         the key, the sender has no access level of at least {@code execute} on it now, or its revision number is
	 *         no longer the one that the test read
	 */
	public boolean keepTestResult(UserPrincipal sender, ConnectorForTest tested, TestResult result,
			long invokerRevision) {
		return connectors.updateTest(sender.userId(), tested.key(), tested.revision(),
				ConnectorDocument.StoredTest.of(result, invokerRevision));
	}

	/**
	 * Finds the connectors that an OpenCelium user can use without a change, in 1 query. The result says nothing about
	 * another key of the list, so the caller cannot tell a connector without a sufficient access level from a connector
	 * that does not exist.
	 *
	 * @param sender the OpenCelium user who uses the connectors
	 * @param keys   the connector keys to look for
	 * @return the keys of the list whose connector gives the sender the access level {@link AccessLevel#EXECUTE} or a
	 *         higher one; empty when no connector of the current tenant does
	 */
	public Set<String> keysWithExecute(UserPrincipal sender, Collection<String> keys) {
		return connectors.findKeysWithExecuteIn(sender.userId(), keys);
	}

	/**
	 * Finds the invokers of the connectors that an OpenCelium user can use without a change, in 1 query. As for
	 * {@link #keysWithExecute}, the result says nothing about another key of the list. The sender can have no access level
	 * on the invokers, so the caller must not give an invoker key to the sender.
	 *
	 * @param sender the OpenCelium user who uses the connectors
	 * @param keys   the connector keys to look for
	 * @return the invoker key of each connector of the list that gives the sender the access level
	 *         {@link AccessLevel#EXECUTE} or a higher one, by connector key; empty when no connector of the current tenant
	 *         does
	 */
	public Map<String, String> invokerKeysWithExecute(UserPrincipal sender, Collection<String> keys) {
		return connectors.findInvokerKeysWithExecuteIn(sender.userId(), keys);
	}

	/**
	 * Finds the connectors that a run can use, with their invokers, in 1 query that reads no value. As for
	 * {@link #keysWithExecute}, the result says nothing about another key of the list. The owner can have no access level
	 * on the invokers.
	 *
	 * @param owner the owner of the workflow, whose access levels the run uses
	 * @param keys  the connector keys of the nodes; no key makes no query
	 * @return the invoker key of each connector of the current tenant among the keys on which the owner has the access
	 *         level {@link AccessLevel#EXECUTE} or a higher one, by connector key; empty when there is none
	 * @throws IllegalStateException when a stored ACL entry of one of the connectors is unreadable
	 */
	public Map<String, String> invokerKeysForRun(RunOwner owner, Collection<String> keys) {
		return connectors.findInvokerKeysByAccess(keys,
				rule -> owner.levelOf(rule).filter(level -> level.contains(AccessLevel.EXECUTE)).isPresent());
	}

	/**
	 * Gives connectors for a run to the action, 1 connector at a time and in no order. It examines no access level, so only
	 * the keys that {@link #invokerKeysForRun} gave for the same start are permitted. The values of all connectors together
	 * can be too large for the memory, so the action must limit what it keeps.
	 *
	 * @param keys   the connector keys; no key makes no query
	 * @param action gets each connector among the keys. It gets nothing for a connector that was deleted after the read of
	 *               the access levels.
	 * @throws IllegalStateException when the stored proxy of a connector has an unknown mode
	 */
	public void forEachForRun(Collection<String> keys, Consumer<ConnectorForRun> action) {
		connectors.forEachRunFields(keys, fields -> action.accept(forRun(fields)));
	}

	/** @return the secret ID of each kept value of the stored connector session; empty for a connector without one */
	private static List<String> sessionSecretIdsOf(ConnectorDocument stored) {
		return stored.session() == null ? List.of() : stored.session().secretIds();
	}

	/**
	 * The stored connector, only when the OpenCelium user has an access level on it that contains the needed one.
	 *
	 * @throws ResourceAccessDeniedException when the access level of the user on the connector is below the needed one
	 */
	private Optional<ConnectorDocument> findWithLevel(String userId, String key, AccessLevel needed) {
		return connectors.findWithAccessByKey(userId, key)
			.filter(stored -> access.require(userId, StoredAclMapping.toRule(stored.owner(), stored.acl()), needed)
				.isPresent());
	}

	/**
	 * Sorts the keys by what the access control says about the sender: no access level on the connector, or an access
	 * level below {@link AccessLevel#DELETE}. A key that no connector of the current tenant has counts as no access
	 * level.
	 *
	 * @param keys the connector keys, each 1 time
	 */
	private DeleteExamination examineDelete(UserPrincipal sender, List<String> keys) {
		Map<String, AccessLevel> levels = new HashMap<>();
		for (ConnectorSummary found : connectors.findSummariesWithAccessByKeys(sender.userId(), keys)) {
			access.levelOf(sender.userId(), found.rule()).ifPresent(level -> levels.put(found.key(), level));
		}
		return new DeleteExamination(keys.stream().filter(key -> !levels.containsKey(key)).toList(),
				keys.stream()
					.filter(key -> levels.containsKey(key) && !levels.get(key).contains(AccessLevel.DELETE))
					.toList());
	}

	/**
	 * @param withoutAccess the keys that no connector of the current tenant has, or that the sender has no access level
	 *                      on
	 * @param tooLow        the keys of the connectors that the sender has an access level on that is below
	 *                      {@link AccessLevel#DELETE}
	 */
	private record DeleteExamination(List<String> withoutAccess, List<String> tooLow) {

	}

	/**
	 * Deletes each secret that the deleted connector names, each also after a delete that fails: no connector names
	 * these secrets any more, so a failure leaves only a ciphertext that nothing reads. The warning has the connector
	 * key and the number of failures, and neither a secret ID nor the text of a failure, which can hold one.
	 */
	private void deleteSecretsOf(ConnectorDocument deleted, TenantId tenant) {
		List<String> secretIds = Stream
			.of(deleted.values().stream().map(StoredValue::secretId),
					Stream.ofNullable(deleted.proxy()).map(StoredProxy::passwordSecretId),
					sessionSecretIdsOf(deleted).stream())
			.flatMap(Function.identity())
			.filter(Objects::nonNull)
			.distinct()
			.toList();
		int failed = deleteAndCountFailures(tenant, secretIds);
		if (failed > 0) {
			log.warn("The connector " + deleted.id() + " is deleted, and core could not delete " + failed
					+ " of its secrets from the secret storage.");
		}
	}

	/**
	 * Deletes each secret, each also after a delete that fails.
	 *
	 * @return the number of secrets whose delete failed; the failure itself is not kept, because its text can hold a
	 *         secret ID
	 */
	private int deleteAndCountFailures(TenantId tenant, Collection<String> secretIds) {
		return SecretWrites.deleteCountingFailures(secrets, tenant, secretIds);
	}

	/**
	 * Lists the connectors of the OpenCelium user: the connectors that it owns, and each connector with an ACL entry
	 * for it or for each OpenCelium user. The tenant admin gets this list too, and not each connector of the tenant, see
	 * {@link #listAll}. The order is the order of the connector names, not case-sensitive, and then the order of the
	 * usernames of the owners for connector names that differ only in upper case and lower case. The list reads the
	 * fields of a list entry of each connector, not its values, and the usernames of the owners with 1 query, so that
	 * each username is the current one. A connector whose owner is no user of the current tenant is an entry without a
	 * username, after the entries with a username and the same name. Each entry has the access level that the access
	 * control gives the OpenCelium user, and a connector without an access level is no entry, so that the list never
	 * shows a connector that a read refuses.
	 *
	 * @param reader the OpenCelium user who lists
	 * @return the entries of the list; empty when the OpenCelium user has no connector
	 * @throws IllegalStateException when a stored ACL entry of a connector of the list is unreadable
	 */
	List<ConnectorListItem> list(UserPrincipal reader) {
		return itemsOf(reader, connectors.findListedSummariesOrderedByNameKey(reader.userId()));
	}

	/**
	 * Lists each connector of the current tenant, of each owner, also a connector without an ACL entry for the
	 * OpenCelium user, for the tenant admin, in the order and with the entries of {@link #list}. Each entry has the
	 * access level that the access control gives the OpenCelium user who lists, which is {@code admin} for the tenant
	 * admin. The endpoint lets no other OpenCelium user call it, and the access control would give another user no entry
	 * for a connector without an access level.
	 *
	 * @param reader the tenant admin who lists
	 * @return the entries for the connectors of the current tenant; empty when the tenant has none
	 * @throws IllegalStateException when a stored ACL entry of a connector of the tenant is unreadable
	 */
	List<ConnectorListItem> listAll(UserPrincipal reader) {
		return itemsOf(reader, connectors.findSummariesOrderedByNameKey());
	}

	/**
	 * The entries of a list from the summaries, which the database gives in the order of the name keys: the usernames of
	 * the owners with 1 query, and the access level of the reader on each connector from the access control. A summary
	 * without an access level for the reader gives no entry. Entries with 1 name key are in the order of the usernames
	 * of their owners. The entries without a username come last, in the order of the connector keys.
	 */
	private List<ConnectorListItem> itemsOf(UserPrincipal reader, List<ConnectorSummary> summaries) {
		if (summaries.isEmpty()) {
			return List.of();
		}
		Map<String, String> usernames = users
			.usernamesOf(summaries.stream().map(summary -> summary.rule().owner()).collect(Collectors.toSet()));
		Map<String, Long> invokerRevisions = currentInvokerRevisions(summaries);
		// The database orders by name key, so the connectors with 1 name key are next to each other; the map keeps
		// the order of the first connector of each name key.
		Map<String, List<ConnectorListItem>> byNameKey = new LinkedHashMap<>();
		for (ConnectorSummary summary : summaries) {
			access.levelOf(reader.userId(), summary.rule()).ifPresent(level -> {
				String username = usernames.get(summary.rule().owner());
				TestResult shown = shownTest(summary.test(), summary.testedInvokerRevision(),
						invokerRevisions.get(summary.invoker()));
				byNameKey.computeIfAbsent(summary.nameKey(), nameKey -> new ArrayList<>())
					.add(ConnectorListItem.of(summary, username, level, shown));
			});
		}
		return byNameKey.values()
			.stream()
			.flatMap(sameNameKey -> sameNameKey.stream()
				.sorted(Comparator.comparing(ConnectorListItem::owner,
						Comparator.nullsLast(Comparator.<String>naturalOrder()))
					.thenComparing(ConnectorListItem::key)))
			.toList();
	}

	/**
	 * The revision number now of each invoker of the summaries that have a stored result of a test, with 1 query for
	 * all of them, and no query when no summary has one.
	 */
	private Map<String, Long> currentInvokerRevisions(List<ConnectorSummary> summaries) {
		Set<String> invokerKeys = summaries.stream()
			.filter(summary -> summary.testedInvokerRevision() != null)
			.map(ConnectorSummary::invoker)
			.collect(Collectors.toSet());
		return invokerKeys.isEmpty() ? Map.of() : invokerItems.revisionsWithoutAccessLevel(invokerKeys);
	}

	/**
	 * The read form of a stored connector. The values follow the items that the invoker has now, and the stored values
	 * stay as they are.
	 */
	private ConnectorView viewOf(ConnectorDocument stored) {
		String username = users.usernamesOf(Set.of(stored.owner())).get(stored.owner());
		StoredValues storedValues = storedValuesOf(stored.values());
		ShownValues shown = values.show(invokerItems.itemsForConnectorRead(stored.invoker()), storedValues.texts(),
				storedValues.secretItems());
		Long invokerRevision = currentInvokerRevisionOf(stored);
		return new ConnectorView(stored.id(), stored.name(), stored.description(), stored.invoker(),
				stored.timeoutSeconds(), stored.tlsCertificateCheck(), ConnectorDocument.proxyOf(stored.proxy()),
				username, shown.values(), shown.missing(), stored.addresses(), testOf(stored, invokerRevision),
				sessionOf(stored, invokerRevision), stored.revision());
	}

	/** The stored values of a connector: the text of each public value and the item of each secret. */
	private static StoredValues storedValuesOf(List<StoredValue> stored) {
		Map<String, String> texts = new LinkedHashMap<>();
		Set<String> secretItems = new LinkedHashSet<>();
		for (StoredValue value : stored) {
			if (value.secretId() != null) {
				secretItems.add(value.item());
			}
			else if (value.text() != null) {
				texts.put(value.item(), value.text());
			}
		}
		return new StoredValues(texts, secretItems);
	}

	/**
	 * The connector as a test needs it. The supplier of the secrets reads them at each call, and zeroes the bytes. The
	 * supplier of the proxy password reads it at each call and gives the bytes to the caller, who zeroes them.
	 */
	private ConnectorForTest forTest(ConnectorDocument stored, TenantId tenant) {
		Map<String, String> secretIdsByItem = secretIdsByItem(stored.values());
		String proxyPasswordId = storedProxySecretId(stored);
		// Not Set.copyOf: an OpenCelium user can choose many hosts with 1 hash code, and only a HashSet stays fast then.
		Set<String> addresses = new HashSet<>(stored.addresses());
		return new ConnectorForTest(stored.id(), stored.invoker(), stored.timeoutSeconds(),
				stored.tlsCertificateCheck(), storedValuesOf(stored.values()), addresses, stored.revision(),
				() -> SecretReads.texts(secrets, tenant, secretIdsByItem), ConnectorDocument.proxyOf(stored.proxy()),
				() -> proxyPasswordId == null ? null : secrets.read(new SecretReference(tenant, proxyPasswordId)));
	}

	/** A connector from before the accepted addresses or before the proxy does not have the field. */
	private static ConnectorForRun forRun(Document fields) {
		TenantId tenant = TenantId.of(fields.getString(ConnectorDocument.TENANT_ID));
		List<StoredValue> stored = StoredValue.listOf(fields);
		Map<String, SecretReference> secrets = new HashMap<>();
		secretIdsByItem(stored).forEach((item, secretId) -> secrets.put(item, new SecretReference(tenant, secretId)));
		StoredProxy proxy = StoredProxy.of(fields);
		SecretReference proxyPassword = proxy == null || proxy.passwordSecretId() == null ? null
				: new SecretReference(tenant, proxy.passwordSecretId());
		return new ConnectorForRun(fields.getString(ConnectorDocument.ID),
				fields.getInteger(ConnectorDocument.TIMEOUT_SECONDS),
				fields.getBoolean(ConnectorDocument.TLS_CERTIFICATE_CHECK), storedValuesOf(stored),
				fields.getList(ConnectorDocument.ADDRESSES, String.class, List.of()),
				ConnectorDocument.proxyOf(proxy), secrets, proxyPassword);
	}

	/** The secret ID of each value in the secret storage, by item name. */
	private static Map<String, String> secretIdsByItem(List<StoredValue> stored) {
		Map<String, String> secretIdsByItem = new LinkedHashMap<>();
		stored.stream()
			.filter(value -> value.secretId() != null)
			.forEach(value -> secretIdsByItem.put(value.item(), value.secretId()));
		return secretIdsByItem;
	}

	/**
	 * The revision number of the invoker of the stored connector now, for the result of the last test and the connector
	 * session, which count only while the invoker has the revision number that it had then. A connector with neither
	 * needs no read of the invoker.
	 *
	 * @return the revision number; {@code null} when no invoker of the current tenant has the key, and for a connector
	 *         without a result and without a connector session
	 */
	private Long currentInvokerRevisionOf(ConnectorDocument stored) {
		if (stored.test() == null && stored.session() == null) {
			return null;
		}
		return invokerItems.revisionsWithoutAccessLevel(Set.of(stored.invoker())).get(stored.invoker());
	}

	/**
	 * The result of the last test of the stored connector as the read shows it: the stored result while the invoker has
	 * the revision number that it had at the start of that test, and else {@link TestResult#NOT_TESTED}.
	 *
	 * @param invokerRevision the revision number of the invoker now, as {@link #currentInvokerRevisionOf} gives it
	 */
	private static TestResult testOf(ConnectorDocument stored, Long invokerRevision) {
		ConnectorDocument.StoredTest test = stored.test();
		if (test == null) {
			return TestResult.NOT_TESTED;
		}
		return shownTest(test.toResult(), test.invokerRevision(), invokerRevision);
	}

	/**
	 * The connector session of the stored connector as the read shows it: {@code active} with the first end of a
	 * lifetime while the invoker has the revision number that it had when core kept the values and a value has not
	 * ended, and else {@code none}.
	 *
	 * @param invokerRevision the revision number of the invoker now, as {@link #currentInvokerRevisionOf} gives it
	 */
	private SessionState sessionOf(ConnectorDocument stored, Long invokerRevision) {
		return StoredSession.validEnds(stored.session(), invokerRevision, clock.instant())
			.values()
			.stream()
			.min(Comparator.naturalOrder())
			.map(SessionState::active)
			.orElse(SessionState.NONE);
	}

	/**
	 * The stored result of a test, only while the invoker is as it was at the start of that test.
	 *
	 * @param stored                the stored result of the last test
	 * @param testedInvokerRevision the revision number of the invoker at the start of that test; {@code null} for no
	 *                              stored result
	 * @param invokerRevision       the revision number of the invoker now; {@code null} when no invoker of the current
	 *                              tenant has the invoker key of the connector
	 * @return the stored result when both revision numbers are the same; else {@link TestResult#NOT_TESTED}
	 */
	private static TestResult shownTest(TestResult stored, Long testedInvokerRevision, Long invokerRevision) {
		return testedInvokerRevision != null && testedInvokerRevision.equals(invokerRevision) ? stored
				: TestResult.NOT_TESTED;
	}

	/**
	 * Writes the new secrets, then the connector, and then deletes the old secrets that the connector no longer names.
	 * The usernames are read before the first write, so a failure of the lookup leaves nothing behind.
	 *
	 * @param proxy the connector proxy after the change; {@code null} when the change keeps the stored one
	 */
	private ValuesChangeResult writeChange(UserPrincipal sender, ConnectorDocument stored, InvokerParts invoker,
			ValueChange.Accepted accepted, boolean tlsCertificateCheck, boolean tlsTurnedOff, ProxyChange proxy) {
		Map<String, String> usernames = users.usernamesOf(Set.copyOf(List.of(stored.owner(), sender.userId())));
		String ownerUsername = usernames.get(stored.owner());
		String senderUsername = usernames.get(sender.userId());
		if (tlsTurnedOff && senderUsername == null) {
			throw new IllegalStateException("The sender of the change is no user of the current tenant.");
		}
		Map<String, String> secretIdsByItem = secretIdsByItem(stored.values());
		List<SecretReference> written = new ArrayList<>();
		StoredProxy changedProxy = null;
		Optional<ConnectorDocument> before;
		try {
			List<StoredValue> changed = new ArrayList<>();
			accepted.publicValues().forEach((item, text) -> changed.add(new StoredValue(item, text, null)));
			accepted.keptSecrets().forEach(item -> changed.add(new StoredValue(item, null, secretIdsByItem.get(item))));
			accepted.newSecrets().forEach((item, value) -> {
				SecretReference reference = storeSecret(sender.tenantId(), value);
				written.add(reference);
				changed.add(new StoredValue(item, null, reference.id()));
			});
			if (proxy != null) {
				changedProxy = storedProxyOf(proxy, storedProxySecretId(stored), sender.tenantId(), written);
			}
			before = connectors.updateValues(sender.userId(), stored.id(), stored.revision(), changed,
					tlsCertificateCheck, accepted.addresses(), changedProxy, stored.owner(),
					accepted.givesEachKeptCredential());
		}
		catch (RuntimeException failure) {
			try {
				deleteSecrets(written);
			}
			catch (RuntimeException cleanup) {
				failure.addSuppressed(cleanup);
			}
			throw failure;
		}
		if (before.isEmpty()) {
			deleteSecrets(written);
			// Throws when the access level of the sender dropped below edit after the read.
			return findWithLevel(sender.userId(), stored.id(), AccessLevel.EDIT).isPresent()
					? new ValuesChangeResult.RevisionMismatch() : new ValuesChangeResult.NotFound();
		}
		if (tlsTurnedOff) {
			log.warn("The OpenCelium user " + TerminalText.printable(senderUsername)
					+ " turned off the TLS certificate check of the connector " + stored.id() + " with the name \""
					+ quotable(stored.name()) + "\" of the OpenCelium user "
					+ (ownerUsername == null ? GONE_USERNAME : TerminalText.printable(ownerUsername))
					+ ": it does not check the TLS certificate of the external system now.");
		}
		List<String> replaced = replacedSecrets(stored, secretIdsByItem, accepted.keptSecrets(), changedProxy);
		replaced.addAll(sessionSecretIdsOf(before.get()));
		deleteReplacedSecrets(stored, replaced, sender.tenantId());
		return new ValuesChangeResult.Changed(changedForm(stored, ownerUsername, invoker, accepted,
				tlsCertificateCheck, changedProxy == null ? stored.proxy() : changedProxy));
	}

	/**
	 * The secret ID of each stored secret that the change does not keep: the secret of each item that the change does
	 * not keep, and the secret of the stored proxy password when the change gives a proxy that does not keep it. The
	 * list is new, so the caller can add to it.
	 */
	private static List<String> replacedSecrets(ConnectorDocument stored, Map<String, String> secretIdsByItem,
			Set<String> keptItems, StoredProxy changedProxy) {
		List<String> replaced = new ArrayList<>(secretIdsByItem.entrySet()
			.stream()
			.filter(secret -> !keptItems.contains(secret.getKey()))
			.map(Map.Entry::getValue)
			.toList());
		String storedPasswordId = storedProxySecretId(stored);
		if (changedProxy != null && storedPasswordId != null
				&& !storedPasswordId.equals(changedProxy.passwordSecretId())) {
			replaced.add(storedPasswordId);
		}
		return replaced;
	}

	/**
	 * Deletes each replaced or removed secret, each also after a delete that fails: the connector no longer names these
	 * secrets, so a failure leaves only a ciphertext that nothing reads. The warning has the connector key and the
	 * number of failures, and neither a secret ID nor the text of a failure, which can hold one.
	 */
	private void deleteReplacedSecrets(ConnectorDocument stored, List<String> replaced, TenantId tenant) {
		int failed = deleteAndCountFailures(tenant, replaced);
		if (failed > 0) {
			log.warn("The connector " + stored.id() + " has the new values, and core could not delete " + failed
					+ " of its old secrets from the secret storage.");
		}
	}

	/**
	 * The read form of the connector after the change: the public values as they are and {@code ****} for each value in
	 * the secret storage, with the next revision number and no result of a test, as the update removed it. A change
	 * that obeys the value rules leaves no item missing.
	 *
	 * @param proxy the stored proxy after the change
	 */
	private ConnectorView changedForm(ConnectorDocument stored, String username, InvokerParts invoker,
			ValueChange.Accepted accepted, boolean tlsCertificateCheck, StoredProxy proxy) {
		Set<String> secretItems = new LinkedHashSet<>(accepted.keptSecrets());
		secretItems.addAll(accepted.newSecrets().keySet());
		ShownValues shown = values.show(invoker.items(), accepted.publicValues(), secretItems);
		return new ConnectorView(stored.id(), stored.name(), stored.description(), stored.invoker(),
				stored.timeoutSeconds(), tlsCertificateCheck, ConnectorDocument.proxyOf(proxy), username,
				shown.values(), shown.missing(), accepted.addresses(), TestResult.NOT_TESTED, stored.revision() + 1);
	}

	/**
	 * Writes the secrets, then the connector with its accepted addresses, and gives the read form of the new connector.
	 */
	private MakeResult keep(UserPrincipal owner, BodyTable.Examined table, ValueCheck.Accepted accepted,
			List<String> addresses) {
		String username = users.usernamesOf(Set.of(owner.userId())).get(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		String key = newKey();
		List<SecretReference> written = new ArrayList<>();
		StoredProxy proxy;
		boolean inserted;
		try {
			List<StoredValue> stored = new ArrayList<>();
			accepted.publicValues().forEach((item, text) -> stored.add(new StoredValue(item, text, null)));
			accepted.protectedValues().forEach((item, value) -> {
				SecretReference reference = storeSecret(owner.tenantId(), value);
				written.add(reference);
				stored.add(new StoredValue(item, null, reference.id()));
			});
			proxy = storedProxyOf(table.proxy(), null, owner.tenantId(), written);
			inserted = insert(new ConnectorDocument(key, owner.tenantId().value(), owner.userId(), table.name(),
					ConnectorDocument.nameKeyOf(table.name()), table.description(), table.invoker(),
					table.timeoutSeconds(), table.tlsCertificateCheck(), proxy, stored, addresses, null, List.of(),
					FIRST_REVISION));
		}
		catch (RuntimeException failure) {
			try {
				deleteSecrets(written);
			}
			catch (RuntimeException cleanup) {
				failure.addSuppressed(cleanup);
			}
			throw failure;
		}
		if (!inserted) {
			deleteSecrets(written);
			return new MakeResult.NameInUse();
		}
		if (!table.tlsCertificateCheck()) {
			log.warn("The connector " + key + " with the name \"" + quotable(table.name())
					+ "\" of the OpenCelium user " + TerminalText.printable(username)
					+ " does not check the TLS certificate of the external system.");
		}
		return new MakeResult.Made(
				readForm(key, username, table, accepted, addresses, ConnectorDocument.proxyOf(proxy)));
	}

	/**
	 * The stored proxy of a connector after a make or a change. A new proxy password is written as 1 secret of the
	 * tenant, which the list of written secrets gets, so that the caller deletes it when the connector write is not
	 * successful. A change that keeps the proxy password gets the secret ID of the stored one.
	 *
	 * @param proxy          the connector proxy after the operation, as the rules of the field accepted it
	 * @param storedSecretId the secret ID of the stored proxy password; {@code null} for a make and for a connector
	 *                       without one
	 * @param written        the secrets that the operation wrote so far
	 */
	private StoredProxy storedProxyOf(ProxyChange proxy, String storedSecretId, TenantId tenant,
			List<SecretReference> written) {
		String passwordSecretId = null;
		if (proxy.newPassword() != null) {
			SecretReference reference = storeSecret(tenant, proxy.newPassword());
			written.add(reference);
			passwordSecretId = reference.id();
		}
		else if (proxy.keepPassword()) {
			passwordSecretId = storedSecretId;
		}
		return new StoredProxy(proxy.mode().text(), proxy.url(), proxy.username(), passwordSecretId);
	}

	/** @return the secret ID of the proxy password of the stored connector; {@code null} when it has none */
	private static String storedProxySecretId(ConnectorDocument stored) {
		return stored.proxy() == null ? null : stored.proxy().passwordSecretId();
	}

	/** @return {@code false} when the owner has a connector with the name key already; nothing is inserted then */
	private boolean insert(ConnectorDocument connector) {
		try {
			connectors.insert(connector);
			return true;
		}
		catch (DuplicateKeyException inUse) {
			return false;
		}
	}

	/**
	 * The text for a name inside the quotes of a log line: each control character and each quote is {@code ?}, the
	 * replacement of {@link TerminalText#printable}.
	 */
	private static String quotable(String name) {
		return TerminalText.printable(name).replace('"', '?');
	}

	/** The bytes of the value are zeroed after the write, whether the write succeeds or fails. */
	private SecretReference storeSecret(TenantId tenant, String value) {
		return SecretWrites.store(secrets, tenant, value);
	}

	/**
	 * Deletes each secret, also after a delete that fails, so that 1 failure leaves no other new secret behind.
	 *
	 * @throws RuntimeException the first failure, with the later failures as suppressed exceptions
	 */
	private void deleteSecrets(List<SecretReference> references) {
		SecretWrites.deleteAll(secrets, references);
	}

	/**
	 * Each stored public value, and {@code ****} for each protected item: the form shows no protected value. The proxy
	 * is the stored one, which holds no proxy password.
	 */
	private static ConnectorView readForm(String key, String username, BodyTable.Examined table,
			ValueCheck.Accepted accepted, List<String> addresses, ConnectorProxy proxy) {
		Map<String, String> shown = new LinkedHashMap<>(accepted.publicValues());
		accepted.protectedValues().keySet().forEach(item -> shown.put(item, ConnectorValues.MASK));
		return new ConnectorView(key, table.name(), table.description(), table.invoker(), table.timeoutSeconds(),
				table.tlsCertificateCheck(), proxy, username, shown, List.of(), addresses, TestResult.NOT_TESTED,
				FIRST_REVISION);
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
