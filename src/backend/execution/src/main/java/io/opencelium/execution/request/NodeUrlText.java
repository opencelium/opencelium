package io.opencelium.execution.request;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * No record and no {@code toString()}: the URL can hold a credential. A URL can have megabytes, so each operation must
 * go through it a fixed number of times.
 */
public final class NodeUrlText {

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char COLON = ':';

	private static final char FRAGMENT_START = '#';

	private static final String REFERENCE_START = "{#";

	private static final String ESCAPED_REFERENCE_START = "{##";

	/**
	 * In place of each reference and of each placeholder of an item, it has a placeholder with an index in
	 * {@link #parts}, so that no operation reads a value as a part of the form of the URL. Each other opening brace has
	 * a backslash.
	 */
	private final String text;

	private final String textOfTheRequest;

	private final List<Part> parts;

	private NodeUrlText(String text, String textOfTheRequest, List<Part> parts) {
		this.text = text;
		this.textOfTheRequest = textOfTheRequest;
		this.parts = parts;
	}

	private static NodeUrlText of(String url, BitSet placeholders, Set<String> items) {
		StringBuilder readable = new StringBuilder(url.length());
		List<Part> parts = new ArrayList<>();
		int fragment = -1;
		int endOfAnotherName = 0;
		int i = 0;
		while (i < url.length()) {
			char character = url.charAt(i);
			if (url.startsWith(ESCAPED_REFERENCE_START, i)) {
				readable.append(ESCAPE).append(REFERENCE_START);
				i += ESCAPED_REFERENCE_START.length();
				continue;
			}
			if (url.startsWith(REFERENCE_START, i)) {
				addPart(new Part.OfReference(withoutBackslashesAtTheEnd(readable)), readable, parts);
				i = endOfReference(url, i);
				continue;
			}
			// A backslash directly before a reference is no escape, but a character of the URL.
			if (character == ESCAPE && i + 1 < url.length() && RequestUrl.isEscapable(url.charAt(i + 1))
					&& !url.startsWith(REFERENCE_START, i + 1)) {
				readable.append(url, i, i + 2);
				i += 2;
				continue;
			}
			if (character == OPEN && placeholders.get(i)) {
				int end = url.indexOf(CLOSE, i) + 1;
				String name = url.substring(i + 1, end - 1);
				if (items.contains(name)) {
					addPart(new Part.OfItem(name), readable, parts);
					i = end;
					continue;
				}
				// Each colon before this end gets a backslash: the form of a placeholder hides a path parameter, also
				// when no item has the name.
				endOfAnotherName = end;
			}
			if (character == OPEN || character == COLON && i < endOfAnotherName) {
				readable.append(ESCAPE);
			}
			else if (character == FRAGMENT_START && fragment < 0) {
				fragment = readable.length();
			}
			readable.append(character);
			i++;
		}
		String text = readable.toString();
		return new NodeUrlText(text, fragment < 0 ? text : text.substring(0, fragment), parts);
	}

	private static void addPart(Part part, StringBuilder readable, List<Part> parts) {
		readable.append(OPEN).append(parts.size()).append(CLOSE);
		parts.add(part);
	}

	/**
	 * Each of these backslashes is a character of the URL. Directly before the brace of a placeholder, a reader would
	 * take the last one as an escape.
	 */
	private static String withoutBackslashesAtTheEnd(StringBuilder readable) {
		int end = readable.length();
		while (end > 0 && readable.charAt(end - 1) == ESCAPE) {
			end--;
		}
		String backslashes = readable.substring(end);
		readable.setLength(end);
		return backslashes;
	}

	private static int endOfReference(String url, int start) {
		int end = WorkflowReference.endOf(url, start);
		if (end < 0) {
			throw new IllegalArgumentException("The URL has a reference without a closing brace.");
		}
		return end;
	}

	public static NodeUrlText ofRequestNode(String url) {
		return of(url, new BitSet(), Set.of());
	}

