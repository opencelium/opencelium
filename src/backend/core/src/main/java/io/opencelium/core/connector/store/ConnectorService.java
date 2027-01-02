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
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.text.TerminalText;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.authz.StoredAclMapping;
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
import io.opencelium.core.connector.values.Acceptance;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.ShownValues;
import io.opencelium.core.connector.values.StoredValues;
import io.opencelium.core.connector.values.ValueChange;
import io.opencelium.core.connector.values.ValueCheck;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.connector.variables.ConnectionFields;
import io.opencelium.core.connector.variables.ConnectorReferences;
import io.opencelium.core.connector.variables.FillResult;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.proxy.ProxyMode;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.user.UsernameLookup;

@Service
public final class ConnectorService implements SharedResource {

	private static final Log log = LogFactory.getLog(ConnectorService.class);

	private static final long FIRST_REVISION = 1;

	private static final int KEY_BYTES = 16;

	/** A connector key gives no access, but nobody must be able to calculate the next one from it. */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private static final String GONE_USERNAME = "(no longer a user)";

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final ConnectorReferences references;

	private final SecretProvider secrets;

	private final ConnectorRepository connectors;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final Clock clock;

	ConnectorService(InvokerItems invokerItems, ConnectorValues values, ConnectorReferences references,
			SecretProvider secrets, ConnectorRepository connectors, UsernameLookup users, ResourceAccess access,
			Clock clock) {
		this.invokerItems = invokerItems;
		this.values = values;
		this.references = references;
		this.secrets = secrets;
		this.connectors = connectors;
		this.users = users;
		this.access = access;
		this.clock = clock;
	}

	MakeResult make(UserPrincipal owner, MakeBody body) {
		BodyTable.Examined table = BodyTable.examine(body);
		ValueCheck check = null;
		FillResult fill = null;
		InvokerParts invoker = null;
		if (table.invoker() != null) {
			Optional<InvokerParts> found = invokerItems.partsForView(owner, table.invoker());
			if (found.isEmpty()) {
				return new MakeResult.InvokerNotFound(table.invoker());
			}
			invoker = found.get();
			if (table.values() != null) {
				check = values.check(invoker.items(), table.values());
				fill = references.fill(owner, invoker.items(),
						values.textsAfterMake(invoker.items(), table.values()));
			}
		}
		if (check instanceof ValueCheck.Accepted accepted && fill instanceof FillResult.Filled filled
				&& table.errors().isEmpty()) {
			Acceptance acceptance = values.acceptanceAtTheMake(invoker, filled.publicTexts());
			List<ValueError> protectionErrors = filled.protectionErrors(
					new ConnectionFields(table.tlsCertificateCheck(), table.proxy().mode(), acceptance.addresses()));
			return protectionErrors.isEmpty() ? keep(owner, table, accepted, acceptance)
					: new MakeResult.Invalid(List.of(), protectionErrors);
		}
		List<ValueError> itemErrors = new ArrayList<>();
		if (check instanceof ValueCheck.Refused refused) {
			itemErrors.addAll(refused.errors());
		}
		if (fill instanceof FillResult.Refused refused) {
			itemErrors.addAll(refused.errors());
		}
		return new MakeResult.Invalid(table.errors(), itemErrors);
	}

	Optional<ConnectorView> read(UserPrincipal reader, String key) {
		return findWithLevel(reader.userId(), key, AccessLevel.VIEW).map(this::viewOf);
	}

	public Optional<ConnectorView> readForChange(UserPrincipal sender, String key) {
		return findForActiveSender(sender, key, AccessLevel.EDIT).map(this::viewOf);
	}

	/**
	 * {@code storedTimeoutSeconds} must come from the same read as {@code revision}: while the revision number is the
	 * stored one, the time limit is too.
	 */
	public FieldsChangeResult changeFields(UserPrincipal sender, String key, long revision, ConnectorFields fields,
			int storedTimeoutSeconds) {
		// Again: the condition of the write examines the access level, but not a lock of the sender.
		if (findForActiveSender(sender, key, AccessLevel.EDIT).isEmpty()) {
			return new FieldsChangeResult.NotFound();
		}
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
		return findWithLevel(sender.userId(), key, AccessLevel.EDIT).isPresent()
				? new FieldsChangeResult.RevisionMismatch() : new FieldsChangeResult.NotFound();
	}

