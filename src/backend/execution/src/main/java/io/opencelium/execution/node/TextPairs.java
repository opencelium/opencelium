package io.opencelium.execution.node;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.springframework.web.util.UriUtils;

/**
 * Writes JSON values as pairs of a name and a text, for example {@code state=new&tag=blue&tag=7}: the query of a URL and
 * the body of a form. The value {@code null} gives no pair, and a list gives 1 pair for each element that is not
 * {@code null}. The names and the texts are encoded, so no character of them divides 2 pairs. Each pair is counted
 * before it is kept, because a short list of numbers with an exponent can give a text of gigabytes.
 */
final class TextPairs {

	private final UnaryOperator<String> encoding;

	private final NodeTexts texts;

	private final NodeErrors errors;

	private final RequestSize size;

	private final StringBuilder pairs = new StringBuilder();

	private TextPairs(UnaryOperator<String> encoding, NodeTexts texts, NodeErrors errors, RequestSize size) {
		this.encoding = encoding;
		this.texts = texts;
		this.errors = errors;
		this.size = size;
	}

	/**
	 * @param parameters the values of the query parameters by name
	 * @param texts      gives the text of each value; an open parameter or element gives no pair
	 * @param errors     gets 1 error for each incorrect query parameter
	 * @param size       counts the names and the texts of the pairs
	 * @return the pairs in the order of the parameters; an empty text for none. They are complete only without an error.
	 */
	static String ofQuery(Map<String, ?> parameters, NodeTexts texts, NodeErrors errors, RequestSize size) {
		return new TextPairs(text -> UriUtils.encode(text, StandardCharsets.UTF_8), texts, errors, size)
			.of(parameters, NodeField::queryParameter);
	}

	/**
	 * @param fields  the values of the fields of a form by name
	 * @param fieldOf gives the field that gets the error of a value, by the name of the value
	 * @param texts   gives the text of each value; an open field or element gives no pair
	 * @param errors  gets 1 error for each incorrect field
	 * @param size    counts the names and the texts of the pairs
	 * @return the pairs in the order of the fields; an empty text for none. A space is a plus sign. The pairs are complete
	 *         only without an error.
	 */
	static String ofForm(Map<String, ?> fields, Function<String, NodeField> fieldOf, NodeTexts texts,
			NodeErrors errors, RequestSize size) {
		return new TextPairs(text -> URLEncoder.encode(text, StandardCharsets.UTF_8), texts, errors, size)
			.of(fields, fieldOf);
	}

	private String of(Map<String, ?> values, Function<String, NodeField> fieldOf) {
		for (Map.Entry<String, ?> value : values.entrySet()) {
			if (errors.areComplete()) {
				break;
			}
			addField(fieldOf.apply(value.getKey()), encoding.apply(value.getKey()), value.getValue());
		}
		return pairs.toString();
	}

	/** The first incorrect element of a list gives the 1 error of the field. */
	private void addField(NodeField field, String name, Object value) {
		Object given = RunValue.opened(texts.given(value, field));
		List<?> elements = given instanceof List<?> list ? list : Collections.singletonList(given);
		for (Object element : elements) {
			if (!addPair(field, name, texts.given(element, field))) {
				return;
			}
		}
	}

	/** @return {@code false} when the element is incorrect; the field then has its error */
	private boolean addPair(NodeField field, String name, Object element) {
		if (element == null) {
			return true;
		}
		if (RunValue.isObjectOrList(element)) {
			errors.noValues(field);
			return false;
		}
		if (texts.areOpen(element)) {
			return !texts.haveNoValueFor(element) && size.add(field, texts.charactersOfTheRunIn(element));
		}
		Optional<String> text = texts.of(element, field).map(encoding);
		if (text.isEmpty() || !size.add(field, (long) name.length() + text.get().length())) {
			return false;
		}
		if (!pairs.isEmpty()) {
			pairs.append('&');
		}
		pairs.append(name).append('=').append(text.get());
		return true;
	}

}