	public static NodeUrlText ofOperationNode(String url, Set<String> items) {
		return of(url, PlaceholderText.positionsIn(url), items);
	}

	public static NodeUrlText ofAValueOfTheRun() {
		StringBuilder readable = new StringBuilder();
		List<Part> parts = new ArrayList<>();
		addPart(new Part.OfReference(""), readable, parts);
		String text = readable.toString();
		return new NodeUrlText(text, text, parts);
	}

	public boolean isOpen() {
		return parts.stream().anyMatch(Part.OfReference.class::isInstance);
	}

	public NodeUrlText withValues(List<String> values) {
		Iterator<String> next = values.iterator();
		List<Part> filled = parts.stream()
			.map(part -> part instanceof Part.OfReference(String before) ? new Part.OfValue(before + next.next()) : part)
			.toList();
		return new NodeUrlText(text, textOfTheRequest, filled);
	}

	public Set<String> itemNames() {
		Set<String> names = new LinkedHashSet<>();
		for (String index : RequestItemNames.of(textOfTheRequest)) {
			if (partAt(index) instanceof Part.OfItem(String name)) {
				names.add(name);
			}
		}
		return names;
	}

	public Set<String> pathNames() {
		return RequestUrl.pathNames(text);
	}

	/**
	 * A small URL can name 1 path parameter very many times, so the caller must limit the size of the request URL
	 * before it makes this URL.
	 */
	public Map<String, Integer> pathCopies() {
		return RequestUrl.pathCopies(textOfTheRequest);
	}

	/**
	 * A value that is not public can still change the host when it is in the user information. So the caller must
	 * compare the address of the filled URL with this one before it sends a request.
	 */
	public Optional<RequestAddress> address(SharedConnector connector) {
		try {
			return RequestNodeUrl
				.addressOf(textBeforeThePath(textsOfTheParts(new RequestAddress.Replacement(connector))));
		}
		catch (IllegalArgumentException aboveTheLimit) {
			return Optional.empty();
		}
	}

	public Optional<RequestNodeUrl> filledWith(UnaryOperator<String> valueOf) {
		UnaryOperator<String> texts = textsOfTheParts(valueOf);
		String start = textBeforeThePath(texts);
		String pathAndQuery = textOfTheRequest.substring(RequestUrl.endOfHost(textOfTheRequest));
		// An encoded text has no brace, so a brace in the result is always the one of a path parameter.
		Map<String, String> parameters = RequestUrl.pathNames(pathAndQuery)
			.stream()
			.collect(Collectors.toMap(Function.identity(), name -> OPEN + name + CLOSE));
		AtomicLong remaining = new AtomicLong(RequestLimits.MAX_CHARACTERS);
		return RequestNodeUrl.of(start, RequestUrl.fill(pathAndQuery, part -> {
			String encoded = RequestNodeUrl
				.withEachCharacterPermitted(PlaceholderText.replacePlaceholders(part, texts), remaining.get());
			remaining.addAndGet(-encoded.length());
			return encoded;
		}, parameters, UnaryOperator.identity()));
	}

	private String textBeforeThePath(UnaryOperator<String> texts) {
		return PlaceholderText.replacePlaceholders(
				textOfTheRequest.substring(0, RequestUrl.endOfHost(textOfTheRequest)), texts);
	}

	private UnaryOperator<String> textsOfTheParts(UnaryOperator<String> valueOf) {
		return index -> switch (partAt(index)) {
			case Part.OfItem(String name) -> valueOf.apply(name);
			case Part.OfValue(String value) -> value;
			case Part.OfReference _ -> throw new IllegalStateException("The URL has a reference without a value.");
		};
	}

	private Part partAt(String index) {
		return parts.get(Integer.parseInt(index));
	}

	private sealed interface Part {

		record OfItem(String name) implements Part {

		}

		record OfReference(String before) implements Part {

		}

		record OfValue(String text) implements Part {

			/** Without the text, which can be a credential: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "OfValue[length=" + text.length() + "]";
			}

		}

	}

}
