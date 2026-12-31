package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

/// The place that a definite JSONPath names in the body of a request, whatever the body holds.
public record BodyPlace(List<Step> steps) {

	public BodyPlace {
		steps = List.copyOf(steps);
	}

	/// Gives no place for a path that can name more than 1 place, and for a text that is no path.
	public static Optional<BodyPlace> of(String jsonPath) {
		try {
			InvokerPath path = new InvokerPath(PathSource.BODY, jsonPath);
			return path.isDefinite() ? Optional.of(new BodyPlace(path.stepsToThePlace())) : Optional.empty();
		}
		catch (IllegalArgumentException noPath) {
			return Optional.empty();
		}
	}

	/// Gives nothing when the body does not have the place. No step goes into an object for which `isOneValue` is
	/// `true`, because a run gives 1 value for it.
	public Optional<Found> in(@Nullable Object body, Predicate<Map<?, ?>> isOneValue) {
		Object value = body;
		List<String> names = new ArrayList<>(steps.size());
		for (Step step : steps) {
			Object around = value;
			switch (step) {
				case Step.Member(String name)
						when around instanceof Map<?, ?> object && !isOneValue.test(object) && object.containsKey(name) -> {
					value = object.get(name);
					names.add(name);
				}
				case Step.Element element
						when around instanceof List<?> list && element.placeIn(list.size()).isPresent() -> {
					int place = element.placeIn(list.size()).getAsInt();
					value = list.get(place);
					names.add(Integer.toString(place));
				}
				case Step.Member _, Step.Element _ -> {
					return Optional.empty();
				}
			}
		}
		return Optional.of(new Found(value, names));
	}

	/// The `names` lead to the value: the names in objects, and the indexes in lists from 0.
	public record Found(@Nullable Object value, List<String> names) {

		public Found {
			names = List.copyOf(names);
		}

		/// Without the value, which can be a credential: a log line can show the text of a record.
		@Override
		public String toString() {
			return "Found[steps=" + names.size() + "]";
		}

	}

	public sealed interface Step {

		record Member(String name) implements Step {

		}

		record Element(int index) implements Step {

			/// An index below 0 counts from the end of the list.
			OptionalInt placeIn(int size) {
				int place = index < 0 ? size + index : index;
				return place >= 0 && place < size ? OptionalInt.of(place) : OptionalInt.empty();
			}

		}

	}

}
