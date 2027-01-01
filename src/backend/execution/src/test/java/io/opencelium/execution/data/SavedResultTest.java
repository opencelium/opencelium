package io.opencelium.execution.data;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachElement;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.SecretPart;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.PathValue.AboveLimit;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.PathValue.NoPlace;
import io.opencelium.execution.path.PathValue.NoResult;
import io.opencelium.execution.path.PathValue.NotReadable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The next process makes the execution data again from this text. So 2 results with another effect on a later node must never
/// have the same text, and a number must keep each digit.
class SavedResultTest {

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void textOfGivesAnotherTextForEachResultWhenTheyHaveAnotherEffectOnALaterNode() {
		List<KeptResult> results = List.of(
				// The text of 1 value looks like another kind of result.
				single("null"), single("true"), single("9001"), single("9002"), single("\"9001\""), single("\"\""),
				single("\"no-place\""), single("[]"), single("[9001,9002]"), single("{}"),
				new Single(new NoPlace()), new Single(new NoResult()), new Single(new NotReadable()),
				new Single(new AboveLimit(ExceededLimit.TIME)), new Single(new AboveLimit(ExceededLimit.MEMORY)),
				new None(MissingReason.NOT_EXECUTED), new None(MissingReason.NO_PART), new SecretPart(),
				new EachElement(List.of()), new EachElement(List.of(new JsonText("9001"))),
				new EachElement(List.of(new JsonText("9001"), new JsonText("9002"))),
				new EachElement(List.of(new JsonText("[9001,9002]"))),
				new EachElement(List.of(new JsonText("9001"), new NoPlace())),
				new EachElement(List.of(new NoPlace(), new JsonText("9001"))),
				new EachElement(List.of(new JsonText("\"a\",\"b\""))),
				new EachElement(List.of(new JsonText("\"a\""), new JsonText("\"b\""))));

		Set<String> texts = new HashSet<>();
		results.forEach(result -> assertTrue(texts.add(SavedResult.textOf(result)),
				"result " + texts.size() + " has the text of an earlier one"));
		assertEquals(results.size(), texts.size());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "9001", "12345678901234567890.123456789012345678901", "1.50", "1E+400" })
	void textOfKeepsEachDigitWhenTheValueIsANumber(String number) {
		String single = SavedResult.textOf(single(number));
		String element = SavedResult.textOf(new EachElement(List.of(new NoPlace(), new JsonText(number))));

		assertTrue(single.contains(number), single);
		assertTrue(element.contains(number), element);
	}

	/// Such a part is the value before the number of a round in a path. A later round reads another place in it.
	@Test
	void textOfKeepsTheFullPartWhenAPathHasTheNumberOfARound() {
		JsonText part = new JsonText("[9001,9002,9003]");
		try (var body = EVALUATION_THREADS.keep(part)) {
			String text = SavedResult.textOf(new DefinitePart(part, body));

			assertTrue(text.contains("9001,9002,9003"), text);
		}
	}

	private static KeptResult single(String json) {
		return new Single(new JsonText(json));
	}

}
