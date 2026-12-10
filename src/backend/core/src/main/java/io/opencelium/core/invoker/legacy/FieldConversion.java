package io.opencelium.core.invoker.legacy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.WarningCode;
import io.opencelium.core.invoker.XmlElement;

/**
 * The conversion of the old fields of a body or of a field. A field keeps its name, its type, its attributes
 * {@code required} and {@code nullable}, and its default value, which is its text. Each opening brace of the text that
 * starts no placeholder of an item becomes <code>\{</code>, except in the text of the top-level field {@code query} of a
 * GraphQL body, which is a query and keeps its braces.
 * <ul>
 * <li>A type that the invoker format does not have goes away, with a warning at the old field. A field without a
 * type attribute stays without it.</li>
 * <li>A field with child fields that is no array has the type {@code object}, with a warning only when its old type
 * was no type of the format.</li>
 * <li>An {@code array} field has the element {@code items}, which is mandatory. The child fields of the old array go into
 * {@code items} of the type {@code object}. The text of the old array gives 1 indexed field of the type {@code string}
 * for each part between commas, with its spaces; an empty part gives an indexed field without a default value, and an
 * empty text gives none. An array that has no child field gets {@code items} without a type.</li>
 * <li>In an XML body, the child fields of {@code __oc__attributes} become the fields {@code @name} of its parent, at the
 * place of the old field, and {@code __oc__value} becomes {@code #text}. In another body, these fields keep their
 * names.</li>
 * </ul>
 * An old part that is no field, in the place of a child field, stays as it is, so that the check names it. Each indexed
 * field and each {@code items} that the conversion adds counts against the size limit with at least the bytes that its
 * element has in the XML form, and the conversion stops at the first part after the count passed the limit.
 * <p>
 * A conversion makes 1 object for 1 body: it holds the kind of the body.
 */
final class FieldConversion {

	private static final String FIELD = "field";

	private static final String ITEMS = "items";

	private static final String NAME = "name";

	private static final String ATTRIBUTES_FIELD = "__oc__attributes";

	private static final String VALUE_FIELD = "__oc__value";

	private static final String ATTRIBUTE_PREFIX = "@";

	private static final String TEXT_FIELD = "#text";

	private static final String GRAPHQL_QUERY = "query";

	private static final char COMMA = ',';

	private static final String ARRAY = ValueType.ARRAY.typeName();

	private static final String OBJECT = ValueType.OBJECT.typeName();

	private static final String STRING = ValueType.STRING.typeName();

	/** The bytes of {@code <field index="" type="string"></field>}, an indexed field with a default value. */
	private static final int INDEXED_FIELD_MARKUP_WITH_VALUE = 38;

	/** The bytes of {@code <field index="" type="string"/>}, an indexed field without a default value. */
	private static final int INDEXED_FIELD_MARKUP = 31;

	/** The bytes of {@code <items/>}. */
	private static final int ITEMS_MARKUP = 8;

	/** The bytes of {@code <items type="object"></items>}, the element with child fields. */
	private static final int ITEMS_MARKUP_WITH_FIELDS = 29;

	private final Set<String> itemNames;

	private final boolean xml;

	private final boolean graphql;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	/**
	 * @param itemNames the names of the items of the old file
	 * @param xml       {@code true} for an XML body, which has the fields {@code __oc__attributes} and {@code __oc__value}
	 * @param graphql   {@code true} for a GraphQL request body
	 * @param warnings  the collector of the warnings of the file
	 * @param limit     the count of the bytes that the conversion adds to the XML form
	 */
	FieldConversion(Set<String> itemNames, boolean xml, boolean graphql, ConversionWarnings warnings,
			SizeLimit limit) {
		this.itemNames = itemNames;
		this.xml = xml;
		this.graphql = graphql;
		this.warnings = warnings;
		this.limit = limit;
	}

