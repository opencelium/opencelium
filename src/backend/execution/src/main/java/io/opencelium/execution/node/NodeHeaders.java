package io.opencelium.execution.node;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import io.opencelium.execution.request.RequestHeaders;

/**
 * The headers that a node sends. The value {@code null} gives no header, and a header that the HTTP client writes itself
 * has no effect, so neither of them can be incorrect. A header name is not case-sensitive, and the request client sends
 * only 1 header of a name.
 */
final class NodeHeaders {

	static final String CONTENT_TYPE = "Content-Type";

	/** The JSON value of each header that the node sends, by the name as the node has it. */
	private final Map<String, Object> values = new LinkedHashMap<>();

	/** @param header the JSON value of each header of the node, by name */
	NodeHeaders(Map<String, ?> header) {
		header.forEach((name, value) -> {
			if (value != null && !RequestHeaders.isWrittenByTheHttpClient(name)) {
				values.put(name, value);
			}
		});
	}

	/**
	 * @param name  the name of a header, in each case
	 * @param value the JSON value of the header
	 * @return the same headers with this value. A header that the node has keeps its name and its place.
	 */
	NodeHeaders with(String name, Object value) {
		Map<String, Object> changed = new LinkedHashMap<>(values);
		changed.put(nameLike(name).orElse(name), value);
		return new NodeHeaders(changed);
	}

	/** @return the JSON value of the header with this name in each case; {@code null} when the node does not send it */
	Object value(String name) {
		return nameLike(name).map(values::get).orElse(null);
	}

	/** @return the name as the node has it, for a name in each case; empty when the node does not send the header */
	Optional<String> nameLike(String name) {
		return values.keySet().stream().filter(name::equalsIgnoreCase).findFirst();
	}

	/** @return {@code true} when the node sends its own media type, also an incorrect one */
	boolean haveAMediaType() {
		return mediaTypeName().isPresent();
	}

	/** @return {@code true} when only a send can give the value of the header {@code Content-Type} */
	boolean haveAnOpenMediaType(NodeTexts texts) {
		return mediaTypeName().map(values::get).filter(texts::areOpen).isPresent();
	}

	/**
	 * @param texts gives the text of a header that is not open
	 * @return the value of the header {@code Content-Type}; {@code null} without this header, for a value that is no text,
	 *         because it is no media type, and for an item above a limit
	 */
	String mediaType(NodeTexts texts) {
		return mediaTypeName().map(values::get).orElse(null) instanceof String text
				? texts.ofTheReader(text).orElse(null) : null;
	}

	/** @return the JSON value of each header that the node sends */
	Collection<Object> values() {
		return values.values();
	}

	private Optional<String> mediaTypeName() {
		return nameLike(CONTENT_TYPE);
	}

	/**
	 * @param unknownFormat {@code true} when the header {@code Content-Type} gives a format that a node cannot send
	 * @param texts         gives the text of each header; of an open one, only the name counts
	 * @param errors        gets 1 error for each incorrect header; for 2 headers with 1 name, the second one is incorrect
	 * @param size          counts the name and the text of each correct header
	 * @return the text of each correct header by name; a look-up of a name is not case-sensitive. The map is complete only
	 *         without an error.
	 */
	Map<String, String> texts(boolean unknownFormat, NodeTexts texts, NodeErrors errors, RequestSize size) {
		Optional<String> incorrectMediaType = unknownFormat ? mediaTypeName() : Optional.empty();
		Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		for (Map.Entry<String, Object> header : values.entrySet()) {
			if (errors.areComplete()) {
				break;
			}
			String name = header.getKey();
			NodeField field = NodeField.header(name);
			boolean repeated = !names.add(name);
			if (incorrectMediaType.filter(name::equals).isPresent()) {
				errors.unknownFormat(field);
				continue;
			}
			if (texts.areOpen(header.getValue())) {
				continue;
			}
			texts.of(header.getValue(), field)
				.filter(text -> isCorrect(field, name, text, repeated, errors))
				.filter(text -> size.add(field, (long) name.length() + text.length()))
				.ifPresent(text -> headers.put(name, text));
		}
		return headers;
	}

	/** @return {@code false} when the header is incorrect; its field then has its error */
	private static boolean isCorrect(NodeField field, String name, String text, boolean repeated, NodeErrors errors) {
		if (!RequestHeaders.isToken(name)) {
			errors.incorrectHeaderName(field);
		}
		else if (!RequestHeaders.isValue(text)) {
			errors.incorrectCharacter(field);
		}
		else if (repeated) {
			errors.repeatedHeader(field);
		}
		else {
			return true;
		}
		return false;
	}

}
