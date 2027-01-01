package io.opencelium.core.settings;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.InvalidSettingsException.Problem;
import io.opencelium.core.settings.InvalidSettingsException.SettingError;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.tenant.CurrentTenant;

final class SettingsService implements SettingReader {

	static final String MASK = "****";

	/** The response shows only a problem of this form: another text of a rule can hold a part of the value. */
	private static final Pattern PROBLEM_CODE = Pattern.compile("[a-z]+(-[a-z]+)*");

	private static final Log log = LogFactory.getLog(SettingsService.class);

	private static final String OWNER = "owner";

	private static final String ID = "id";

	private final SettingRegistry registry;

	private final SettingsRepository repository;

	private final TenantSettingsRepository tenantRepository;

	private final SecretProvider secrets;

	private final CurrentTenant currentTenant;

	SettingsService(SettingRegistry registry, SettingsRepository repository, TenantSettingsRepository tenantRepository,
			SecretProvider secrets) {
		this(registry, repository, tenantRepository, secrets, new CurrentTenant());
	}

	SettingsService(SettingRegistry registry, SettingsRepository repository, TenantSettingsRepository tenantRepository,
			SecretProvider secrets, CurrentTenant currentTenant) {
		this.registry = registry;
		this.repository = repository;
		this.tenantRepository = tenantRepository;
		this.secrets = secrets;
		this.currentTenant = currentTenant;
	}

	List<SettingValue> read() {
		return read(EnumSet.of(SettingOwner.INSTALLATION));
	}

	List<SettingValue> read(Set<SettingOwner> owners) {
		Map<SettingOwner, Document> values = new EnumMap<>(SettingOwner.class);
		return registry.definitions()
			.stream()
			.filter(definition -> owners.contains(definition.owner()))
			.map(definition -> valueOf(definition,
					values.computeIfAbsent(definition.owner(), this::valuesOf)))
			.toList();
	}

	List<SettingTemplate> templates() {
		return templates(EnumSet.of(SettingOwner.INSTALLATION));
	}

	List<SettingTemplate> templates(Set<SettingOwner> owners) {
		return registry.definitions()
			.stream()
			.filter(definition -> owners.contains(definition.owner()))
			.filter(definition -> definition.type() == SettingType.LIST)
			.map(definition -> new SettingTemplate(definition.key(), maxItemsOf(definition), definition.list().fields()))
			.toList();
	}

	private static Integer maxItemsOf(SettingDefinition definition) {
		return definition.max() == Integer.MAX_VALUE ? null : definition.max();
	}

	@Override
	public List<Map<String, Object>> items(String key) {
		SettingDefinition definition = definitionOf(key, SettingType.LIST);
		Object stored = storedValue(definition);
		if (stored == null) {
			return definition.defaultValue() instanceof List<?> defaults ? itemsOf(defaults) : List.of();
		}
		return definition.list().withReferences(documentsIn(stored));
	}

	@Override
	public int integer(String key) {
		return optionalInteger(key).orElseThrow(() -> withoutAValue(key));
	}

	@Override
	public Optional<Integer> optionalInteger(String key) {
		return valueFor(key, SettingType.INTEGER, Number.class).map(Number::intValue);
	}

	@Override
	public boolean truthValue(String key) {
		return valueFor(key, SettingType.BOOLEAN, Boolean.class).orElseThrow(() -> withoutAValue(key));
	}

	@Override
	public Optional<String> text(String key) {
		SettingType type = registry.definition(key)
			.map(SettingDefinition::type)
			.filter(SettingType.CERTIFICATE::equals)
			.orElse(SettingType.TEXT);
		return valueFor(key, type, String.class);
	}

	@Override
	public Optional<String> host(String key) {
		return valueFor(key, SettingType.HOST, String.class);
	}

	@Override
	public Optional<SecretReference> secretReference(String key) {
		return referenceOf(storedValue(definitionOf(key, SettingType.SECRET)));
	}

	private <T> Optional<T> valueFor(String key, SettingType type, Class<T> form) {
		SettingDefinition definition = definitionOf(key, type);
		Object stored = storedValue(definition);
		Object value = stored == null ? definition.defaultValue() : stored;
		if (value != null && !form.isInstance(value)) {
			throw new IllegalStateException("The value of the setting " + key + " has not the form of the type " + type
					+ ".");
		}
		return Optional.ofNullable(form.cast(value));
	}

	private SettingDefinition definitionOf(String key, SettingType type) {
		return registry.definition(key)
			.filter(declared -> declared.type() == type)
			.orElseThrow(() -> new IllegalArgumentException("No setting of the type " + type + " has the setting key "
					+ key + "."));
	}

	private static IllegalStateException withoutAValue(String key) {
		return new IllegalStateException("The setting " + key + " has no value and no default.");
	}

