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
 * The form of a setting whose value is a list of items, for example the OIDC providers of the installation. It names
 * the fields of an item, the ID field, and at most 1 secret field with the address field that the secret belongs to.
 * The settings package knows no feature: a feature declares its list in its setting definition.
 * <p>
 * A change gives the full list. The database keeps each item with a secret reference in its secret field, in the
 * form of a secret setting: a subdocument with the owner and the secret ID. A read shows the mask
 * {@value SettingsService#MASK} in place of each secret reference, so a client can send a read back: an item without
 * a secret keeps the secret of the stored item with the same ID. An item with a new address must give its secret
 * again, so core sends a kept secret only to the address that it was given for. The address can be a list of texts;
 * an item then keeps its secret only while each of its texts is a text of the stored address.
 * <p>
 * The secret of an item can need another field of the item, for example a password that belongs to a username. An
 * item then has a secret only with that field, and a secret that an item does not have is not needed: an item without
 * a stored secret is valid without one.
 *
 * @param fields       the fields of an item, in the order of a read
 * @param idField      the name of the text field that identifies an item; its value is unique in the list
 * @param secretField  the name of the field of type {@link SettingType#SECRET}, or {@code null} when an item has no
 *                     secret; no other field has the type {@link SettingType#SECRET}, because the database would keep
 *                     its value as plaintext
 * @param addressField the name of the text field with the address that the secret of an item is sent to, or
 *                     {@code null} when an item has no secret
 * @param secretNeeds  the name of the field that the secret of an item needs, or {@code null} when the secret needs no
 *                     other field; it is a field of the list other than the ID field and the secret field
 */
public record SettingList(List<ItemField> fields, String idField, String secretField, String addressField,
		String secretNeeds) {

	/**
	 * @throws IllegalArgumentException when the names do not fit the fields, as described at the components; a list
	 *                                  with such a form is a mistake of the feature, found at the start
	 */
	public SettingList {
		fields = List.copyOf(fields);
		if (!hasField(fields, idField, SettingType.TEXT) || isListField(fields, idField)) {
			throw new IllegalArgumentException("The ID field of a list setting is not a text field of the list.");
		}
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

	/** A list whose secret needs no other field of the item. */
	public SettingList(List<ItemField> fields, String idField, String secretField, String addressField) {
		this(fields, idField, secretField, addressField, null);
	}

	/**
	 * The same list, in which the secret of an item needs a field of the item, for example a password that belongs to
	 * a username. An item that gives a secret without that field is not valid. An item without that field has no
	 * secret: a change of such an item keeps no stored secret, and core deletes the secret that the stored item had.
	 *
	 * @param field the name of a field of the list other than the ID field and the secret field
	 * @return a copy of this list with the rule
	 * @throws IllegalArgumentException when the list has no secret field, or the name is not a field of the list, or
	 *                                  it is the ID field or the secret field
	 */
	public SettingList withSecretNeeding(String field) {
		return new SettingList(fields, idField, secretField, addressField, field);
	}

	/**
	 * Examines the form of the value of a change, without the stored items:
	 * <ul>
	 * <li>The value is a JSON array of JSON objects, and each object has only the fields of the list.</li>
	 * <li>Each field has the JSON form of its type and is inside its bounds. The mask is not a valid secret. A list of
	 * texts is a JSON array of JSON strings, with each text and the number of texts inside their bounds.</li>
	 * <li>Each item has each field without a default, except the secret field: an item without a secret can keep the
	 * stored one. A field that an item can leave out is also not necessary.</li>
	 * <li>An item that gives a secret gives the field that the secret needs.</li>
	 * <li>No 2 items have the same ID.</li>
	 * </ul>
	 *
	 * @param value the value of a change, never {@code null}
	 * @return {@code true} when the value has the form of this list
	 */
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

	/**
	 * The value of a read and of the response to a change: each stored item with each field of the list, the default
	 * of a field that the stored item has no value for, and the mask in place of a secret reference. It never gives
	 * the secret reference.
	 *
	 * @param stored the items as the database keeps them
	 * @return the items as the settings API shows them, in the order of {@code stored}
	 */
	List<Map<String, Object>> masked(List<? extends Map<String, ?>> stored) {
		return shown(stored, secret -> Optional.of(SettingsService.MASK));
	}

	/**
	 * The value of a read for a feature: as {@link #masked}, but with the secret reference in place of the mask. It
	 * never gives the plaintext of a secret, which only the secret provider has.
	 *
	 * @param stored the items as the database keeps them
	 * @return the items with the secret reference in the secret field, in the order of {@code stored}; an item whose
	 *         secret field holds no valid secret reference has no secret field
	 */
	List<Map<String, Object>> withReferences(List<? extends Map<String, ?>> stored) {
		return shown(stored, SettingsService::referenceOf);
	}

	/**
	 * The items of a change as the rule of a feature examines them: each field that an item gives, and the default of
	 * each field that it does not give, so that the rule examines the value that core keeps and uses. The secret field
	 * stays as the item gives it: the secret of the change, or no field when the item keeps its stored secret.
	 *
	 * @param change the items of a change whose form {@link #validate} accepts
	 * @return the items with the defaults, in the order of {@code change}
	 */
	List<Map<String, Object>> withDefaults(List<? extends Map<String, ?>> change) {
		return shown(change, Optional::of);
	}

	/**
	 * @param items       the items, each with the fields that it gives
	 * @param secretShown gives what an item shows for the value of its secret field, or empty when it shows no secret
	 *                    field
	 */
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

	/**
	 * The value of a field as an item shows it. A list of sub-items shows each sub-item as a map with exactly the text
	 * fields of the field, in their order, so that a stored subdocument leaves no other field to a reader.
	 */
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

	/**
	 * The secrets that the items of a change keep. An item without a secret keeps the secret reference of the stored
	 * item with the same ID, when the 2 items have the same address.
	 * <p>
	 * When the secret needs a field of the item, an item without that field has no secret, so it keeps none and the
	 * secret of the stored item is not kept. An item with that field but without a secret needs the stored secret only
	 * when the stored item has one: an item without a stored secret has none after the change either.
	 *
	 * @param stored the items as the database keeps them
	 * @param change the items of a change whose form {@link #validate} accepts
	 * @return the ID of each item of the change that keeps a secret, with the secret reference that it keeps; empty
	 *         when an item that needs a stored secret has a new ID or a new address, so that the change is not valid
	 */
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

	/**
	 * The secrets to delete after an update: each secret reference of the items before the update that no item after
	 * the update holds. These are the secrets of the removed items and the replaced secrets; after a reset of the
	 * setting, each secret of the items before it.
	 *
	 * @param before the items as the database kept them before the update
	 * @param after  the items as the database keeps them after the update; empty after a reset
	 * @return the secret references to delete
	 */
	List<SecretReference> removedSecrets(List<? extends Map<String, ?>> before, List<? extends Map<String, ?>> after) {
		Set<SecretReference> kept = referencesOf(after);
		return referencesOf(before).stream().filter(reference -> !kept.contains(reference)).toList();
	}

	/**
	 * The secret of the stored item, when the item of the change has the same address; else empty. A list of texts is
	 * the same address when the stored item has each of its texts, compared exactly: the item can have fewer texts or
	 * the same texts in another order, and no new text.
	 */
	private Optional<SecretReference> secretOf(Map<String, ?> stored, Map<String, ?> item) {
		if (stored == null || !hasSameAddress(stored.get(addressField), item.get(addressField))) {
			return Optional.empty();
		}
		return storedSecretOf(stored);
	}

	/** The secret reference of the stored item; empty when there is no stored item or it has no secret. */
	private Optional<SecretReference> storedSecretOf(Map<String, ?> stored) {
		return stored == null ? Optional.empty() : SettingsService.referenceOf(stored.get(secretField));
	}

	private static boolean hasSameAddress(Object stored, Object address) {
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

	/**
	 * An item needs its ID, and each field without a default; only the secret field and a field that an item can leave
	 * out can be missing without one.
	 */
	private boolean isRequired(ItemField field) {
		return field.name().equals(idField)
				|| (!field.name().equals(secretField) && field.defaultValue() == null && !field.optional());
	}

	private static boolean hasField(List<ItemField> fields, String name, SettingType type) {
		return fields.stream().anyMatch(field -> field.name().equals(name) && field.type() == type);
	}

	/** Whether the field of the name holds a list of texts or a list of sub-items. */
	private static boolean isListField(List<ItemField> fields, String name) {
		return fields.stream().anyMatch(field -> field.name().equals(name) && (field.isTextList() || field.isSubItemList()));
	}

	private static boolean isSubItemList(List<ItemField> fields, String name) {
		return fields.stream().anyMatch(field -> field.name().equals(name) && field.isSubItemList());
	}

	/**
	 * 1 field of an item.
	 *
	 * @param name         the name of the field in the JSON form of an item
	 * @param type         the type of the value; {@link SettingType#LIST} is not a type of a field
	 * @param defaultValue the value of an item without the field, or {@code null} when each item must have the field
	 * @param min          the lower bound of a valid value, as in a setting definition
	 * @param max          the upper bound of a valid value, as in a setting definition
	 * @param textCount    the bounds of the number of texts when the field holds a list of texts, else {@code null};
	 *                     {@code min} and {@code max} then bound each text
	 * @param example      a valid value that shows the form of the field to a client that makes a new item, or
	 *                     {@code null} when the field has no example; a secret field never has one
	 * @param optional     {@code true} when an item can leave the field out without a default: the item then has no
	 *                     value for it
	 * @param subItems     the form of the sub-items when the field holds a list of sub-items, else {@code null};
	 *                     {@code min} and {@code max} then bound each text of a sub-item
	 */
	public record ItemField(String name, SettingType type, Object defaultValue, int min, int max, TextCount textCount,
			Object example, boolean optional, SubItems subItems) {

		/**
		 * @throws IllegalArgumentException when the type is {@link SettingType#LIST}, when a list of texts is not of the
		 *                                  type {@link SettingType#TEXT} or has a default that is not a valid list of
		 *                                  texts, when a list of sub-items is not of the type {@link SettingType#TEXT},
		 *                                  is also a list of texts or has a default, when a secret field has a default,
		 *                                  when an optional field is a secret field or has a default, or when the
		 *                                  example is not {@code null} and the field is a secret field or the example
		 *                                  is not a valid value of the field; the message names the field and no value
		 */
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

		/** A field that is no list of sub-items. */
		public ItemField(String name, SettingType type, Object defaultValue, int min, int max, TextCount textCount,
				Object example, boolean optional) {
			this(name, type, defaultValue, min, max, textCount, example, optional, null);
		}

		/** A field that is not optional. */
		public ItemField(String name, SettingType type, Object defaultValue, int min, int max, TextCount textCount,
				Object example) {
			this(name, type, defaultValue, min, max, textCount, example, false);
		}

		/** A field that holds 1 value of its type, without an example. */
		public ItemField(String name, SettingType type, Object defaultValue, int min, int max) {
			this(name, type, defaultValue, min, max, null, null);
		}

		/**
		 * A field whose value is a list of texts, for example the server URLs of a directory. Each text has the rule
		 * of {@link SettingType#TEXT} with the bounds {@code min} and {@code max}, and the number of texts is inside
		 * {@code minCount} and {@code maxCount}. The field has no default, so each item must give it; a field with a
		 * default list of texts is made with the constructor. It is neither the ID field nor the secret field of a
		 * list. It can be the address field: each text is then 1 address of the secret of the item.
		 *
		 * @param name     the name of the field in the JSON form of an item
		 * @param min      the lower bound of the number of characters of each text
		 * @param max      the upper bound of the number of characters of each text
		 * @param minCount the lower bound of the number of texts
		 * @param maxCount the upper bound of the number of texts
		 * @return the field
		 */
		public static ItemField textList(String name, int min, int max, int minCount, int maxCount) {
			return new ItemField(name, SettingType.TEXT, null, min, max, new TextCount(minCount, maxCount), null);
		}

		/**
		 * A field that an item can leave out, and that has no default, for example a username that a proxy without
		 * authentication does not need. An item without the field has no value for it, and core keeps no value.
		 *
		 * @param name the name of the field in the JSON form of an item
		 * @param type the type of the value; neither {@link SettingType#LIST} nor {@link SettingType#SECRET}
		 * @param min  the lower bound of a valid value, as in a setting definition
		 * @param max  the upper bound of a valid value, as in a setting definition
		 * @return the field
		 * @throws IllegalArgumentException when the type is {@link SettingType#LIST} or {@link SettingType#SECRET}
		 */
		public static ItemField optional(String name, SettingType type, int min, int max) {
			return new ItemField(name, type, null, min, max, null, null, true);
		}

		/**
		 * A field whose value is a list of sub-items, for example the pairs of a group and a role of a role map. Each
		 * sub-item is a JSON object with exactly the text fields of {@code subFields}, and each text has the rule of
		 * {@link SettingType#TEXT} with the bounds {@code min} and {@code max}. The number of sub-items is inside
		 * {@code minCount} and {@code maxCount}. A sub-item has no ID, no secret, no default and no list. The field has
		 * no default, so each item must give it, unless {@link #asOptional()} makes it optional. It is neither the ID
		 * field, the secret field nor the address field of a list.
		 *
		 * @param name      the name of the field in the JSON form of an item
		 * @param subFields the names of the text fields of a sub-item
		 * @param min       the lower bound of the number of characters of each text of a sub-item
		 * @param max       the upper bound of the number of characters of each text of a sub-item
		 * @param minCount  the lower bound of the number of sub-items
		 * @param maxCount  the upper bound of the number of sub-items
		 * @return the field
		 * @throws IllegalArgumentException when {@code subFields} has no name or a name twice
		 */
		public static ItemField subItemList(String name, List<String> subFields, int min, int max, int minCount,
				int maxCount) {
			return new ItemField(name, SettingType.TEXT, null, min, max, null, null, false,
					new SubItems(subFields, minCount, maxCount));
		}

		/**
		 * The same field, which an item can leave out without a default: an item without the field has no value for
		 * it, and core keeps no value.
		 *
		 * @return a copy of this field that is optional
		 * @throws IllegalArgumentException when the field has a default or is a secret field
		 */
		public ItemField asOptional() {
			return new ItemField(name, type, defaultValue, min, max, textCount, example, true, subItems);
		}

		/**
		 * The same field with an example, which a template of the list shows to a client that makes a new item.
		 *
		 * @param example a valid value of the field, or {@code null} for no example
		 * @return a copy of this field with the example
		 * @throws IllegalArgumentException when the example is not {@code null} and the field is a secret field, or
		 *                                  the example has not the JSON form of the field or is outside its bounds
		 */
		public ItemField withExample(Object example) {
			return new ItemField(name, type, defaultValue, min, max, textCount, example, optional, subItems);
		}

		/** @return {@code true} when the field holds a list of texts */
		boolean isTextList() {
			return textCount != null;
		}

		/** @return {@code true} when the field holds a list of sub-items */
		boolean isSubItemList() {
			return subItems != null;
		}

		/**
		 * @param value a value of the field in a change, never {@code null}
		 * @return {@code true} when the value has the JSON form of the field and is inside its bounds: a text or a
		 *         number as the type says, an array of texts with each text and the number of texts inside their
		 *         bounds, or an array of sub-items with the number of sub-items and each text inside their bounds
		 */
		boolean validate(Object value) {
			return isValid(type, min, max, textCount, subItems, value);
		}

		/**
		 * The rule of {@link #validate}, on the components of a field, so that the constructor can examine the example
		 * before the record has its fields.
		 */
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

		/** A sub-item is a JSON object with exactly the text fields of the list, each inside the bounds. */
		private static boolean isValidSubItem(SettingType type, int min, int max, SubItems subItems, Object subItem) {
			return subItem instanceof Map<?, ?> texts && texts.size() == subItems.fields().size()
					&& subItems.fields()
						.stream()
						.allMatch(field -> texts.containsKey(field) && type.validate(texts.get(field), min, max));
		}

	}

	/**
	 * The bounds of the number of texts in a field with a list of texts.
	 *
	 * @param min the lower bound of the number of texts
	 * @param max the upper bound of the number of texts
	 */
	public record TextCount(int min, int max) {

	}

	/**
	 * The form of the sub-items in a field with a list of sub-items.
	 *
	 * @param fields   the names of the text fields of each sub-item, in the order of a read
	 * @param minCount the lower bound of the number of sub-items
	 * @param maxCount the upper bound of the number of sub-items
	 * @throws IllegalArgumentException when {@code fields} has no name, or a name twice
	 */
	public record SubItems(List<String> fields, int minCount, int maxCount) {

		public SubItems {
			fields = List.copyOf(fields);
			if (fields.isEmpty() || new HashSet<>(fields).size() != fields.size()) {
				throw new IllegalArgumentException("A list of sub-items needs the names of its text fields, each once.");
			}
		}

	}

}
