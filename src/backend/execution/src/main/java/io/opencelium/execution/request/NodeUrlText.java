package io.opencelium.execution.request;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;

/**
 * The URL of a node as the workflow holds it, without a reference. It can have {@code :name} parts, escapes and a fragment,
 * which is no part of a request. The URL of an {@code operation} node can also have placeholders of the items of its
 * connector.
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

	/** The URL with a backslash before each brace and colon that is a part of the text and that a reader could misread. */
	private final String text;

	/** The part of the text before the fragment. */
	private final String textOfTheRequest;

	/**
	 * @param placeholders the index of each character of the URL that is in the form of a placeholder
	 * @param items        the name of each item; another name in the form of a placeholder is a text
	 */
	private NodeUrlText(String url, BitSet placeholders, Set<String> items) {
		StringBuilder readable = new StringBuilder(url.length());
		int fragment = -1;
		int endOfAnotherName = 0;
		int i = 0;
		while (i < url.length()) {
			char character = url.charAt(i);
			if (character == ESCAPE && i + 1 < url.length() && RequestUrl.isEscapable(url.charAt(i + 1))) {
				readable.append(url, i, i + 2);
				i += 2;
				continue;
			}
			if (character == OPEN && placeholders.get(i)) {
				int end = url.indexOf(CLOSE, i) + 1;
				if (items.contains(url.substring(i + 1, end - 1))) {
					readable.append(url, i, end);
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
		this.text = readable.toString();
		this.textOfTheRequest = fragment < 0 ? text : text.substring(0, fragment);
	}

	/** @param url the URL of a {@code request} node, which has no placeholder */
	public static NodeUrlText ofRequestNode(String url) {
		return new NodeUrlText(url, new BitSet(), Set.of());
	}

	/**
	 * @param url   the URL of an {@code operation} node
	 * @param items the name of each item of its connector
	 */
	public static NodeUrlText ofOperationNode(String url, Set<String> items) {
		return new NodeUrlText(url, PlaceholderText.positionsIn(url), items);
	}

	/**
	 * @return the name of each item that a placeholder of the request URL names, in the order of the URL; not the ones of
	 *         the fragment
	 */
	public Set<String> itemNames() {
		return RequestItemNames.of(textOfTheRequest);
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
	 * Gives the address that the URL has from the public values alone. A value of another item in the user information can
	 * still change the host, so the caller compares the address of the filled URL with this one before it sends a request.
	 *
	 * @param config       the items of the config of the invoker; only the access of each item counts
	 * @param publicValues the text of each public item that has a value, by item name
	 * @return the address; empty when {@link #filledWith} gives no URL for the public values, when an item that is not
	 *         public is in the scheme, the host or the port, and when the public values before the path have more than
	 *         {@value RequestLimits#MAX_CHARACTERS} characters
	 */
	public Optional<RequestAddress> address(List<ConfigItem> config, Map<String, String> publicValues) {
		try {
			return RequestNodeUrl
				.addressOf(textBeforeThePath(new RequestAddress.Replacement(config, publicValues)));
		}
		catch (IllegalArgumentException aboveTheLimit) {
			return Optional.empty();
		}
	}

	/**
	 * Replaces each placeholder of an item by its value. The value goes into the URL as it is, and no part of it is read as
	 * a placeholder, as an escape, as a {@code :name} or as the start of the fragment. After the end of the host, each
	 * character that a URL does not permit is then encoded, also the {@code #} of a value.
	 *
	 * @param valueOf gives the value of an item by its name; the method calls it 1 time for each placeholder, in the order
	 *                of the URL
	 * @return the URL with its values; empty when it has no address: when the scheme is not {@code http} or {@code https},
	 *         when the URL has no host, and when a character is not permitted before the path
	 * @throws ItemLimitException when the encoded path and query have more than {@value RequestLimits#MAX_CHARACTERS}
	 *                            characters together. The name of a path parameter counts, and its text does not.
	 * @throws RuntimeException   the exception of {@code valueOf}, as it is
	 */
	public Optional<RequestNodeUrl> filledWith(UnaryOperator<String> valueOf) {
		String start = textBeforeThePath(valueOf);
		String pathAndQuery = textOfTheRequest.substring(RequestUrl.endOfHost(textOfTheRequest));
		// An encoded text has no brace, so a brace in the result is always the one of a path parameter.
		Map<String, String> parameters = RequestUrl.pathNames(pathAndQuery)
			.stream()
			.collect(Collectors.toMap(Function.identity(), name -> OPEN + name + CLOSE));
		AtomicLong remaining = new AtomicLong(RequestLimits.MAX_CHARACTERS);
		return RequestNodeUrl.of(start, RequestUrl.fill(pathAndQuery, part -> {
			String encoded = RequestNodeUrl
				.withEachCharacterPermitted(PlaceholderText.replacePlaceholders(part, valueOf), remaining.get());
			remaining.addAndGet(-encoded.length());
			return encoded;
		}, parameters, UnaryOperator.identity()));
	}

	/** The scheme, the user information, the host and the port with their values, and the path that a value of them has. */
	private String textBeforeThePath(UnaryOperator<String> valueOf) {
		return PlaceholderText.replacePlaceholders(
				textOfTheRequest.substring(0, RequestUrl.endOfHost(textOfTheRequest)), valueOf);
	}

}
