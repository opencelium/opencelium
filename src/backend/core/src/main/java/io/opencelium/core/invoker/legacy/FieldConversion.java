package io.opencelium.core.invoker.legacy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

final class FieldConversion {

	private static final String FIELD = "field";

	private static final String ITEMS = "items";

	private static final String NAME = "name";

	/**
	 * The old format keeps the attributes of an XML element as the child fields of this field, and the text of the
	 * element in {@code __oc__value}.
	 */
	private static final String ATTRIBUTES_FIELD = "__oc__attributes";

	private static final String VALUE_FIELD = "__oc__value";

	private static final String ATTRIBUTE_PREFIX = "@";

	private static final String TEXT_FIELD = "#text";

	private static final String GRAPHQL_QUERY = "query";

	private static final char COMMA = ',';

	private static final String ARRAY = ValueType.ARRAY.typeName();

	private static final String OBJECT = ValueType.OBJECT.typeName();

	private static final String STRING = ValueType.STRING.typeName();

	/** The bytes of {@code <field index="" type="string"></field>}. */
	private static final int INDEXED_FIELD_MARKUP_WITH_VALUE = 38;

	/** The bytes of {@code <field index="" type="string"/>}. */
	private static final int INDEXED_FIELD_MARKUP = 31;

	/** The bytes of {@code <items/>}. */
	private static final int ITEMS_MARKUP = 8;

	/** The bytes of {@code <items type="object"></items>}. */
	private static final int ITEMS_MARKUP_WITH_FIELDS = 29;

	private final Set<String> itemNames;

	private final boolean xml;

	private final boolean graphql;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	FieldConversion(Set<String> itemNames, boolean xml, boolean graphql, ConversionWarnings warnings,
			SizeLimit limit) {
		this.itemNames = itemNames;
		this.xml = xml;
		this.graphql = graphql;
		this.warnings = warnings;
		this.limit = limit;
	}

	List<XmlElement> fields(XmlElement old, String oldPath, boolean body) {
		return fields(old, new Place(null, oldPath, 0), body);
	}

	private List<XmlElement> fields(XmlElement old, Place place, boolean body) {
		List<Part> parts = new ArrayList<>(old.children().size());
		readParts(old, place, body, parts);
		BitSet duplicates = duplicates(parts);
		List<XmlElement> converted = new ArrayList<>();
		for (int i = 0; i < parts.size() && !limit.passed(); i++) {
			switch (parts.get(i)) {
				case FieldPart field -> {
					if (duplicates.get(i)) {
						warnings.add(field.element(), field.place()::path, WarningCode.DUPLICATE_FIELD_REMOVED);
					}
					else {
						converted.add(field(field.element(), field.place(), field.name(), field.topLevel()));
					}
				}
				case KeptPart kept -> converted.add(kept.element());
				case StrayPart stray -> warnings.add(stray.element(), stray::path, WarningCode.FIELD_PART_REMOVED);
			}
		}
		return converted;
	}

	private void readParts(XmlElement old, Place place, boolean body, List<Part> parts) {
		Map<String, Integer> strays = new HashMap<>();
		int position = 0;
		for (XmlElement part : old.children()) {
			if (!part.name().equals(FIELD)) {
				parts.add(body ? new KeptPart(part)
						: new StrayPart(part, place, strays.merge(part.name(), 1, Integer::sum)));
				continue;
			}
			position++;
			Place fieldPlace = new Place(place, null, position);
			String name = part.attribute(NAME);
			if (xml && ATTRIBUTES_FIELD.equals(name)) {
				readAttributeParts(part, fieldPlace, parts);
			}
			else if (xml && VALUE_FIELD.equals(name)) {
				parts.add(new FieldPart(part, fieldPlace, TEXT_FIELD, false));
			}
			else {
				parts.add(new FieldPart(part, fieldPlace, name, body));
			}
		}
	}

	private static void readAttributeParts(XmlElement attributes, Place attributesPlace, List<Part> parts) {
		Map<String, Integer> strays = new HashMap<>();
		int position = 0;
		for (XmlElement part : attributes.children()) {
			if (!part.name().equals(FIELD)) {
				parts.add(new StrayPart(part, attributesPlace, strays.merge(part.name(), 1, Integer::sum)));
				continue;
			}
			position++;
			String name = part.attribute(NAME);
			parts.add(new FieldPart(part, new Place(attributesPlace, null, position),
					name == null ? null : ATTRIBUTE_PREFIX + name, false));
		}
	}