	List<SettingValue> change(Map<String, Object> groups) {
		return change(groups, () -> EnumSet.of(SettingOwner.INSTALLATION));
	}

	List<SettingValue> change(Map<String, Object> groups, Supplier<Set<SettingOwner>> permitted) {
		List<SettingError> errors = new ArrayList<>();
		Map<String, Object> sorted = new TreeMap<>(settingsOf(groups, errors));
		// Before a rule runs: a sender without the permission must not make core call another system.
		Optional<SettingOwner> owner = ownerOf(sorted.keySet(), permitted.get());
		// 1 read for the check of the kept secrets and for the rules: with a second read, a rule could send the secret
		// of a parallel change to the wrong address.
		Document stored = owner.map(this::valuesOf).orElseGet(Document::new);
		Map<String, Object> values = new LinkedHashMap<>();
		Map<String, String> newSecrets = new LinkedHashMap<>();
		Map<String, ListChange> listChanges = new LinkedHashMap<>();
		List<String> resets = new ArrayList<>();
		sorted.forEach((key, value) -> {
			int errorsBefore = errors.size();
			Optional<SettingDefinition> definition = registry.definition(key);
			if (definition.isEmpty()) {
				errors.add(new SettingError(key, Problem.UNKNOWN_KEY));
			}
			else if (value == null) {
				resets.add(key);
			}
			else if (!hasForm(definition.get(), value)) {
				errors.add(new SettingError(key, Problem.INVALID_VALUE));
			}
			else if (definition.get().type() == SettingType.SECRET) {
				newSecrets.put(key, (String) value);
			}
			else if (databaseValue(definition.get().type(), value).equals(definition.get().defaultValue())) {
				resets.add(key);
			}
			else if (definition.get().type() == SettingType.LIST) {
				List<Map<String, Object>> items = itemsOf(value);
				Object storedList = storedValue(definition.get(), stored);
				definition.get().list().keptSecrets(documentsIn(storedList), items).ifPresentOrElse(
						kept -> listChanges.put(key, new ListChange(items, kept, storedList)),
						() -> errors.add(new SettingError(key, Problem.INVALID_VALUE)));
			}
			else {
				values.put(key, databaseValue(definition.get().type(), value));
			}
			// Last, and only without an error of the key: else a rule could send the stored secret to a new address.
			if (value != null && errors.size() == errorsBefore) {
				ruleProblemOf(definition.orElseThrow(), value, stored)
					.ifPresent(code -> errors.add(new SettingError(key, code)));
			}
		});
		Map<String, @Nullable Object> expected = new LinkedHashMap<>();
		checkKeptSecrets(stored, sorted.keySet(), values, resets, expected, errors);
		if (!errors.isEmpty()) {
			errors.sort(Comparator.comparing(SettingError::key));
			throw new InvalidSettingsException(errors);
		}
		// Again, because the OpenCelium user of the request can lose its access while the rules run.
		Set<SettingOwner> owners = permitted.get();
		ownerOf(sorted.keySet(), owners);
		if (owner.isPresent()) {
			Document before = changeWithSecrets(owner.get(), values, newSecrets, listChanges, resets, expected);
			deleteReplacedSecrets(before, values, resets);
		}
		return read(owners);
	}

	/**
	 * A kept secret goes to its own address only, so a change of a setting of that address needs the secret again. The
	 * reset of the host needs none, because without a host the secret has no address. The write expects the examined
	 * values, so that a parallel change cannot pass this rule.
	 */
	private void checkKeptSecrets(Document stored, Set<String> named, Map<String, Object> values, List<String> resets,
			Map<String, @Nullable Object> expected, List<SettingError> errors) {
		for (SettingDefinition secret : registry.definitions()) {
			// A change that names the secret gives it again or resets it.
			if (named.contains(secret.key()) || secret.address().stream().noneMatch(named::contains)) {
				continue;
			}
			Object kept = storedValue(secret, stored);
			expected.put(secret.key(), kept);
			boolean moved = false;
			for (String key : secret.address()) {
				SettingDefinition part = registry.definition(key).orElseThrow();
				Object storedPart = storedValue(part, stored);
				expected.put(key, storedPart);
				Object before = storedPart != null ? storedPart : part.defaultValue();
				Object after = resets.contains(key) ? part.defaultValue() : values.getOrDefault(key, before);
				boolean hostReset = key.equals(secret.address().getFirst()) && resets.contains(key);
				moved |= !hostReset && !SettingList.hasSameAddress(before, after);
			}
			if (moved && kept != null) {
				errors.add(new SettingError(secret.key(), Problem.INVALID_VALUE));
			}
		}
	}

