package io.opencelium.core.settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import io.opencelium.common.secret.SecretReference;

/**
 * An item keeps its secret only while {@code addressField} gets no new text. So this field must hold the whole address
 * that the secret goes to: with the port in another field, a change could send a kept secret to a new address.
 */
public record SettingList(List<ItemField> fields, String idField, String secretField, String addressField,
		String secretNeeds) {

	public SettingList {
		fields = List.copyOf(fields);
		if (!hasField(fields, idField, SettingType.TEXT) || isListField(fields, idField)) {
			throw new IllegalArgumentException("The ID field of a list setting is not a text field of the list.");
		}
		// The database would keep the value of another secret field as plaintext.
		if (fields.stream()
			.anyMatch(field -> field.type() == SettingType.SECRET && !field.name().equals(secretField))) {
			throw new IllegalArgumentException("A list setting has a secret field that is not its secret field.");
		}
		if (secretField != null && !(hasField(fields, secretField, SettingType.SECRET)
				&& hasField(fields, addressField, SettingType.TEXT) && !isSubItemList(fields, addressField))) {
			throw new IllegalArgumentException("The secret field of a list setting is not a secret field,"
					+ " or its address field is not a text field.");
		}
		if (secretNeeds != null && (secretField == null || secretNeeds.equals(idField) || secretNeeds.equals(secretField)
				|| fields.stream().noneMatch(field -> field.name().equals(secretNeeds)))) {
			throw new IllegalArgumentException("The field that the secret of a list setting needs is not a field of the"
					+ " list, or it is the ID field or the secret field, or the list has no secret field.");
		}
	}

	public SettingList(List<ItemField> fields, String idField, String secretField, String addressField) {
		this(fields, idField, secretField, addressField, null);
	}

	/** An item without this field has no secret: a change that leaves the field out also deletes the stored secret. */
	public SettingList withSecretNeeding(String field) {
		return new SettingList(fields, idField, secretField, addressField, field);
	}

	boolean validate(Object value) {
		if (!(value instanceof List<?> items)) {
			return false;
		}
		Set<Object> ids = new HashSet<>();
		for (Object item : items) {
			if (!(item instanceof Map<?, ?> itemFields) || !hasValidFields(itemFields)
					|| !ids.add(itemFields.get(idField))) {
				return false;
			}
		}
		return true;
	}

	List<Map<String, Object>> masked(List<? extends Map<String, ?>> stored) {
		return shown(stored, secret -> Optional.of(SettingsService.MASK));
	}

	List<Map<String, Object>> withReferences(List<? extends Map<String, ?>> stored) {
		return shown(stored, SettingsService::referenceOf);
	}

	List<Map<String, Object>> withDefaults(List<? extends Map<String, ?>> change) {
		return shown(change, Optional::of);
	}

	private List<Map<String, Object>> shown(List<? extends Map<String, ?>> items,
			Function<Object, Optional<?>> secretShown) {
		List<Map<String, Object>> shown = new ArrayList<>();
		for (Map<String, ?> item : items) {
			Map<String, Object> shownItem = new LinkedHashMap<>();
			for (ItemField field : fields) {
				Object value = item.get(field.name());
				if (field.name().equals(secretField)) {
					if (value != null) {
						secretShown.apply(value).ifPresent(secret -> shownItem.put(field.name(), secret));
					}
				}
				else if (value != null || field.defaultValue() != null) {
					shownItem.put(field.name(), value != null ? shownValue(field, value) : field.defaultValue());
				}
			}
			shown.add(shownItem);
		}
		return shown;
	}

	private static Object shownValue(ItemField field, Object value) {
		if (field.subItems() == null || !(value instanceof List<?> subItems)) {
			return value;
		}
		List<Map<String, Object>> shown = new ArrayList<>();
		for (Object subItem : subItems) {
			if (subItem instanceof Map<?, ?> stored) {
				Map<String, Object> shownSubItem = new LinkedHashMap<>();
				for (String name : field.subItems().fields()) {
					if (stored.containsKey(name)) {
						shownSubItem.put(name, stored.get(name));
					}
				}
				shown.add(shownSubItem);
			}
		}
		return shown;
	}

	/** Empty, and not an empty map, when an item without a secret must give one: the change is then not valid. */
	Optional<Map<String, SecretReference>> keptSecrets(List<? extends Map<String, ?>> stored,
			List<? extends Map<String, ?>> change) {
		Map<String, SecretReference> kept = new LinkedHashMap<>();
		if (secretField == null) {
			return Optional.of(kept);
		}
		Map<Object, Map<String, ?>> storedById = new LinkedHashMap<>();
		stored.forEach(item -> storedById.put(item.get(idField), item));
		for (Map<String, ?> item : change) {
			if (item.containsKey(secretField) || secretNeeds != null && !item.containsKey(secretNeeds)) {
				continue;
			}
			Map<String, ?> storedItem = storedById.get(item.get(idField));
			Optional<SecretReference> reference = secretOf(storedItem, item);
			if (reference.isPresent()) {
				kept.put((String) item.get(idField), reference.get());
			}
			else if (secretNeeds == null || storedSecretOf(storedItem).isPresent()) {
				return Optional.empty();
			}
		}
		return Optional.of(kept);
	}

	List<SecretReference> removedSecrets(List<? extends Map<String, ?>> before, List<? extends Map<String, ?>> after) {
		Set<SecretReference> kept = referencesOf(after);
		return referencesOf(before).stream().filter(reference -> !kept.contains(reference)).toList();
	}

	private Optional<SecretReference> secretOf(Map<String, ?> stored, Map<String, ?> item) {
		if (stored == null || !hasSameAddress(stored.get(addressField), item.get(addressField))) {
			return Optional.empty();
		}
		return storedSecretOf(stored);
	}

	private Optional<SecretReference> storedSecretOf(Map<String, ?> stored) {
		return stored == null ? Optional.empty() : SettingsService.referenceOf(stored.get(secretField));
	}

	/** A kept secret goes only to an address that it was given for, also for a setting that is not an item. */
	static boolean hasSameAddress(Object stored, Object address) {
		if (address instanceof List<?> texts) {
			return stored instanceof List<?> storedTexts && new HashSet<>(storedTexts).containsAll(texts);
		}
		return Objects.equals(stored, address);
	}

	private Set<SecretReference> referencesOf(List<? extends Map<String, ?>> items) {
		Set<SecretReference> references = new LinkedHashSet<>();
		if (secretField != null) {
			items.forEach(item -> SettingsService.referenceOf(item.get(secretField)).ifPresent(references::add));
		}
		return references;
	}

	private boolean hasValidFields(Map<?, ?> item) {
		if (!item.keySet().stream().allMatch(name -> fields.stream().anyMatch(field -> field.name().equals(name)))) {
			return false;
		}
		if (secretNeeds != null && item.containsKey(secretField) && !item.containsKey(secretNeeds)) {
			return false;
		}
		for (ItemField field : fields) {
			if (item.containsKey(field.name())) {
				if (!field.validate(item.get(field.name()))) {
					return false;
				}
			}
			else if (isRequired(field)) {
				return false;
			}
		}
		return true;
	}

	private boolean isRequired(ItemField field) {
		return field.name().equals(idField)
				|| (!field.name().equals(secretField) && field.defaultValue() == null && !field.optional());
	}

	private static boolean hasField(List<ItemField> fields, String name, SettingType type) {
		return fields.stream().anyMatch(field -> field.name().equals(name) && field.type() == type);
	}

	private static boolean isListField(List<ItemField> fields, String name) {
		return fields.stream().anyMatch(field -> field.name().equals(name) && (field.isTextList() || field.isSubItemList()));
	}

	private static boolean isSubItemList(List<ItemField> fields, String name) {
		return fields.stream().anyMatch(field -> field.name().equals(name) && field.isSubItemList());
	}

	public record ItemField(String name, SettingType type, Object defaultValue, int min, int max, TextCount textCount,
			Object example, boolean optional, SubItems subItems) {

		public ItemField {
			Objects.requireNonNull(name, "name");
			if (type == SettingType.LIST) {
				throw new IllegalArgumentException("A field of an item of a list setting cannot be a list.");
			}
			if (textCount != null && type != SettingType.TEXT) {
				throw new IllegalArgumentException("A list of texts has the type TEXT.");
			}
			if (subItems != null && (type != SettingType.TEXT || textCount != null || defaultValue != null)) {
				throw new IllegalArgumentException("The list of sub-items " + name
						+ " has the type TEXT, is no list of texts and has no default.");
			}
			if (textCount != null && defaultValue != null
					&& !isValid(type, min, max, textCount, null, defaultValue)) {
				throw new IllegalArgumentException("The default of the list of texts " + name
						+ " is not a valid list of texts of the field.");
			}
			if (type == SettingType.SECRET && defaultValue != null) {
				throw new IllegalArgumentException("The secret field " + name
						+ " has a default: a template of the list would show it as plaintext.");
			}
			if (optional && (type == SettingType.SECRET || defaultValue != null)) {
				throw new IllegalArgumentException("The optional field " + name
						+ " is a secret field or has a default: an item without a value has no value.");
			}
			if (example != null
					&& (type == SettingType.SECRET || !isValid(type, min, max, textCount, subItems, example))) {
				throw new IllegalArgumentException("The example of the field " + name
						+ " is not a valid value of the field, or the field is a secret field.");
			}
			if (defaultValue instanceof List<?> texts) {
				defaultValue = List.copyOf(texts);
			}
			if (subItems != null && example instanceof List<?> examples) {
				example = examples.stream()
					.map(subItem -> (Object) Collections.unmodifiableMap(new LinkedHashMap<>((Map<?, ?>) subItem)))
					.toList();
			}
			else if (example instanceof List<?> texts) {
				example = List.copyOf(texts);
			}
		}

		public ItemField(String name, SettingType type, Object defaultValue, int min, int max, TextCount textCount,
				Object example, boolean optional) {
			this(name, type, defaultValue, min, max, textCount, example, optional, null);
		}

		public ItemField(String name, SettingType type, Object defaultValue, int min, int max, TextCount textCount,
				Object example) {
			this(name, type, defaultValue, min, max, textCount, example, false);
		}

		public ItemField(String name, SettingType type, Object defaultValue, int min, int max) {
			this(name, type, defaultValue, min, max, null, null);
		}

		public static ItemField textList(String name, int min, int max, int minCount, int maxCount) {
			return new ItemField(name, SettingType.TEXT, null, min, max, new TextCount(minCount, maxCount), null);
		}

		public static ItemField optional(String name, SettingType type, int min, int max) {
			return new ItemField(name, type, null, min, max, null, null, true);
		}

		public static ItemField subItemList(String name, List<String> subFields, int min, int max, int minCount,
				int maxCount) {
			return new ItemField(name, SettingType.TEXT, null, min, max, null, null, false,
					new SubItems(subFields, minCount, maxCount));
		}

		public ItemField asOptional() {
			return new ItemField(name, type, defaultValue, min, max, textCount, example, true, subItems);
		}

		public ItemField withExample(Object example) {
			return new ItemField(name, type, defaultValue, min, max, textCount, example, optional, subItems);
		}

		boolean isTextList() {
			return textCount != null;
		}

		boolean isSubItemList() {
			return subItems != null;
		}

		boolean validate(Object value) {
			return isValid(type, min, max, textCount, subItems, value);
		}

		private static boolean isValid(SettingType type, int min, int max, TextCount textCount, SubItems subItems,
				Object value) {
			if (subItems != null) {
				return value instanceof List<?> list && list.size() >= subItems.minCount()
						&& list.size() <= subItems.maxCount()
						&& list.stream().allMatch(subItem -> isValidSubItem(type, min, max, subItems, subItem));
			}
			if (textCount == null) {
				return type.validate(value, min, max);
			}
			return value instanceof List<?> texts && texts.size() >= textCount.min() && texts.size() <= textCount.max()
					&& texts.stream().allMatch(text -> type.validate(text, min, max));
		}

		private static boolean isValidSubItem(SettingType type, int min, int max, SubItems subItems, Object subItem) {
			return subItem instanceof Map<?, ?> texts && texts.size() == subItems.fields().size()
					&& subItems.fields()
						.stream()
						.allMatch(field -> texts.containsKey(field) && type.validate(texts.get(field), min, max));
		}

	}

	public record TextCount(int min, int max) {

	}

	public record SubItems(List<String> fields, int minCount, int maxCount) {

		public SubItems {
			fields = List.copyOf(fields);
			if (fields.isEmpty() || new HashSet<>(fields).size() != fields.size()) {
				throw new IllegalArgumentException("A list of sub-items needs the names of its text fields, each once.");
			}
		}

	}

}
