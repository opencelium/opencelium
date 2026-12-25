package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Gives each value at each depth of a JSON value that is no object and no list, in the order of the JSON text. The
 * names of an object are no value. The iterator does not call itself, because a value can have very many levels.
 */
final class JsonLeaves implements Iterator<Object> {

	/** The objects and the lists around the next value, the inner one first. */
	private final Deque<Iterator<?>> open = new ArrayDeque<>();

	private boolean found;

	private Object next;

	private JsonLeaves(Object value) {
		open.push(Collections.singletonList(value).iterator());
	}

	/** @return the values, which can be {@code null}; only the value itself when it is no object and no list */
	static Iterable<Object> of(Object value) {
		return () -> new JsonLeaves(value);
	}

	@Override
	public boolean hasNext() {
		while (!found && !open.isEmpty()) {
			if (!open.peek().hasNext()) {
				open.pop();
				continue;
			}
			switch (open.peek().next()) {
				case Map<?, ?> object -> open.push(object.values().iterator());
				case List<?> list -> open.push(list.iterator());
				case null -> found(null);
				case Object leaf -> found(leaf);
			}
		}
		return found;
	}

	private void found(Object leaf) {
		next = leaf;
		found = true;
	}

	@Override
	public Object next() {
		if (!hasNext()) {
			throw new NoSuchElementException();
		}
		found = false;
		return next;
	}

}
