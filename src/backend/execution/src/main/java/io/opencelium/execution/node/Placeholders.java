package io.opencelium.execution.node;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
		// Not Set.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashSet stays fast then.
		this.items = Collections.unmodifiableSet(new HashSet<>(items));
	}

	/**
	 * Reads each text of the node in the value, at each depth. The names of an object have no placeholder, and a value of
	 * the run has none: it is only data.
	 *
	 * @param value the value of a field of a node
	 * @return the name of each item that a placeholder names, each name 1 time, in the order of the texts
	 */
	Set<String> namesIn(Object value) {
		Set<String> names = new LinkedHashSet<>();
		for (Object leaf : JsonLeaves.of(value)) {
			switch (leaf) {
				case String text -> addNames(text, names);
				case RunText text -> text.textsOfTheNode().forEach(part -> addNames(part, names));
				case OpenValue.OfText text -> text.textsOfTheNode().forEach(part -> addNames(part, names));
				case null, default -> {
					// Another value has no text of the node.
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
	 * @param text a text of the node
	 * @return the text for a reader that must not get the value of an item: a placeholder is still its text, and an escaped
	 *         one has no backslash, as in the request
	 */
	String withoutEscapes(String text) {
		return fill(text, name -> OPEN + name + CLOSE);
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
