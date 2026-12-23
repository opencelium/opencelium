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
 * The working copy of a workflow that the operations of a JSON Patch change one after the other. The workflow before the
 * patch and the values of the patch do not change: before the first change in an object or a list, the tree puts a copy
 * of it in its place. The copy holds the same parts, so the tree copies only the objects and the lists on the path of an
 * operation, and each of them 1 time or less. A small patch of a large workflow is thus cheap, and the copies of a patch
 * with many operations are never more than 1 copy of the workflow and of its own values. An add and a remove in a list
 * also move each element after the index.
 * <p>
 * A patch can put many small values into each other, so the tree can have more levels than the JSON reader permits. No
 * method uses recursion.
 * <p>
 * An operation that fails can leave a part of its change in the tree, so the caller does not use the tree after it. Each
 * path has 1 step or more.
 */
final class PatchedTree {

	private final ObjectCopy root;

	/** Each object and each list in the tree that is a copy, by the identity of the object or the list. */
	private final Map<Object, Container> copies = new IdentityHashMap<>();

	/** @param fields the fields of the workflow before the patch */
	PatchedTree(Map<String, Object> fields) {
		root = new ObjectCopy(fields);
	}

	/** @return the fields of the workflow after the last operation */
	Map<String, Object> fields() {
		return root.object;
	}

	/**
	 * Adds the value at the key of an object, also in place of a value that the key has, or before the element with the
	 * index of a list. The step {@code -} is the place after the last element.
	 *
	 * @return {@code false} when the tree has no object and no list for the value, or the list no such place
	 */
	boolean add(JsonPointer path, Object value) {
		return parentOf(path).map(parent -> parent.add(path.lastStep(), value)).orElse(false);
	}

	/** @return {@code false} when the tree has no such part */
	boolean remove(JsonPointer path) {
		Optional<Container> holder = holderOf(path);
		holder.ifPresent(parent -> parent.remove(path.lastStep()));
		return holder.isPresent();
	}

	/** @return {@code false} when the tree has no such part, because only an add makes a new one */
	boolean replace(JsonPointer path, Object value) {
		Optional<Container> holder = holderOf(path);
		holder.ifPresent(parent -> parent.set(path.lastStep(), value));
		return holder.isPresent();
	}

	/**
	 * Removes a part and then adds it at the path. Thus an index in the path is one of the list without the part.
	 *
	 * @param from the place of the part; the path is not below it
	 * @return {@code false} when the tree has no such part or no place for it
	 */
	boolean move(JsonPointer from, JsonPointer path) {
		Optional<Container> holder = holderOf(from);
		if (holder.isEmpty()) {
			return false;
		}
		Object part = holder.get().remove(from.lastStep());
		return add(path, part);
	}

	/** @return {@code true} when the tree has the part, and it is the same JSON value as the given one */
	boolean hasValue(JsonPointer path, Object value) {
		return holderOf(path).filter(parent -> JsonComparison.isSameValue(parent.get(path.lastStep()), value))
			.isPresent();
	}

	/** @return the object or the list that holds the part; nothing when the tree does not have the part */
	private Optional<Container> holderOf(JsonPointer path) {
		return parentOf(path).filter(parent -> parent.has(path.lastStep()));
	}

	/** @return the object or the list at the path without its last step; nothing when the tree has none there */
	private Optional<Container> parentOf(JsonPointer path) {
		Optional<Container> parent = Optional.of(root);
		for (String step : path.stepsToTheParent()) {
			parent = parent.flatMap(container -> copyAt(step, container));
		}
		return parent;
	}

	/** @return the copy of the object or the list at the step, which is in the tree from now on; nothing for no such part */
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

	/** @return a copy with the same parts; nothing for a value that has no parts */
	private static Optional<Container> copyOf(Object value) {
		return switch (value) {
			case Map<?, ?> object -> Optional.of(new ObjectCopy(object));
			case List<?> list -> Optional.of(new ListCopy(list));
			case null, default -> Optional.empty();
		};
	}

	/**
	 * An object or a list of the tree that an operation can change. A step is the key or the index of a part. The methods
	 * {@code get}, {@code set} and {@code remove} need a step that {@link #has} accepts.
	 */
	private sealed interface Container {

		/** @return the object or the list itself */
		Object value();

		/** @return {@code true} when the step names a part, also one that is {@code null} */
		boolean has(String step);

		Object get(String step);

		void set(String step, Object part);

		/** @return {@code false} when the step names no place for a new part */
		boolean add(String step, Object part);

		/** @return the removed part */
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

		/** The step of the place after the last element. */
		private static final String END = "-";

		/** The digits 0 to 9 without a 0 at the start. A list has no index with more than 10 digits. */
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
