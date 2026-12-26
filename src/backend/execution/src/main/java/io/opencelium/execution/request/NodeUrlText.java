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
 * The URL of a node as the workflow holds it. It can have {@code :name} parts, escapes, references and a fragment, which is
 * no part of a request. The URL of an {@code operation} node can also have placeholders of the items of its connector.
 * <p>
 * A reference comes before each other rule, so its characters divide no URL and give no {@code :name}. Each reference gets
 * its text from {@link #withValues}. The text stays a part of its own there, so no operation reads a placeholder, an escape
 * or a {@code :name} in it. A backslash directly before a reference is a character of the URL, and the escape
 * <code>{##</code> gives the 2 characters <code>{#</code>, which start no fragment.
 * <p>
 * The form of a placeholder hides a {@code :name} in it, also when no item has the name. Without an item, it goes into the
 * request URL as a text, and so does each other brace. In a {@code request} node each brace is such a text, so
 * <code>{tenant:id}</code> has the {@code :name} part {@code :id} there. A backslash before a colon or an opening brace
 * gives that character.
 * <p>
 * A URL can have megabytes, so each operation goes through it a fixed number of times. The object has no text form of its
 * own, because a URL can hold a credential.
 */
public final class NodeUrlText {

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char COLON = ':';

	private static final char FRAGMENT_START = '#';

	/** The start of each reference, and of the escape for a text with these 2 characters. */
	private static final String REFERENCE_START = "{#";

	private static final String ESCAPED_REFERENCE_START = "{##";

	/**
	 * The URL with a backslash before each brace and colon that is a part of the text and that a reader could misread. In
	 * place of each reference and of each placeholder of an item, it has a placeholder with an index in {@link #parts}. So
	 * neither the name of an item nor a value of the run is in this text.
	 */
	private final String text;

	/** The part of the text before the fragment. */
	private final String textOfTheRequest;

	private final List<Part> parts;

	private NodeUrlText(String text, String textOfTheRequest, List<Part> parts) {
		this.text = text;
		this.textOfTheRequest = textOfTheRequest;
		this.parts = parts;
	}

	/**
	 * @param placeholders the index of each character of the URL that is in the form of a placeholder
	 * @param items        the name of each item; another name in the form of a placeholder is a text
	 */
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
	 * Takes the backslashes at the end out of the text, because a reader would read the last one and the next brace as an
	 * escape. Each of them is a character of the URL: the backslash of an escape has another character after it.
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

	/** @param url the URL of a {@code request} node, which has no placeholder. Each reference in it has a closing brace. */
	public static NodeUrlText ofRequestNode(String url) {
		return of(url, new BitSet(), Set.of());
	}

	/**
	 * @param url   the URL of an {@code operation} node. Each reference in it has a closing brace.
	 * @param items the name of each item of its connector
	 */
	public static NodeUrlText ofOperationNode(String url, Set<String> items) {
		return of(url, PlaceholderText.positionsIn(url), items);
	}

	/** @return a full URL that only a run can give, for example as the result of a script. {@link #withValues} gets it. */
	public static NodeUrlText ofAValueOfTheRun() {
		StringBuilder readable = new StringBuilder();
		List<Part> parts = new ArrayList<>();
		addPart(new Part.OfReference(""), readable, parts);
		String text = readable.toString();
		return new NodeUrlText(text, text, parts);
	}

	/**
	 * @return {@code true} when a reference of the URL, or the full URL, has no value yet; the URL then gives no address and
	 *         no request
	 */
	public boolean isOpen() {
		return parts.stream().anyMatch(Part.OfReference.class::isInstance);
	}

	/**
	 * @param values the text of the value of each reference, in the order of the URL; only the full URL for
	 *               {@link #ofAValueOfTheRun}
	 * @return the same URL with these texts. It is not open.
	 */
	public NodeUrlText withValues(List<String> values) {
		Iterator<String> next = values.iterator();
		List<Part> filled = parts.stream()
			.map(part -> part instanceof Part.OfReference(String before) ? new Part.OfValue(before + next.next()) : part)
			.toList();
		return new NodeUrlText(text, textOfTheRequest, filled);
	}

	/**
	 * @return the name of each item that a placeholder of the request URL names, in the order of the URL; not the ones of
	 *         the fragment
	 */
	public Set<String> itemNames() {
		Set<String> names = new LinkedHashSet<>();
		for (String index : RequestItemNames.of(textOfTheRequest)) {
			if (partAt(index) instanceof Part.OfItem(String name)) {
				names.add(name);
			}
		}
		return names;
	}

	/** @return the name of each {@code :name} part in the path, each name 1 time, also of a part that is in the fragment */
	public Set<String> pathNames() {
		return RequestUrl.pathNames(text);
	}

	/**
	 * A small URL can name 1 path parameter very many times. The caller can thus find the size of the request URL before
	 * it makes the URL.
	 *
	 * @return how many times the text of each path parameter goes into the request URL, by name; a name that is only in
	 *         the fragment is not in the map
	 */
	public Map<String, Integer> pathCopies() {
		return RequestUrl.pathCopies(textOfTheRequest);
	}

	/**
	 * Gives the address that the URL has from its own text, from the values of its references and from the public values. A
	 * value of another item in the user information can still change the host, so the caller compares the address of the
	 * filled URL with this one before it sends a request.
	 *
	 * @param connector gives the access of each item and the text of each public item that has a value
	 * @return the address; empty when {@link #filledWith} gives no URL for the public values, when an item that is not
	 *         public is in the scheme, the host or the port, and when the public values before the path have more than
	 *         {@value RequestLimits#MAX_CHARACTERS} characters
	 * @throws IllegalStateException when the URL {@link #isOpen}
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

	/**
	 * Replaces each placeholder of an item by its value. The value goes into the URL as it is, as the value of a reference
	 * does, and no part of it is read as a placeholder, as an escape, as a {@code :name} or as the start of the fragment.
	 * After the end of the host, each character that a URL does not permit is then encoded, also the {@code #} of a value.
	 *
	 * @param valueOf gives the value of an item by its name; the method calls it 1 time for each placeholder, in the order
	 *                of the URL
	 * @return the URL with its values; empty when it has no address: when the scheme is not {@code http} or {@code https},
	 *         when the URL has no host, and when a character is not permitted before the path
	 * @throws ItemLimitException    when the encoded path and query have more than {@value RequestLimits#MAX_CHARACTERS}
	 *                               characters together. The name of a path parameter counts, and its text does not.
	 * @throws IllegalStateException when the URL {@link #isOpen}
	 * @throws RuntimeException      the exception of {@code valueOf}, as it is
	 */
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

	/** The scheme, the user information, the host and the port with their values, and the path that a value of them has. */
	private String textBeforeThePath(UnaryOperator<String> texts) {
		return PlaceholderText.replacePlaceholders(
				textOfTheRequest.substring(0, RequestUrl.endOfHost(textOfTheRequest)), texts);
	}

	/**
	 * @param valueOf gives the value of an item by its name
	 * @return gives the text of a part by its index in the text of the URL
	 */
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

	/** A part of the URL whose text is not in the text of the URL. */
	private sealed interface Part {

		/** @param name the name of the item of a placeholder */
		record OfItem(String name) implements Part {

		}

		/**
		 * A reference without its value, or the full URL that only a run can give.
		 *
		 * @param before the backslashes directly before the reference
		 */
		record OfReference(String before) implements Part {

		}

		/** @param text the text of the value of a reference, with the backslashes before the reference */
		record OfValue(String text) implements Part {

			/** Without the text: a log line shows a record, and a value of the run can be a credential. */
			@Override
			public String toString() {
				return "OfValue[length=" + text.length() + "]";
			}

		}

	}

}
