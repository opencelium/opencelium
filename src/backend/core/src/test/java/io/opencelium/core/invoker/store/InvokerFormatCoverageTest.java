package io.opencelium.core.invoker.store;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.InvokerFormat.Attribute;
import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat.TextKind;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The description of the invoker format is the 1 source of its structure, and the storage mapping keeps each part of
 * it. The test walks the description and the document of a model with each element and each attribute of the format,
 * side by side, so that a new element or attribute of the description without a field in the document fails the build.
 * The document has the names of the JSON form:
 * <ol>
 * <li>An attribute is a field of the object of its element. An attribute of a list element is a field of the object
 * of the parent element, for example {@code test}.</li>
 * <li>A list element is an array with its name. An element with only a text is a text with its name.</li>
 * <li>A child element that repeats without a list element is an array with the name and an {@code s}, for example
 * {@code fields} and {@code errorIfs}.</li>
 * <li>The text of each other element is the field {@code value}.</li>
 * <li>The element {@code body} is the field {@code schema}.</li>
 * </ol>
 * A typed default value, the text of an element with a type, is kept as its text.
 */
class InvokerFormatCoverageTest {

	private static final InvokerFormat FORMAT = InvokerFormat.version1();

	private static final String BODY_ELEMENT = "body";

	private static final String SCHEMA_FIELD = "schema";

	private static final String TEXT_FIELD = "value";

	private static final String PLURAL_END = "s";

	@Test
	void toDocumentHoldsEachElementAndEachAttributeOfTheFormatByItsJsonNameWhenTheModelHasEachPart() {
		Map<Element, Visit> visits = walk();

		List<String> missing = new ArrayList<>();
		for (Element element : descriptions()) {
			Visit visit = visits.get(element);
			if (visit == null) {
				missing.add(element.name() + ": no object in the document");
				continue;
			}
			for (Attribute attribute : element.attributes()) {
				if (noneHas(visit.attributeHolders(), attribute.name())) {
					missing.add(element.name() + "/@" + attribute.name());
				}
			}
			if (isList(element)) {
				continue;
			}
			for (Child child : element.children()) {
				String field = fieldName(element, child);
				if (noneHas(visit.objects(), field)) {
					missing.add(element.name() + "/" + child.element() + " as the field " + field);
				}
			}
			if (element.text() != TextKind.NONE && noneHas(visit.objects(), TEXT_FIELD)) {
				missing.add(element.name() + "/text() as the field " + TEXT_FIELD);
			}
		}
		assertThat(missing).as("the parts of the format without a field in the document").isEmpty();
	}

	@Test
	void toDocumentHoldsEachTypedDefaultValueAsItsTextWhenTheModelHasEachPart() {
		Map<Element, Visit> visits = walk();

		List<Element> typed = descriptions().stream().filter(element -> element.text() == TextKind.TYPED).toList();
		assertThat(typed).as("the elements with a typed default value").isNotEmpty();
		for (Element element : typed) {
			Visit visit = visits.get(element);
			assertThat(visit).as("the objects of the element %s", element.name()).isNotNull();
			List<Object> values = visit.objects().stream().map(object -> object.get(TEXT_FIELD))
				.filter(value -> value != null).toList();
			assertThat(values).as("the default values of the element %s", element.name()).isNotEmpty()
				.allSatisfy(value -> assertThat(value).isInstanceOf(String.class));
		}
	}

	/** The document of the model with each part, as the database gives it back, walked from the root element. */
	private static Map<Element, Visit> walk() {
		Document document = InvokerModels
			.throughBson(InvokerStorageMapping.toDocument(InvokerModels.withEachPart()));
		Map<Element, Visit> visits = new LinkedHashMap<>();
		visit(FORMAT.rootElement(), List.of(document), visits);
		return visits;
	}

	/**
	 * @param element the description of an element that is an object in the document
	 * @param objects the objects of the element in the document, found at this step of the walk
	 */
	private static void visit(Element element, List<Map<String, Object>> objects, Map<Element, Visit> visits) {
		Visit own = visits.computeIfAbsent(element, key -> new Visit());
		own.objects().addAll(objects);
		own.attributeHolders().addAll(objects);
		for (Child child : element.children()) {
			Element described = FORMAT.element(element.name(), child.element()).orElseThrow();
			if (isTextOnly(described)) {
				continue;
			}
			List<Object> values = objects.stream().map(object -> object.get(fieldName(element, child))).toList();
			if (isList(described)) {
				visits.computeIfAbsent(described, key -> new Visit()).attributeHolders().addAll(objects);
				Child item = described.children().get(0);
				Element itemElement = FORMAT.element(described.name(), item.element()).orElseThrow();
				if (!isTextOnly(itemElement)) {
					visitAll(itemElement, values, visits);
				}
			}
			else {
				visitAll(described, values, visits);
			}
		}
	}

	/** Visits the objects of the values: an object, or each object of an array. */
	private static void visitAll(Element element, List<Object> values, Map<Element, Visit> visits) {
		List<Map<String, Object>> objects = new ArrayList<>();
		for (Object value : values) {
			if (value instanceof List<?> list) {
				list.forEach(item -> addObject(item, objects));
			}
			else {
				addObject(value, objects);
			}
		}
		if (!objects.isEmpty()) {
			visit(element, objects, visits);
		}
	}

	@SuppressWarnings("unchecked")
	private static void addObject(Object value, List<Map<String, Object>> objects) {
		if (value instanceof Map<?, ?> object) {
			objects.add((Map<String, Object>) object);
		}
	}

	/** The name of the field of a child element in the object of its parent, by the names of the JSON form. */
	private static String fieldName(Element parent, Child child) {
		Element described = FORMAT.element(parent.name(), child.element()).orElseThrow();
		if (child.element().equals(BODY_ELEMENT)) {
			return SCHEMA_FIELD;
		}
		if (!isList(described) && !isTextOnly(described) && child.max() > 1) {
			return child.element() + PLURAL_END;
		}
		return child.element();
	}

	/** Each description of the format that is not an element with only a text, from the root element down. */
	private static Set<Element> descriptions() {
		Set<Element> found = new LinkedHashSet<>();
		collect(FORMAT.rootElement(), found);
		return found;
	}

	private static void collect(Element element, Set<Element> found) {
		if (isTextOnly(element) || !found.add(element)) {
			return;
		}
		for (Child child : element.children()) {
			collect(FORMAT.element(element.name(), child.element()).orElseThrow(), found);
		}
	}

	private static boolean noneHas(List<Map<String, Object>> objects, String field) {
		return objects.stream().noneMatch(object -> object.get(field) != null);
	}

	/** An element that only holds a list of 1 kind of child, for example the config. */
	private static boolean isList(Element element) {
		return element.text() == TextKind.NONE && element.children().size() == 1
				&& element.children().get(0).max() == Integer.MAX_VALUE;
	}

	/** An element with a text, no attribute and no child element, for example the name. */
	private static boolean isTextOnly(Element element) {
		return element.text() != TextKind.NONE && element.attributes().isEmpty() && element.children().isEmpty();
	}

	/**
	 * What the walk found for 1 description of an element.
	 *
	 * @param objects          the objects of the element in the document; none for a list element
	 * @param attributeHolders the objects that hold the attributes of the element: its own objects, and the objects of
	 *                         the parent element for a list element
	 */
	private record Visit(List<Map<String, Object>> objects, List<Map<String, Object>> attributeHolders) {

		Visit() {
			this(new ArrayList<>(), new ArrayList<>());
		}

	}

}
