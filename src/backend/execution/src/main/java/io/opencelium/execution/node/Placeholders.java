package io.opencelium.execution.node;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.PlaceholderText;

final class Placeholders {

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private final Set<String> items;

	/**
	 * Keeps the set itself: many nodes can have 1 connector with very many items, and a copy for each node could fill
	 * the memory.
	 */
	Placeholders(Set<String> items) {
		this.items = items;
	}

	Set<String> namesIn(Object value) {
		Set<String> names = new LinkedHashSet<>();
		for (Object leaf : JsonLeaves.of(value)) {
			switch (leaf) {
				case String text -> addNames(text, names);
				case RunText text -> text.textsOfTheNode().forEach(part -> addNames(part, names));
				case OpenValue.OfText text -> text.textsOfTheNode().forEach(part -> addNames(part, names));
				case null, default -> {
					// A value of the run is only data, so a placeholder in it does not count.
				}
			}
		}
		return names;
	}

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

	private record Placeholder(int start, int end, String name, boolean escaped) {

	}

}