	/** {@code proxy} is {@code null} when the stored proxy stays. */
	public ValuesChangeResult changeValues(UserPrincipal sender, String key, long revision, Map<String, ?> body,
			boolean tlsCertificateCheck, boolean acceptAddresses, ProxyChange proxy) {
		Optional<ConnectorDocument> found = findForActiveSender(sender, key, AccessLevel.EDIT);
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
		ProxyMode proxyMode = proxy == null ? ConnectorDocument.proxyOf(stored.proxy()).mode() : proxy.mode();
		StoredValues storedValues = storedValuesOf(stored.values());
		List<InvokerItem> items = invoker.get().items();
		ValueChange change = switch (references.fill(sender, items,
				values.textsAfterChange(items, storedValues, body))) {
			case FillResult.Refused refused -> new ValueChange.Refused(Stream
				.concat(values.changeErrors(items, storedValues, body).stream(), refused.errors().stream())
				.toList());
			case FillResult.Filled filled -> examineProtection(filled, tlsCertificateCheck, proxyMode,
					values.change(invoker.get(), storedValues, stored.addresses(), body, controls,
							tlsTurnedOff || otherProxy, acceptAddresses, filled.publicTexts()));
		};
		return switch (change) {
			case ValueChange.Refused refused -> new ValuesChangeResult.Invalid(refused.errors());
			case ValueChange.Accepted accepted -> writeChange(sender, stored, invoker.get(), accepted,
					tlsCertificateCheck, tlsTurnedOff, proxy);
		};
	}

	private static ValueChange examineProtection(FillResult.Filled filled, boolean tlsCertificateCheck,
			ProxyMode proxyMode, ValueChange change) {
		if (!(change instanceof ValueChange.Accepted accepted)) {
			return change;
		}
		List<ValueError> errors = filled
			.protectionErrors(new ConnectionFields(tlsCertificateCheck, proxyMode, accepted.addresses()));
		return errors.isEmpty() ? accepted : new ValueChange.Refused(errors);
	}

	public boolean delete(UserPrincipal sender, String key) {
		Optional<ConnectorDocument> deleted = connectors.findOwnerForDelete(sender.userId(), key).flatMap(owner -> {
			access.requireActiveSenderForOwners(sender.userId(), List.of(owner));
			return connectors.deleteWithAccessByKey(sender.userId(), key);
		});
		if (deleted.isEmpty()) {
			// Only for its exception: an access level below delete must not get the answer for an unknown key.
			findWithLevel(sender.userId(), key, AccessLevel.DELETE);
			return false;
		}
		deleteSecretsOf(deleted.get(), sender.tenantId());
		return true;
	}

