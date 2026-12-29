package io.opencelium.execution.node;

import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * The parts stay apart until a writer needs the full text, so that nobody finds a placeholder in a value of the run or
 * across 2 parts.
 */
record RunText(List<Part> parts) {

	RunText {
		parts = List.copyOf(parts);
	}

	List<String> textsOfTheNode() {
		return parts.stream().filter(Part.OfTheNode.class::isInstance).map(Part::text).toList();
	}

	List<String> textsOfTheRun() {
		return parts.stream().filter(Part.OfTheRun.class::isInstance).map(Part::text).toList();
	}

	String with(UnaryOperator<String> texts) {
		return parts.stream().map(part -> switch (part) {
			case Part.OfTheNode(String text) -> texts.apply(text);
			case Part.OfTheRun(String text) -> text;
		}).collect(Collectors.joining());
	}

	/** Without the texts, which can be credentials: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunText[parts=" + parts.size() + "]";
	}

	sealed interface Part {

		String text();

		record OfTheNode(String text) implements Part {

			@Override
			public String toString() {
				return "OfTheNode[length=" + text.length() + "]";
			}

		}

		record OfTheRun(String text) implements Part {

			@Override
			public String toString() {
				return "OfTheRun[length=" + text.length() + "]";
			}

		}

	}

}