	private Optional<SettingOwner> ownerOf(Collection<String> keys, Set<SettingOwner> permitted) {
		Set<SettingOwner> changed = EnumSet.noneOf(SettingOwner.class);
		keys.forEach(key -> registry.definition(key).ifPresent(definition -> changed.add(definition.owner())));
		if (!permitted.containsAll(changed)) {
			throw new AccessDeniedException("The OpenCelium user does not pass the permission rule of the owner of a"
					+ " setting of the change.");
		}
		if (changed.size() > 1) {
			throw new MixedOwnersException();
		}
		return changed.stream().findFirst();
	}

	private Map<String, Object> settingsOf(Map<String, Object> groups, List<SettingError> errors) {
		Map<String, Object> settings = new LinkedHashMap<>();
		groups.forEach((group, members) -> {
			if (!registry.hasGroup(group)) {
				errors.add(new SettingError(group, Problem.UNKNOWN_KEY));
			}
			else if (members instanceof Map<?, ?> named) {
				named.forEach((name, value) -> settings.put(group + "." + name, value));
			}
			else {
				errors.add(new SettingError(group, Problem.INVALID_VALUE));
			}
		});
		return settings;
	}

	private static boolean hasForm(SettingDefinition definition, Object value) {
		return definition.type().validate(value, definition.min(), definition.max())
				&& (definition.type() != SettingType.LIST || definition.list().validate(value));
	}

	private Optional<String> ruleProblemOf(SettingDefinition definition, Object value, Document stored) {
		if (definition.rule() == null) {
			return Optional.empty();
		}
		Object examined = value;
		Object storedValue = storedValue(definition, stored);
		if (definition.type() == SettingType.LIST) {
			examined = definition.list().withDefaults(itemsOf(value));
			if (storedValue != null) {
				storedValue = definition.list().withReferences(documentsIn(storedValue));
			}
		}
		return definition.rule()
			.problemOf(examined, storedValue)
			.map(code -> PROBLEM_CODE.matcher(code).matches() ? code : Problem.INVALID_VALUE.code());
	}

	/**
	 * The new secrets come before the update, and the replaced ones go after it: a failure in between must not leave a
	 * reference to a secret that is gone.
	 */
	private Document changeWithSecrets(SettingOwner owner, Map<String, Object> values, Map<String, String> newSecrets,
			Map<String, ListChange> listChanges, List<String> resets, Map<String, @Nullable Object> expected) {
		List<SecretReference> created = new ArrayList<>();
		// A parallel change can have deleted a kept secret of the list: the update must not bring back its reference.
		listChanges.forEach((key, change) -> expected.put(key, change.stored()));
		try {
			newSecrets.forEach((key, secret) -> {
				SecretReference reference = keep(owner, secret);
				created.add(reference);
				values.put(key, documentOf(reference));
			});
			listChanges.forEach((key, change) -> values.put(key,
					databaseItems(owner, registry.definition(key).orElseThrow().list(), change, created)));
		}
		catch (RuntimeException ex) {
			deleteNewSecrets(created, ex);
			throw ex;
		}
		try {
			return write(owner, values, resets, expected).orElse(null);
		}
		catch (SettingsChangedException ex) {
			deleteNewSecrets(created, ex);
			throw ex;
		}
		catch (RuntimeException ex) {
			// The database can save the update after the connection breaks, also later than a new read: a delete here
			// could take a secret that the settings name.
			if (!created.isEmpty()) {
				log.warn("The change of the settings stopped with an error, but the database can have saved it. The new"
						+ " secrets " + created + " stay, also when no setting names them.");
			}
			throw ex;
		}
	}

	private void deleteNewSecrets(List<SecretReference> created, RuntimeException cause) {
		for (SecretReference reference : created) {
			try {
				secrets.delete(reference);
			}
			catch (RuntimeException deleteFailure) {
				cause.addSuppressed(deleteFailure);
			}
		}
	}

	private List<Document> databaseItems(SettingOwner owner, SettingList list, ListChange change,
			List<SecretReference> created) {
		List<Document> items = new ArrayList<>();
		for (Map<String, Object> item : change.items()) {
			Document stored = new Document();
			for (ItemField field : list.fields()) {
				Object value = item.get(field.name());
				if (field.name().equals(list.secretField())) {
					SecretReference reference;
					if (value == null) {
						reference = change.kept().get((String) item.get(list.idField()));
					}
					else {
						reference = keep(owner, (String) value);
						created.add(reference);
					}
					if (reference != null) {
						stored.append(field.name(), documentOf(reference));
					}
				}
				else if (value != null) {
					stored.append(field.name(), databaseValue(field.type(), value));
				}
			}
			items.add(stored);
		}
		return items;
	}

