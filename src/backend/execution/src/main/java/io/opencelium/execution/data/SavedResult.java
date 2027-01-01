package io.opencelium.execution.data;

import java.util.List;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachElement;
import io.opencelium.execution.data.KeptResult.EachRound;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.SecretPart;
import io.opencelium.execution.data.KeptResult.SecretVariable;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.RunJson;

/// Each text is JSON, so that 2 results with another effect on a later node never have the same text.
final class SavedResult {

	private SavedResult() {
	}

	/// The result is readable in this text, so the caller must encrypt it before it goes to the disk.
	static String textOf(KeptResult result) {
		return json(switch (result) {
			case Single(PathValue value) -> formOf(value);
			case DefinitePart(PathValue.JsonText text, _) -> List.of("part", text.text());
			case EachElement(List<PathValue> values) ->
				List.of("elements", values.stream().map(SavedResult::formOf).toList());
			case None none -> List.of("none", none.reason().name());
			case SecretPart _ -> List.of("secret-part");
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

	private static SavedText withTheResult(int loops, List<?> key, KeptResult result) {
		return new SavedText(loops, "[" + json(key) + "," + textOf(result) + "]");
	}

	private static List<Object> formOf(PathValue value) {
		return switch (value) {
			case PathValue.JsonText(String text) -> List.of("json", text);
			case PathValue.NoPlace _ -> List.of("no-place");
			case PathValue.NoResult _ -> List.of("no-result");
			case PathValue.NotReadable _ -> List.of("not-readable");
			case PathValue.AboveLimit above -> List.of("above-limit", above.limit().name());
			case PathValue.Found _ -> throw new IllegalStateException("The run keeps each value as a JSON text.");
		};
	}

	private static String json(List<?> value) {
		// Never empty: such a list has only some levels.
		return RunJson.textOf(value).orElseThrow();
	}

}
