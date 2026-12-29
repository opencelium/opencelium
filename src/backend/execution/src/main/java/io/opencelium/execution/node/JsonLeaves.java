package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Without recursion, because a value can have very many levels. */
final class JsonLeaves implements Iterator<Object> {

	private final Deque<Iterator<?>> open = new ArrayDeque<>();

	private boolean found;

	private Object next;

	private JsonLeaves(Object value) {
		open.push(Collections.singletonList(value).iterator());
	}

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