	private SecretReference keep(SettingOwner owner, String secret) {
		byte[] plaintext = secret.getBytes(StandardCharsets.UTF_8);
		try {
			return secrets.store(secretOwnerOf(owner), plaintext);
		}
		finally {
			Arrays.fill(plaintext, (byte) 0);
		}
	}

	private void deleteReplacedSecrets(Document before, Map<String, Object> after, List<String> resets) {
		if (before == null) {
			return;
		}
		for (String key : Stream.concat(after.keySet().stream(), resets.stream()).toList()) {
			SettingDefinition definition = registry.definition(key).orElseThrow();
			for (SecretReference replaced : replacedSecrets(definition, before.getEmbedded(path(key), Object.class),
					after.get(key))) {
				try {
					secrets.delete(replaced);
				}
				catch (RuntimeException ex) {
					log.warn("The change of " + key + " is done, but the replaced secret " + replaced
							+ " did not delete; its ciphertext stays without a reference.", ex);
				}
			}
		}
	}

	private static List<SecretReference> replacedSecrets(SettingDefinition definition, Object before, Object after) {
		return switch (definition.type()) {
			case SECRET -> referenceOf(before).stream().toList();
			case LIST -> definition.list().removedSecrets(documentsIn(before), documentsIn(after));
			case TEXT, INTEGER, HOST, BOOLEAN, CERTIFICATE -> List.of();
		};
	}

	static Optional<SecretReference> referenceOf(Object stored) {
		if (stored instanceof Map<?, ?> reference && reference.get(OWNER) instanceof String owner
				&& reference.get(ID) instanceof String id) {
			try {
				return Optional.of(new SecretReference(TenantId.of(owner), id));
			}
			catch (IllegalArgumentException ex) {
				return Optional.empty();
			}
		}
		return Optional.empty();
	}

	private static Document documentOf(SecretReference reference) {
		return new Document(OWNER, reference.owner().value()).append(ID, reference.id());
	}

	private static List<String> path(String key) {
		return Arrays.asList(key.split("\\."));
	}

	private static Object databaseValue(SettingType type, Object valid) {
		return type == SettingType.INTEGER ? Integer.valueOf(((Number) valid).intValue()) : valid;
	}

	private static List<Map<String, Object>> itemsOf(Object valid) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (Object item : (List<?>) valid) {
			Map<String, Object> fields = new LinkedHashMap<>();
			((Map<?, ?>) item).forEach((name, value) -> fields.put((String) name, value));
			items.add(fields);
		}
		return items;
	}

	private TenantId secretOwnerOf(SettingOwner owner) {
		return switch (owner) {
			case INSTALLATION -> TenantId.SYSTEM;
			case TENANT -> currentTenant.get();
		};
	}

	private Document valuesOf(SettingOwner owner) {
		return switch (owner) {
			case INSTALLATION -> repository.installationValues().orElseGet(Document::new);
			case TENANT -> tenantRepository.values(currentTenant.get()).orElseGet(Document::new);
		};
	}

	private Optional<Document> write(SettingOwner owner, Map<String, Object> values, Collection<String> resets,
			Map<String, @Nullable Object> expected) {
		return switch (owner) {
			case INSTALLATION -> repository.change(values, resets, expected);
			case TENANT -> tenantRepository.change(currentTenant.get(), values, resets, expected);
		};
	}

	private Object storedValue(SettingDefinition definition) {
		return storedValue(definition, valuesOf(definition.owner()));
	}

	private static Object storedValue(SettingDefinition definition, Document values) {
		return values.getEmbedded(path(definition.key()), Object.class);
	}

	private static List<Map<String, ?>> documentsIn(Object stored) {
		List<Map<String, ?>> items = new ArrayList<>();
		if (stored instanceof List<?> list) {
			list.stream().filter(Document.class::isInstance).map(Document.class::cast).forEach(items::add);
		}
		return items;
	}

	private static SettingValue valueOf(SettingDefinition definition, Document values) {
		Object stored = values.getEmbedded(path(definition.key()), Object.class);
		if (stored == null) {
			return new SettingValue(definition.key(), definition.defaultValue(), true);
		}
		Object shown = switch (definition.type()) {
			case SECRET -> MASK;
			case LIST -> definition.list().masked(documentsIn(stored));
			case TEXT, INTEGER, HOST, BOOLEAN, CERTIFICATE -> stored;
		};
		return new SettingValue(definition.key(), shown, false);
	}

	private record ListChange(List<Map<String, Object>> items, Map<String, SecretReference> kept,
			@Nullable Object stored) {

	}

	record SettingValue(String key, Object value, boolean isDefault) {

	}

	record SettingTemplate(String key, Integer maxItems, List<ItemField> fields) {

		SettingTemplate {
			fields = List.copyOf(fields);
		}

	}

}
