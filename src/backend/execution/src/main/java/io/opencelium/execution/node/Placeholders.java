package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.PlaceholderText;

/**
 * Finds the placeholders of the items of a connector in the values of a node, outside {@code url}, which has its own
 * rules. A brace that starts no placeholder of an item is a part of the text, and so is each backslash, except the one
 * directly before such a placeholder: it gives the text of the placeholder. Thus a text without the name of an item stays
 * as it is.
 */
final class Placeholders {

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	/** The name of each item. */
	private final Set<String> items;

	/** @param items the name of each item of the connector; empty for a node without a connector */
	Placeholders(Set<String> items) {
		this.items = Set.copyOf(items);
	}

	/**
	 * Reads each text of the value, at each depth. The names of an object have no placeholder. The method does not call
	 * itself, because a value can have very many levels.
	 *
	 * @param value a JSON value
	 * @return the name of each item that a placeholder names, each name 1 time, in the order of the texts
	 */
	Set<String> namesIn(Object value) {
		Set<String> names = new LinkedHashSet<>();
		Deque<Iterator<?>> open = new ArrayDeque<>();
		open.push(Collections.singletonList(value).iterator());
		while (!open.isEmpty()) {
			if (!open.peek().hasNext()) {
				open.pop();
				continue;
			}
			switch (open.peek().next()) {
				case String text -> addNames(text, names);
				case Map<?, ?> object -> open.push(object.values().iterator());
				case List<?> list -> open.push(list.iterator());
				case null, default -> {
					// Another value has no text.
				}
			}
		}
		return names;
	}

	/**
	 * @param text    a text of the node
	 * @param valueOf gives the value of an item by its name. The method calls it for each placeholder, in the order of the
	 *                text, and it reads no placeholder in the value.
	 * @return the text with the value of each placeholder
	 * @throws RuntimeException the exception of {@code valueOf}, as it is
	 */
	String fill(String text, UnaryOperator<String> valueOf) {
		StringBuilder filled = new StringBuilder(text.length());
		int copied = 0;
		Optional<Placeholder> next = nextIn(text, copied);
		while (next.isPresent()) {
			Placeholder placeholder = next.get();
			if (placeholder.escaped()) {
				filled.append(text, copied, placeholder.start() - 1).append(text, placeholder.start(), placeholder.end());
			}
			else {
				filled.append(text, copied, placeholder.start()).append(valueOf.apply(placeholder.name()));
			}
			copied = placeholder.end();
			next = nextIn(text, copied);
		}
		return filled.append(text, copied, text.length()).toString();
	}

	/**
	 * Protects a value that goes into a field of the node and is no text of the workflow, for example a cursor. The external
	 * system decides a cursor, so no text in it may name an item.
	 *
	 * @param value a JSON value
	 * @return a copy of the value with a backslash before each placeholder of an item. So {@link #fill} gives each text of
	 *         the value as it was.
	 */
	Object escapedIn(Object value) {
		return JsonCopy.of(value, this::escaped);
	}

	private String escaped(String text) {
		StringBuilder escaped = new StringBuilder(text.length());
		int copied = 0;
		Optional<Placeholder> next = nextIn(text, copied);
		while (next.isPresent()) {
			escaped.append(text, copied, next.get().start()).append(ESCAPE);
			copied = next.get().start();
			next = nextIn(text, next.get().end());
		}
		return escaped.append(text, copied, text.length()).toString();
	}

	private void addNames(String text, Set<String> names) {
		Optional<Placeholder> next = nextIn(text, 0);
		while (next.isPresent()) {
			if (!next.get().escaped()) {
				names.add(next.get().name());
			}
			next = nextIn(text, next.get().end());
		}
	}

	/** @return the first placeholder of an item from the index on, also an escaped one */
	private Optional<Placeholder> nextIn(String text, int from) {
		int open = text.indexOf(OPEN, from);
		while (open >= 0) {
			int close = PlaceholderText.endOfItemName(text, open + 1);
			if (close < text.length() && text.charAt(close) == CLOSE) {
				String name = text.substring(open + 1, close);
				if (items.contains(name)) {
					boolean escaped = open > from && text.charAt(open - 1) == ESCAPE;
					return Optional.of(new Placeholder(open, close + 1, name, escaped));
				}
			}
			open = text.indexOf(OPEN, open + 1);
		}
		return Optional.empty();
	}

	/**
	 * A placeholder of an item in a text.
	 *
	 * @param start   the index of its opening brace
	 * @param end     the index after its closing brace
	 * @param name    the name of the item
	 * @param escaped {@code true} when a backslash is directly before it
	 */
	private record Placeholder(int start, int end, String name, boolean escaped) {

	}

}
