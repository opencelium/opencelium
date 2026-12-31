package io.opencelium.execution.node;

import java.io.Writer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;

import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.path.RunJson;

/// The list of the run that a node with `split` sends in more than 1 request. No request copies an element.
record DividedList(ListSplit split, List<?> elements) {

	int numberOfRequests() {
		if (elements.isEmpty()) {
			return split.whenEmpty() == WhenEmpty.SEND ? 1 : 0;
		}
		return split.maxItems() == null ? 1 : (elements.size() - 1) / split.maxItems() + 1;
	}

	Object bodyOfRequest(Object body, int index) {
		int perRequest = split.maxItems() == null ? elements.size() : split.maxItems();
		int from = index * perRequest;
		int to = from + Math.min(perRequest, elements.size() - from);
		return split.bodyWith(body, new RunValue(elements.subList(from, to)));
	}

	/// Writes each element at its depth in the body, so that no request fails at its write after the requests before
	/// it. A stop of the run ends this between 2 elements.
	boolean canEachElementBeWritten() {
		Object[] element = new Object[1];
		Object around = Arrays.asList(element);
		for (int level = 0; level < split.place().size(); level++) {
			around = List.of(around);
		}
		Pauses pauses = new Pauses();
		for (Object next : elements) {
			if (Thread.currentThread().isInterrupted()) {
				throw new CancellationException("The thread was interrupted during the examination of a list.");
			}
			element[0] = next;
			if (!RunJson.write(around, Writer.nullWriter(), Number::toString)) {
				return false;
			}
			pauses.letOtherRunsWork();
		}
		return true;
	}

	/// Without the elements, which can be credentials: a log line can show the text of a record.
	@Override
	public String toString() {
		return "DividedList[elements=" + elements.size() + "]";
	}

}