	/**
	 * @param old     the old body or field
	 * @param oldPath the element path of the old part, in the XPath form
	 * @param body    {@code true} when the old part is the body, so that its child fields are the top-level fields
	 * @return the converted child fields, in the order of the file; incomplete when the count passed the size limit
	 */
	List<XmlElement> fields(XmlElement old, String oldPath, boolean body) {
		return fields(old, new Place(null, oldPath, 0), body);
	}

	private List<XmlElement> fields(XmlElement old, Place place, boolean body) {
		List<XmlElement> converted = new ArrayList<>();
		int position = 0;
		for (XmlElement part : old.children()) {
			if (limit.passed()) {
				break;
			}
			if (!part.name().equals(FIELD)) {
				converted.add(part);
				continue;
			}
			position++;
			Place fieldPlace = new Place(place, null, position);
			String name = part.attribute(NAME);
			if (xml && ATTRIBUTES_FIELD.equals(name)) {
				attributeFields(converted, part, fieldPlace);
			}
			else if (xml && VALUE_FIELD.equals(name)) {
				converted.add(field(part, fieldPlace, TEXT_FIELD, false));
			}
			else {
				converted.add(field(part, fieldPlace, name, body));
			}
		}
		return converted;
	}

	/**
	 * Gives the converted array, a field or a body, its {@code items}, which hold the child fields of the old array.
	 *
	 * @param array    the builder of the converted array
	 * @param old      the old array
	 * @param children the converted child fields of the old array
	 */
	void items(ElementBuilder array, XmlElement old, List<XmlElement> children) {
		ElementBuilder items = new ElementBuilder(ITEMS, old.line());
		if (!children.isEmpty()) {
			items.attribute(InvokerFormat.TYPE_ATTRIBUTE, OBJECT).children(children);
		}
		if (limit.add(children.isEmpty() ? ITEMS_MARKUP : ITEMS_MARKUP_WITH_FIELDS)) {
			array.child(items.build());
		}
	}

	/** Gives the converted parent the fields {@code @name}, 1 for each child field of {@code __oc__attributes}. */
	private void attributeFields(List<XmlElement> converted, XmlElement attributes, Place attributesPlace) {
		int position = 0;
		for (XmlElement part : attributes.children()) {
			if (limit.passed()) {
				break;
			}
			if (!part.name().equals(FIELD)) {
				converted.add(part);
				continue;
			}
			position++;
			String name = part.attribute(NAME);
			converted.add(field(part, new Place(attributesPlace, null, position),
					name == null ? null : ATTRIBUTE_PREFIX + name, false));
		}
	}

	/**
	 * @param name the name of the converted field; {@code null} for a field without a name
	 * @param body {@code true} for a top-level field of a body
	 */
	private XmlElement field(XmlElement old, Place place, String name, boolean body) {
		String type = old.attribute(InvokerFormat.TYPE_ATTRIBUTE);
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
			boolean query = body && graphql && GRAPHQL_QUERY.equals(name);
			field.text(query ? old.text() : BraceEscape.escaped(old.text(), itemNames)).children(children);
		}
		return field.build();
	}

	/**
	 * Gives the array 1 indexed field for each part of its text between commas, from the index 0. The loop stops when the
	 * count of the size limit passed the limit, so that it never makes more parts than the limit permits.
	 */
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

	/**
	 * The place of an old field: the place of its parent and its position among the child fields of the parent. The
	 * element path of a field in a deep body is long, and a body can have many fields, so the path is built only when a
	 * warning needs it, and the conversion keeps 1 small object for each field and no path.
	 *
	 * @param parent   the place of the parent; {@code null} for the place of the body or of the field that the conversion
	 *                 starts at
	 * @param basePath the element path of that first place; {@code null} for the other places
	 * @param position the position of the field among the child fields of its parent, from 1; unused for the first place
	 */
	private record Place(Place parent, String basePath, int position) {

		/** @return the element path of the field, in the XPath form of the old file */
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
