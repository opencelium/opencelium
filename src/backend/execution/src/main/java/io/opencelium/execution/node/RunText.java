package io.opencelium.execution.node;

import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * A text of a node with the texts of the values of the run in it. Each of them stays a part of its own until a writer
 * needs the full text. So a placeholder is only in a text of the node, and never in a value or over 2 parts.
 *
 * @param parts the parts of the text in their order
 */
record RunText(List<Part> parts) {

	RunText {
		parts = List.copyOf(parts);
	}

	/** @return each text of the node. A placeholder of an item can be in it. */
	List<String> textsOfTheNode() {
		return parts.stream().filter(Part.OfTheNode.class::isInstance).map(Part::text).toList();
	}

	/** @return the text of each value of the run */
	List<String> textsOfTheRun() {
		return parts.stream().filter(Part.OfTheRun.class::isInstance).map(Part::text).toList();
	}

	/**
	 * @param texts gives the text that goes into the request for each text of the node
	 * @return the full text; each text of the run is in it as it is
	 */
	String with(UnaryOperator<String> texts) {
		return parts.stream().map(part -> switch (part) {
			case Part.OfTheNode(String text) -> texts.apply(text);
			case Part.OfTheRun(String text) -> text;
		}).collect(Collectors.joining());
	}

	/** Without the texts: they can be credentials, and a log line shows a record. */
	@Override
	public String toString() {
		return "RunText[parts=" + parts.size() + "]";
	}

	/** 1 part of the text. */
	sealed interface Part {

		String text();

		/** The characters between 2 references. */
		record OfTheNode(String text) implements Part {

			@Override
			public String toString() {
				return "OfTheNode[length=" + text.length() + "]";
			}

		}

		/** The text of the value of 1 reference. */
		record OfTheRun(String text) implements Part {

			@Override
			public String toString() {
				return "OfTheRun[length=" + text.length() + "]";
			}

		}

	}

}
