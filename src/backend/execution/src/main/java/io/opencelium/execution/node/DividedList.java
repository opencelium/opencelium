package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CancellationException;
import java.util.function.UnaryOperator;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.path.RunJson;

/// The list that a node with `split` sends in more than 1 request, with the size of each element in its JSON text. It
/// is a list of the run, or the description of 1 element with the values of each element. No request copies an element.
final class DividedList {

	private final ListSplit split;

	private final List<?> elements;

	/// In UTF-8. A larger size than an `int` has is above each limit of bytes, so it stays at the largest one.
	private final int[] bytes;

	/// `null` for a list of the run. The elements of a description keep the texts of the node, in which a placeholder
	/// counts, apart from the values of the run.
	private final @Nullable UnaryOperator<String> textsOfTheNode;

	private DividedList(ListSplit split, List<?> elements, int[] bytes, @Nullable UnaryOperator<String> textsOfTheNode) {
		this.split = split;
		this.elements = elements;
		this.bytes = bytes;
		this.textsOfTheNode = textsOfTheNode;
	}

	/// Writes each element 1 time at its depth in the body, so that no request fails at its write after the requests
	/// before it, and keeps only the size. A stop of the run ends this between 2 elements. Empty for an element with
	/// too many levels.
	static Optional<DividedList> of(ListSplit split, List<?> elements,
			@Nullable UnaryOperator<String> textsOfTheNode) {
		Object[] element = new Object[1];
		Object around = Arrays.asList(element);
		for (int level = 0; level < split.place().size(); level++) {
			around = List.of(around);
		}
		// Each list around the element adds its 2 brackets.
		int brackets = 2 * (split.place().size() + 1);
		int[] bytes = new int[elements.size()];
		int index = 0;
		Pauses pauses = new Pauses();
		for (Object next : elements) {
			if (Thread.currentThread().isInterrupted()) {
				throw new CancellationException("The thread was interrupted during the examination of a list.");
			}
			// With each placeholder as its text in the node, because only the send has its value.
			element[0] = textsOfTheNode == null ? next : RunValue.jsonOf(next, textsOfTheNode);
			OptionalLong written = RunJson.utf8BytesOf(around);
			if (written.isEmpty()) {
				return Optional.empty();
			}
			bytes[index++] = (int) Math.min(written.getAsLong() - brackets, Integer.MAX_VALUE);
			pauses.letOtherRunsWork();
		}
		return Optional.of(new DividedList(split, elements, bytes, textsOfTheNode));
	}

	ListSplit split() {
		return split;
	}

	/// The requests of the list in their order. `emptyBody` is the size of the body with an empty list at its place.
	/// A request gets the next elements until 1 more goes above `maxItems` or `maxBytes`, and an element that is too
	/// large alone has a request of its own.
	List<Part> parts(long emptyBody) {
		if (elements.isEmpty()) {
			return split.whenEmpty() == WhenEmpty.SEND ? List.of(new Part(0, 0, isTooLarge(emptyBody))) : List.of();
		}
		int mostItems = split.maxItems() == null ? elements.size() : split.maxItems();
		List<Part> parts = new ArrayList<>();
		for (int from = 0; from < elements.size();) {
			long size = emptyBody + bytes[from];
			boolean tooLarge = isTooLarge(size);
			int to = from + 1;
			// The 1 is the comma before the next element.
			while (!tooLarge && to < elements.size() && to - from < mostItems && !isTooLarge(size + 1 + bytes[to])) {
				size += 1 + bytes[to];
				to++;
			}
			parts.add(new Part(from, to, tooLarge));
			from = to;
		}
		return List.copyOf(parts);
	}

	private boolean isTooLarge(long size) {
		return split.maxBytes() != null && size > split.maxBytes();
	}

	Object bodyOf(Object body, Part part) {
		return split.bodyWith(body, textsOfTheNode == null ? new RunValue(elementsOf(part)) : elementsOf(part));
	}

	/// For a filled request, whose values have no mark of a value of the run.
	Object filledBodyOf(Object body, Part part) {
		return split.bodyWith(body,
				textsOfTheNode == null ? elementsOf(part) : RunValue.jsonOf(elementsOf(part), textsOfTheNode));
	}

	private List<?> elementsOf(Part part) {
		return elements.subList(part.from(), part.to());
	}

	/// The number of the element of a part that is too large; `null` for the empty list, which has none.
	@Nullable Integer elementOf(Part part) {
		return elements.isEmpty() ? null : part.from();
	}

	/// Without the elements, which can be credentials: a log line can show the text of a record.
	@Override
	public String toString() {
		return "DividedList[elements=" + elements.size() + "]";
	}

	/// The elements `from` up to, and without, `to` of the list in 1 request.
	record Part(int from, int to, boolean tooLarge) {

	}

}
