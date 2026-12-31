package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;

/// The `split` of a node, as its preparation read it. The `place` has the names and the indexes on the way from the
/// body to the list.
///
/// @param maxItems `null` for no limit
/// @param maxBytes `null` for no limit
record ListSplit(List<String> place, @Nullable Integer maxItems, @Nullable Integer maxBytes, OnError onError,
		WhenEmpty whenEmpty) {

	ListSplit {
		place = List.copyOf(place);
	}

	NodeField field() {
		return NodeField.BODY.partAt(place);
	}

	@Nullable Object valueIn(@Nullable Object body) {
		Object value = body;
		for (String step : place) {
			value = value instanceof List<?> list ? list.get(Integer.parseInt(step)) : ((Map<?, ?>) value).get(step);
		}
		return value;
	}

	/// Copies only the objects and the lists on the way to the list, so no other part of the body exists 2 times.
	Object bodyWith(@Nullable Object body, Object list) {
		return replaced(body, 0, list);
	}

	private Object replaced(Object value, int step, Object list) {
		if (step == place.size()) {
			return list;
		}
		String name = place.get(step);
		if (value instanceof List<?> elements) {
			List<Object> copy = new ArrayList<>(elements);
			int index = Integer.parseInt(name);
			copy.set(index, replaced(copy.get(index), step + 1, list));
			return copy;
		}
		Map<Object, Object> copy = new LinkedHashMap<>((Map<?, ?>) value);
		copy.put(name, replaced(copy.get(name), step + 1, list));
		return copy;
	}

}