	private static BitSet duplicates(List<Part> parts) {
		BitSet duplicates = new BitSet(parts.size());
		Set<String> later = new HashSet<>();
		for (int i = parts.size() - 1; i >= 0; i--) {
			if (parts.get(i) instanceof FieldPart field && field.name() != null && !later.add(field.name())) {
				duplicates.set(i);
			}
		}
		return duplicates;
	}

	void items(ElementBuilder array, XmlElement old, List<XmlElement> children) {
		ElementBuilder items = new ElementBuilder(ITEMS, old.line());
		if (!children.isEmpty()) {
			items.attribute(InvokerFormat.TYPE_ATTRIBUTE, OBJECT).children(children);
		}
		if (limit.add(children.isEmpty() ? ITEMS_MARKUP : ITEMS_MARKUP_WITH_FIELDS)) {
			array.child(items.build());
		}
	}

	private XmlElement field(XmlElement old, Place place, String name, boolean body) {
		boolean query = body && graphql && GRAPHQL_QUERY.equals(name);
		String type = old.attribute(InvokerFormat.TYPE_ATTRIBUTE);
		if (query && !STRING.equals(type)) {
			type = null;
		}
		boolean known = type != null && ValueType.of(type).isPresent();
		if (type != null && !known) {
			warnings.add(old, place::path, WarningCode.FIELD_TYPE_REMOVED);
		}
		List<XmlElement> children = fields(old, place, false);
		boolean array = ARRAY.equals(type);
		String convertedType = array ? ARRAY : !children.isEmpty() ? OBJECT : known ? type : null;
		ElementBuilder field = new ElementBuilder(FIELD, old.line());
		for (int i = 0; i < old.attributeCount(); i++) {
			String attribute = old.attributeName(i);
			switch (attribute) {
				case NAME -> {
					if (name != null) {
						field.attribute(NAME, name);
					}
				}
				case InvokerFormat.TYPE_ATTRIBUTE -> {
					if (convertedType != null) {
						field.attribute(InvokerFormat.TYPE_ATTRIBUTE, convertedType);
					}
				}
				default -> field.attribute(attribute, old.attributeValue(i));
			}
		}
		if (type == null && convertedType != null) {
			field.attribute(InvokerFormat.TYPE_ATTRIBUTE, convertedType);
		}
		if (array) {
			indexedFields(field, old);
			items(field, old, children);
		}
		else {
			field.text(query ? old.text() : BraceEscape.escaped(old.text(), itemNames)).children(children);
		}
		return field.build();
	}

	private void indexedFields(ElementBuilder array, XmlElement old) {
		String text = old.text();
		if (text.isEmpty()) {
			return;
		}
		int index = 0;
		int start = 0;
		while (start <= text.length() && !limit.passed()) {
			int end = text.indexOf(COMMA, start);
			if (end < 0) {
				end = text.length();
			}
			String number = Integer.toString(index);
			XmlElement field = new ElementBuilder(FIELD, old.line())
				.attribute(InvokerFormat.INDEX_ATTRIBUTE, number)
				.attribute(InvokerFormat.TYPE_ATTRIBUTE, STRING)
				.text(BraceEscape.escaped(text.substring(start, end), itemNames))
				.build();
			long bytes = (field.hasText() ? INDEXED_FIELD_MARKUP_WITH_VALUE : INDEXED_FIELD_MARKUP)
					+ number.length() + SizeLimit.bytesOf(field.text());
			if (limit.add(bytes)) {
				array.child(field);
			}
			index++;
			start = end + 1;
		}
	}

	private sealed interface Part permits FieldPart, KeptPart, StrayPart {

		XmlElement element();

	}

	private record FieldPart(XmlElement element, Place place, String name, boolean topLevel) implements Part {

	}

	private record KeptPart(XmlElement element) implements Part {

	}

	private record StrayPart(XmlElement element, Place owner, int position) implements Part {

		String path() {
			return OldPath.child(owner.path(), element.name(), position);
		}

	}

	/** Builds its path only for a warning: a body can have very many fields, and the path of a deep field is long. */
	private record Place(Place parent, String basePath, int position) {

		String path() {
			Deque<Integer> positions = new ArrayDeque<>();
			Place place = this;
			while (place.parent != null) {
				positions.push(place.position);
				place = place.parent;
			}
			String path = place.basePath;
			for (int fieldPosition : positions) {
				path = OldPath.child(path, FIELD, fieldPosition);
			}
			return path;
		}

	}

}
