package io.opencelium.execution.data;

import java.util.List;
import java.util.function.Function;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachElement;
import io.opencelium.execution.data.KeptResult.EachRound;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.SecretPart;
import io.opencelium.execution.data.KeptResult.SecretVariable;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.KeptBody;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.reference.ReferencePath;

/// Each text is JSON, so that 2 results with another effect on a later node never have the same text.
final class SavedResult {

	private SavedResult() {
	}

	/// The result is readable in this text, so the caller must encrypt it before it goes to the disk.
	static String textOf(KeptResult result) {
		return json(switch (result) {
			case Single(PathValue value) -> formOf(value);
			case DefinitePart(PathValue.JsonText text, _) -> List.of(Form.PART.name(), text.text());
			case EachElement(List<PathValue> values) ->
				List.of(Form.ELEMENTS.name(), values.stream().map(SavedResult::formOf).toList());
			case None none -> List.of(Form.NONE.name(), none.reason().name());
			case SecretPart _ -> List.of(Form.SECRET_PART.name());
			// The run builds the first one from the rounds, and the second one has a plaintext.
			case EachRound _, SecretVariable _ -> throw new IllegalStateException("The run keeps no such result.");
		});
	}

	static SavedText of(KeptValue value) {
		DataKey key = value.key();
		return withTheResult(value.loops(), List.of(key.source(), key.path().text(), key.path().indexLoops(),
				key.forRounds(), key.selectsARequest(), key.byElement(), value.rounds()), value.result());
	}

	/// The elements of a LOOP belong to the round around it.
	static SavedText ofTheList(String loop, List<Integer> rounds, List<PathValue> elements) {
		return withTheResult(rounds.size(), List.of(loop, rounds), new EachElement(elements));
	}

	/// The elements that {@link #ofTheList} wrote.
	static List<PathValue> elementsOf(SavedText saved) {
		List<?> value = (List<?>) RunJson.valueOfAnOwnText(saved.text());
		return elementsOfTheForm((List<?>) value.get(1));
	}

	/// The value that {@link #of} wrote. `parts` keeps a part of a body as the run does.
	static KeptValue valueOf(SavedText saved, Function<PathValue.JsonText, KeptBody> parts) {
		List<?> value = (List<?>) RunJson.valueOfAnOwnText(saved.text());
		List<?> key = (List<?>) value.getFirst();
		ReferencePath path = new ReferencePath((String) key.get(1),
				((List<?>) key.get(2)).stream().map(String.class::cast).toList());
		DataKey dataKey = new DataKey((String) key.get(0), path, (Boolean) key.get(3), (Boolean) key.get(4),
				(Boolean) key.get(5));
		List<Integer> rounds = ((List<?>) key.get(6)).stream().map(round -> ((Number) round).intValue()).toList();
		return new KeptValue(dataKey, saved.loops(), rounds, resultOf((List<?>) value.get(1), parts));
	}

	private static KeptResult resultOf(List<?> form, Function<PathValue.JsonText, KeptBody> parts) {
		return switch (Form.valueOf((String) form.getFirst())) {
			case PART -> {
				PathValue.JsonText text = new PathValue.JsonText((String) form.get(1));
				yield new DefinitePart(text, parts.apply(text));
			}
			case ELEMENTS -> new EachElement(elementsOfTheForm(form));
			case NONE -> new None(MissingReason.valueOf((String) form.get(1)));
			case SECRET_PART -> new SecretPart();
			case JSON, NO_PLACE, NO_RESULT, NOT_READABLE, ABOVE_LIMIT -> new Single(valueOfTheForm(form));
		};
	}

	private static List<PathValue> elementsOfTheForm(List<?> form) {
		return ((List<?>) form.get(1)).stream().map(element -> valueOfTheForm((List<?>) element)).toList();
	}

	private static PathValue valueOfTheForm(List<?> form) {
		return switch (Form.valueOf((String) form.getFirst())) {
			case JSON -> new PathValue.JsonText((String) form.get(1));
			case NO_PLACE -> new PathValue.NoPlace();
			case NO_RESULT -> new PathValue.NoResult();
			case NOT_READABLE -> new PathValue.NotReadable();
			case ABOVE_LIMIT -> new PathValue.AboveLimit(ExceededLimit.valueOf((String) form.get(1)));
			case PART, ELEMENTS, NONE, SECRET_PART -> throw new IllegalStateException("A saved element has a wrong form.");
		};
	}

	private static SavedText withTheResult(int loops, List<?> key, KeptResult result) {
		return new SavedText(loops, "[" + json(key) + "," + textOf(result) + "]");
	}

	private static List<Object> formOf(PathValue value) {
		return switch (value) {
			case PathValue.JsonText(String text) -> List.of(Form.JSON.name(), text);
			case PathValue.NoPlace _ -> List.of(Form.NO_PLACE.name());
			case PathValue.NoResult _ -> List.of(Form.NO_RESULT.name());
			case PathValue.NotReadable _ -> List.of(Form.NOT_READABLE.name());
			case PathValue.AboveLimit above -> List.of(Form.ABOVE_LIMIT.name(), above.limit().name());
			case PathValue.Found _ -> throw new IllegalStateException("The run keeps each value as a JSON text.");
		};
	}

	private static String json(List<?> value) {
		// Never empty: such a list has only some levels.
		return RunJson.textOf(value).orElseThrow();
	}

	/// The first word of a result. The working file of an earlier process has these names.
	private enum Form {

		JSON, NO_PLACE, NO_RESULT, NOT_READABLE, ABOVE_LIMIT, PART, ELEMENTS, NONE, SECRET_PART

	}

}