	public List<String> deleteMany(UserPrincipal sender, Collection<String> keys) {
		List<String> distinct = List.copyOf(new LinkedHashSet<>(keys));
		DeleteExamination examined = examineDelete(sender, distinct);
		if (!examined.withoutAccess().isEmpty()) {
			return examined.withoutAccess();
		}
		if (!examined.tooLow().isEmpty()) {
			throw new ResourceAccessDeniedException(examined.tooLow());
		}
		access.requireActiveSenderForOwners(sender.userId(), examined.owners());
		for (String key : distinct) {
			connectors.deleteWithAccessByKey(sender.userId(), key)
				.ifPresent(deleted -> deleteSecretsOf(deleted, sender.tenantId()));
		}
		return List.of();
	}

	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return connectors.findStoredAccessByKey(key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), AccessLevel.ADMIN).isPresent());
	}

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

	public boolean invokerOpenTo(UserPrincipal sender, String invokerKey) {
		return invokerItems.itemsForView(sender.userId(), invokerKey).isPresent();
	}

	public Optional<ConnectorForTest> readForTest(UserPrincipal sender, String key) {
		return findForActiveSender(sender, key, AccessLevel.EXECUTE).map(stored -> forTest(stored, sender.tenantId()));
	}

	/**
	 * Examines no access: give only the secrets that the access level of the connector owner permits, and only after the
	 * address of the request is accepted.
	 */
	public Map<String, String> readSecretsForTest(Map<String, SecretReference> secretsByItem) {
		return SecretReads.texts(secrets, secretsByItem);
	}

	/** {@code valueIds} must be those of the values that the test sent: a new value can come during the test. */
	public boolean keepTestResult(UserPrincipal sender, ConnectorForTest tested, TestResult result,
			long invokerRevision, Map<String, String> valueIds) {
		return connectors.updateTest(sender.userId(), tested.key(), tested.revision(),
				ConnectorDocument.StoredTest.of(result, invokerRevision, valueIds));
	}

	public Set<String> keysWithExecute(UserPrincipal sender, Collection<String> keys) {
		return connectors.findKeysWithExecuteIn(sender.userId(), keys);
	}

	public Map<String, String> invokerKeysWithExecute(UserPrincipal sender, Collection<String> keys) {
		return connectors.findInvokerKeysWithExecuteIn(sender.userId(), keys);
	}

	public Map<String, String> invokerKeysWithView(UserPrincipal sender, Collection<String> keys) {
		return connectors.findInvokerKeysWithViewIn(sender.userId(), keys);
	}

	public Map<String, String> invokerKeysForRun(RunOwner owner, Collection<String> keys) {
		return connectors.findInvokerKeysByAccess(keys, usableBy(owner));
	}

	/** By the owner of the connector, whose access level on a global variable counts. */
	public Map<String, Set<String>> globalVariablesForRun(RunOwner owner, Collection<String> keys) {
		return connectors.findGlobalVariablesByAccess(keys, usableBy(owner));
	}

	/**
	 * Examines no access: give only the keys that {@link #invokerKeysForRun} gave for the same run. The values of all
	 * connectors together can be too large for the memory, so the action must limit what it keeps.
	 */
	public void forEachForRun(Collection<String> keys, Consumer<ConnectorForRun> action) {
		connectors.forEachRunFields(keys, fields -> action.accept(forRun(fields)));
	}

	private static Predicate<AccessRule> usableBy(RunOwner owner) {
		return rule -> owner.levelOf(rule).filter(level -> level.contains(AccessLevel.EXECUTE)).isPresent();
	}

	private static List<String> sessionSecretIdsOf(ConnectorDocument stored) {
		return stored.session() == null ? List.of() : stored.session().secretIds();
	}

	private Optional<ConnectorDocument> findForActiveSender(UserPrincipal sender, String key, AccessLevel needed) {
		Optional<ConnectorDocument> found = findWithLevel(sender.userId(), key, needed);
		found.ifPresent(stored -> access.requireActiveSender(sender.userId(), ruleOf(stored)));
		return found;
	}

	private Optional<ConnectorDocument> findWithLevel(String userId, String key, AccessLevel needed) {
		return connectors.findWithAccessByKey(userId, key)
			.filter(stored -> access.require(userId, ruleOf(stored), needed).isPresent());
	}

	static AccessRule ruleOf(ConnectorDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	private DeleteExamination examineDelete(UserPrincipal sender, List<String> keys) {
		Map<String, AccessLevel> levels = new HashMap<>();
		Set<String> owners = new HashSet<>();
		for (ConnectorSummary found : connectors.findSummariesWithAccessByKeys(sender.userId(), keys)) {
			access.levelOf(sender.userId(), found.rule()).ifPresent(level -> levels.put(found.key(), level));
			owners.add(found.rule().owner());
		}
		return new DeleteExamination(keys.stream().filter(key -> !levels.containsKey(key)).toList(),
				keys.stream()
					.filter(key -> levels.containsKey(key) && !levels.get(key).contains(AccessLevel.DELETE))
					.toList(),
				owners);
	}

	private record DeleteExamination(List<String> withoutAccess, List<String> tooLow, Set<String> owners) {

	}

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

	private int deleteAndCountFailures(TenantId tenant, Collection<String> secretIds) {
		return SecretWrites.deleteCountingFailures(secrets, tenant, secretIds);
	}

	List<ConnectorListItem> list(UserPrincipal reader) {
		return itemsOf(reader, connectors.findListedSummariesOrderedByNameKey(reader.userId()));
	}

	List<ConnectorListItem> listAll(UserPrincipal reader) {
		return itemsOf(reader, connectors.findSummariesOrderedByNameKey());
	}

	private List<ConnectorListItem> itemsOf(UserPrincipal reader, List<ConnectorSummary> summaries) {
		if (summaries.isEmpty()) {
			return List.of();
		}
		Map<String, String> usernames = users
			.usernamesOf(summaries.stream().map(summary -> summary.rule().owner()).collect(Collectors.toSet()));
		Map<String, Long> invokerRevisions = currentInvokerRevisions(summaries);
		Map<String, String> valueIds = currentValueIds(summaries);
		Map<String, List<ConnectorListItem>> byNameKey = new LinkedHashMap<>();
		for (ConnectorSummary summary : summaries) {
			access.levelOf(reader.userId(), summary.rule()).ifPresent(level -> {
				String username = usernames.get(summary.rule().owner());
				TestResult shown = summary.resultFor(invokerRevisions.get(summary.invoker()), valueIds);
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

	private Map<String, Long> currentInvokerRevisions(List<ConnectorSummary> summaries) {
		Set<String> invokerKeys = summaries.stream()
			.filter(summary -> summary.test() != null)
			.map(ConnectorSummary::invoker)
			.collect(Collectors.toSet());
		return invokerKeys.isEmpty() ? Map.of() : invokerItems.revisionsWithoutAccessLevel(invokerKeys);
	}

	private Map<String, String> currentValueIds(List<ConnectorSummary> summaries) {
		return references.valueIdsWithoutAccessLevel(summaries.stream()
			.filter(summary -> summary.test() != null)
			.flatMap(summary -> summary.globalVariables().stream())
			.collect(Collectors.toSet()));
	}

	private ConnectorView viewOf(ConnectorDocument stored) {
		String username = users.usernamesOf(Set.of(stored.owner())).get(stored.owner());
		StoredValues storedValues = storedValuesOf(stored.values());
		ShownValues shown = values.show(invokerItems.itemsForConnectorRead(stored.invoker()), storedValues.texts(),
				storedValues.secretItems());
		Long invokerRevision = currentInvokerRevisionOf(stored);
		Map<String, String> valueIds = currentValueIdsOf(stored);
		return new ConnectorView(stored.id(), stored.name(), stored.description(), stored.invoker(),
				stored.timeoutSeconds(), stored.tlsCertificateCheck(), ConnectorDocument.proxyOf(stored.proxy()),
				stored.limits(), username, shown.values(), shown.missing(), stored.addresses(),
				testOf(stored, invokerRevision, valueIds), sessionOf(stored, invokerRevision, valueIds),
				stored.revision());
	}

	static StoredValues storedValuesOf(List<StoredValue> stored) {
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

	private ConnectorForTest forTest(ConnectorDocument stored, TenantId tenant) {
		Map<String, SecretReference> secretsByItem = secretsByItem(stored.values(), tenant);
		String proxyPasswordId = storedProxySecretId(stored);
		// Not Set.copyOf: it is very slow with many hosts of 1 hash code, which an OpenCelium user can choose.
		Set<String> addresses = new HashSet<>(stored.addresses());
		return new ConnectorForTest(stored.id(), stored.owner(), stored.invoker(), stored.timeoutSeconds(),
				stored.tlsCertificateCheck(), storedValuesOf(stored.values()), Set.copyOf(stored.globalVariables()),
				addresses, stored.revision(), () -> SecretReads.texts(secrets, secretsByItem),
				ConnectorDocument.proxyOf(stored.proxy()),
				() -> proxyPasswordId == null ? null : secrets.read(new SecretReference(tenant, proxyPasswordId)));
	}

	private static ConnectorForRun forRun(Document fields) {
		TenantId tenant = TenantId.of(fields.getString(ConnectorDocument.TENANT_ID));
		List<StoredValue> stored = StoredValue.listOf(fields);
		StoredProxy proxy = StoredProxy.of(fields);
		SecretReference proxyPassword = proxy == null || proxy.passwordSecretId() == null ? null
				: new SecretReference(tenant, proxy.passwordSecretId());
		return new ConnectorForRun(fields.getString(ConnectorDocument.ID), fields.getString(ConnectorDocument.OWNER),
				fields.getInteger(ConnectorDocument.TIMEOUT_SECONDS),
				fields.getBoolean(ConnectorDocument.TLS_CERTIFICATE_CHECK), storedValuesOf(stored),
				fields.getList(ConnectorDocument.ADDRESSES, String.class, List.of()),
				ConnectorDocument.proxyOf(proxy), secretsByItem(stored, tenant), proxyPassword,
				ConnectorDocument.limitsOf(fields));
	}

	private static Map<String, SecretReference> secretsByItem(List<StoredValue> stored, TenantId tenant) {
		Map<String, SecretReference> secretsByItem = new LinkedHashMap<>();
		secretIdsByItem(stored)
			.forEach((item, secretId) -> secretsByItem.put(item, new SecretReference(tenant, secretId)));
		return secretsByItem;
	}

	private static Map<String, String> secretIdsByItem(List<StoredValue> stored) {
		Map<String, String> secretIdsByItem = new LinkedHashMap<>();
		stored.stream()
			.filter(value -> value.secretId() != null)
			.forEach(value -> secretIdsByItem.put(value.item(), value.secretId()));
		return secretIdsByItem;
	}

	private Long currentInvokerRevisionOf(ConnectorDocument stored) {
		if (stored.test() == null && stored.session() == null) {
			return null;
		}
		return invokerItems.revisionsWithoutAccessLevel(Set.of(stored.invoker())).get(stored.invoker());
	}

	private Map<String, String> currentValueIdsOf(ConnectorDocument stored) {
		if (stored.test() == null && stored.session() == null) {
			return Map.of();
		}
		return references.valueIdsWithoutAccessLevel(Set.copyOf(stored.globalVariables()));
	}

	private static TestResult testOf(ConnectorDocument stored, @Nullable Long invokerRevision,
			Map<String, String> valueIds) {
		return stored.test() == null ? TestResult.NOT_TESTED : stored.test().resultFor(invokerRevision, valueIds);
	}

	private SessionState sessionOf(ConnectorDocument stored, @Nullable Long invokerRevision,
			Map<String, String> valueIds) {
		return StoredSession.validEnds(stored.session(), invokerRevision, valueIds, clock.instant())
			.values()
			.stream()
			.min(Comparator.naturalOrder())
			.map(SessionState::active)
			.orElse(SessionState.NONE);
	}

	/**
	 * The new secrets come before the update, and the replaced ones go after it: the connector must never name a secret
	 * that is gone.
	 */
	private ValuesChangeResult writeChange(UserPrincipal sender, ConnectorDocument stored, InvokerParts invoker,
			ValueChange.Accepted accepted, boolean tlsCertificateCheck, boolean tlsTurnedOff, ProxyChange proxy) {
		// Before the first write, so that a failure here leaves no new secret behind.
		Map<String, String> usernames = users.usernamesOf(Set.copyOf(List.of(stored.owner(), sender.userId())));
		String ownerUsername = usernames.get(stored.owner());
		String senderUsername = usernames.get(sender.userId());
		if (tlsTurnedOff && senderUsername == null) {
			throw new IllegalStateException("The sender of the change is no user of the current tenant.");
		}
		Map<String, String> secretIdsByItem = secretIdsByItem(stored.values());
		List<SecretReference> written = new ArrayList<>();
		List<StoredValue> changed = new ArrayList<>();
		StoredProxy changedProxy = null;
		try {
			accepted.storedTexts().forEach((item, text) -> changed.add(new StoredValue(item, text, null)));
			accepted.keptSecrets().forEach(item -> changed.add(new StoredValue(item, null, secretIdsByItem.get(item))));
			accepted.newSecrets().forEach((item, value) -> {
				SecretReference reference = storeSecret(sender.tenantId(), value);
				written.add(reference);
				changed.add(new StoredValue(item, null, reference.id()));
			});
			if (proxy != null) {
				changedProxy = storedProxyOf(proxy, storedProxySecretId(stored), sender.tenantId(), written);
			}
			// Again: a body can give many new secrets, and the lock can come while core writes them.
			access.requireActiveSender(sender.userId(), ruleOf(stored));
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
		// Not in the try above: after an error the database can have applied the write that names the new secrets.
		Optional<ConnectorDocument> before = connectors.updateValues(sender.userId(), stored.id(), stored.revision(),
				changed, tlsCertificateCheck, accepted.addresses(),
				new ConnectorRepository.ReplacedParts(changedProxy, accepted.urlFingerprints()), stored.owner(),
				accepted.givesEachKeptCredential());
		if (before.isEmpty()) {
			deleteSecrets(written);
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
		// Of the connector as the update found it: a test can have kept other values after the read of this change.
		replaced.addAll(sessionSecretIdsOf(before.get()));
		deleteReplacedSecrets(stored, replaced, sender.tenantId());
		return new ValuesChangeResult.Changed(changedForm(stored, ownerUsername, invoker, accepted,
				tlsCertificateCheck, changedProxy == null ? stored.proxy() : changedProxy));
	}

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

	private void deleteReplacedSecrets(ConnectorDocument stored, List<String> replaced, TenantId tenant) {
		int failed = deleteAndCountFailures(tenant, replaced);
		if (failed > 0) {
			log.warn("The connector " + stored.id() + " has the new values, and core could not delete " + failed
					+ " of its old secrets from the secret storage.");
		}
	}

	private ConnectorView changedForm(ConnectorDocument stored, String username, InvokerParts invoker,
			ValueChange.Accepted accepted, boolean tlsCertificateCheck, StoredProxy proxy) {
		Set<String> secretItems = new LinkedHashSet<>(accepted.keptSecrets());
		secretItems.addAll(accepted.newSecrets().keySet());
		ShownValues shown = values.show(invoker.items(), accepted.storedTexts(), secretItems);
		return new ConnectorView(stored.id(), stored.name(), stored.description(), stored.invoker(),
				stored.timeoutSeconds(), tlsCertificateCheck, ConnectorDocument.proxyOf(proxy), stored.limits(),
				username, shown.values(), shown.missing(), accepted.addresses(), TestResult.NOT_TESTED,
				SessionState.NONE, stored.revision() + 1);
	}

	private MakeResult keep(UserPrincipal owner, BodyTable.Examined table, ValueCheck.Accepted accepted,
			Acceptance acceptance) {
		// Before the first write, so that a failure here leaves no new secret behind.
		String username = users.usernamesOf(Set.of(owner.userId())).get(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		String key = newKey();
		List<SecretReference> written = new ArrayList<>();
		List<StoredValue> stored = new ArrayList<>();
		StoredProxy proxy;
		try {
			accepted.storedTexts().forEach((item, text) -> stored.add(new StoredValue(item, text, null)));
			accepted.protectedValues().forEach((item, value) -> {
				SecretReference reference = storeSecret(owner.tenantId(), value);
				written.add(reference);
				stored.add(new StoredValue(item, null, reference.id()));
			});
			proxy = storedProxyOf(table.proxy(), null, owner.tenantId(), written);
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
		// Not in the try above: after an error the database can have applied the write that names the new secrets.
		boolean inserted = insert(new ConnectorDocument(key, owner.tenantId().value(), owner.userId(), table.name(),
				ConnectorDocument.nameKeyOf(table.name()), table.description(), table.invoker(),
				table.timeoutSeconds(), table.tlsCertificateCheck(), proxy, table.limits(), stored,
				ConnectorDocument.globalVariablesOf(stored), acceptance.addresses(), acceptance.urlFingerprints(), null,
				null, List.of(), FIRST_REVISION, null));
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
				readForm(key, username, table, accepted, acceptance.addresses(), ConnectorDocument.proxyOf(proxy)));
	}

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

	private static String storedProxySecretId(ConnectorDocument stored) {
		return stored.proxy() == null ? null : stored.proxy().passwordSecretId();
	}

	private boolean insert(ConnectorDocument connector) {
		try {
			connectors.insert(connector);
			return true;
		}
		catch (DuplicateKeyException inUse) {
			return false;
		}
	}

	/** A quote or a control character in a connector name must not fake another part of the log line. */
	private static String quotable(String name) {
		return TerminalText.printable(name).replace('"', '?');
	}

	private SecretReference storeSecret(TenantId tenant, String value) {
		return SecretWrites.store(secrets, tenant, value);
	}

	private void deleteSecrets(List<SecretReference> references) {
		SecretWrites.deleteAll(secrets, references);
	}

	private static ConnectorView readForm(String key, String username, BodyTable.Examined table,
			ValueCheck.Accepted accepted, List<String> addresses, ConnectorProxy proxy) {
		Map<String, String> shown = new LinkedHashMap<>(accepted.storedTexts());
		accepted.protectedValues().keySet().forEach(item -> shown.put(item, ConnectorValues.MASK));
		return new ConnectorView(key, table.name(), table.description(), table.invoker(), table.timeoutSeconds(),
				table.tlsCertificateCheck(), proxy, table.limits(), username, shown, List.of(), addresses,
				TestResult.NOT_TESTED, SessionState.NONE, FIRST_REVISION);
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
