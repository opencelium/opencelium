package io.opencelium.core.workflow.edit;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import io.opencelium.core.workflow.shared.JsonComparison;

/**
 * A patch can put values into each other, so the tree can have more levels than the JSON reader permits: no method may
 * use recursion. An operation that fails can leave a part of its change, so the caller must not use the tree after it.
 */
final class PatchedTree {

	private final ObjectCopy root;

	/**
	 * With it, the tree copies each object and each list 1 time or less, also for many operations on a large list. By
	 * identity, because the content of a copy changes.
	 */
	private final Map<Object, Container> copies = new IdentityHashMap<>();

	PatchedTree(Map<String, Object> fields) {
		root = new ObjectCopy(fields);
	}

	Map<String, Object> fields() {
		return root.object;
	}

	boolean add(JsonPointer path, Object value) {
		return parentOf(path).map(parent -> parent.add(path.lastStep(), value)).orElse(false);
	}

	boolean remove(JsonPointer path) {
		Optional<Container> holder = holderOf(path);
		holder.ifPresent(parent -> parent.remove(path.lastStep()));
		return holder.isPresent();
	}

	boolean replace(JsonPointer path, Object value) {
		Optional<Container> holder = holderOf(path);
		holder.ifPresent(parent -> parent.set(path.lastStep(), value));
		return holder.isPresent();
	}

	boolean move(JsonPointer from, JsonPointer path) {
		Optional<Container> holder = holderOf(from);
		if (holder.isEmpty()) {
			return false;
		}
		Object part = holder.get().remove(from.lastStep());
		return add(path, part);
	}

	boolean hasValue(JsonPointer path, Object value) {
		return holderOf(path).filter(parent -> JsonComparison.isSameValue(parent.get(path.lastStep()), value))
			.isPresent();
	}

	private Optional<Container> holderOf(JsonPointer path) {
		return parentOf(path).filter(parent -> parent.has(path.lastStep()));
	}

	private Optional<Container> parentOf(JsonPointer path) {
		Optional<Container> parent = Optional.of(root);
		for (String step : path.stepsToTheParent()) {
			parent = parent.flatMap(container -> copyAt(step, container));
		}
		return parent;
	}

	private Optional<Container> copyAt(String step, Container parent) {
		if (!parent.has(step)) {
			return Optional.empty();
		}
		Object part = parent.get(step);
		if (copies.containsKey(part)) {
			return Optional.of(copies.get(part));
		}
		Optional<Container> copy = copyOf(part);
		copy.ifPresent(container -> {
			parent.set(step, container.value());
			copies.put(container.value(), container);
		});
		return copy;
	}

	private static Optional<Container> copyOf(Object value) {
		return switch (value) {
			case Map<?, ?> object -> Optional.of(new ObjectCopy(object));
			case List<?> list -> Optional.of(new ListCopy(list));
			case null, default -> Optional.empty();
		};
	}

	private sealed interface Container {

		Object value();

		boolean has(String step);

		Object get(String step);

		void set(String step, Object part);

		boolean add(String step, Object part);

		Object remove(String step);

	}

	private static final class ObjectCopy implements Container {

		private final Map<String, Object> object = new LinkedHashMap<>();

		ObjectCopy(Map<?, ?> source) {
			source.forEach((key, part) -> object.put((String) key, part));
		}

		@Override
		public Object value() {
			return object;
		}

		@Override
		public boolean has(String step) {
			return object.containsKey(step);
		}

		@Override
		public Object get(String step) {
			return object.get(step);
		}

		@Override
		public void set(String step, Object part) {
			object.put(step, part);
		}

		@Override
		public boolean add(String step, Object part) {
			object.put(step, part);
			return true;
		}

		@Override
		public Object remove(String step) {
			return object.remove(step);
		}

	}

	private static final class ListCopy implements Container {

		private static final String END = "-";

		private static final Pattern INDEX = Pattern.compile("0|[1-9][0-9]{0,9}");

		private final List<Object> list;

		ListCopy(List<?> source) {
			list = new ArrayList<>(source);
		}

		@Override
		public Object value() {
			return list;
		}

		@Override
		public boolean has(String step) {
			return isIndexBelow(list.size(), step);
		}

		@Override
		public Object get(String step) {
			return list.get(Integer.parseInt(step));
		}

		@Override
		public void set(String step, Object part) {
			list.set(Integer.parseInt(step), part);
		}

		@Override
		public boolean add(String step, Object part) {
			if (step.equals(END)) {
				list.add(part);
				return true;
			}
			if (!isIndexBelow(list.size() + 1, step)) {
				return false;
			}
			list.add(Integer.parseInt(step), part);
			return true;
		}

		@Override
		public Object remove(String step) {
			return list.remove(Integer.parseInt(step));
		}

		private static boolean isIndexBelow(int limit, String step) {
			return INDEX.matcher(step).matches() && Long.parseLong(step) < limit;
		}

	}

}
