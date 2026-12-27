package io.opencelium.execution.reference;

import java.util.BitSet;
import java.util.List;

/**
 * 1 reference in a text of a workflow, for example <code>{#createCI_1.rs.body.$.id}</code>. A reference names the data
 * that the text gets at a run, and each kind of data has its own record. {@link ReaderRule} says which node can read
 * the data.
 * <p>
 * A text comes from the request of an HTTP client and can be megabytes long, so the reader reads it once, from left to
 * right, and without recursion. A text of a node can be a credential, so no type of this package shows a part of the
 * text in its text form.
 */
public sealed interface WorkflowReference {

	/** @return {@code true} when a missing value is permitted: the reference ends with {@code ?} */
	boolean optional();

	/** @return the number of conditions in the filters of the path; 0 for a reference without a path */
	default int filterConditions() {
		return switch (this) {
			case NodeData data -> data.path().filterConditions();
			case ScriptResult result -> result.path().filterConditions();
			case RoundElement element -> element.path().filterConditions();
			case RoundNumber _ -> 0;
			case StartData data -> data.path().filterConditions();
			case GlobalParam param -> param.path().filterConditions();
		};
	}

	/**
	 * Reads a text of a node. <code>{##</code> gives the text <code>{#</code>, and each other <code>{#</code> starts a
	 * reference. A reference ends at the brace that closes its opening brace, and a brace in a quoted text of its path
	 * does not count. A reference without that brace has a wrong form and ends at the end of the text.
	 * <p>
	 * An iterator reads 1 part at a time, so a caller that stops early does not pay for the rest of the text.
	 *
	 * @param text a text of a node, for example a URL, a condition or a value of a request
	 * @return the parts of the text in their order; no part for an empty text, and no 2 {@link Text} parts in sequence
	 */
	static Iterable<Part> readText(String text) {
		return () -> new ReferenceText(text);
	}

	/**
	 * Finds the references of a text without a look at their form. {@link #readText} reads the path of each reference,
	 * which needs much more time than other text. A caller that only needs the places of the references, for example to
	 * find the parts of a URL around them, does not pay for that. The time depends only on the length of the text.
	 *
	 * @param text a text of a node, as {@link #readText} describes it
	 * @return the index of each character of each reference, with its 2 braces, also of a reference with a wrong form;
	 *         empty when the text has no reference
	 */
	static BitSet positionsIn(String text) {
		return ReferenceText.positionsIn(text);
	}

	/**
	 * Finds the end of 1 reference without a look at its form, for a reader of a text in which a reference is only a part.
	 * The end is the one of {@link #readText}: a brace in a quoted text of the path does not count, and an index in a
	 * bracket has its own 2 braces.
	 *
	 * @param text  a text with a reference
	 * @param start the index of the opening brace of the reference
	 * @return the index after the closing brace of the reference; -1 when the text has no closing brace for it
	 */
	static int endOf(String text, int start) {
		return ReferenceText.endOf(text, start);
	}

	/**
	 * A part of the request or of the response of a node, or if its request failed.
	 *
	 * @param alias    the alias of the node
	 * @param rounds   the round selectors, from the outer LOOP to the inner LOOP
	 * @param part     the part of the request or of the response, or {@link NodePart#FAILED}
	 * @param path     the place in the part; {@code $} for {@link NodePart#RESPONSE_STATUS} and {@link NodePart#FAILED},
	 *                 and for a body when the reference has no path
	 * @param optional {@code true} when a missing value is permitted
	 */
	record NodeData(String alias, List<RoundSelector> rounds, NodePart part, ReferencePath path,
			boolean optional) implements WorkflowReference {

		public NodeData {
			rounds = List.copyOf(rounds);
		}

		@Override
		public String toString() {
			return "NodeData[part=" + part + ", rounds=" + rounds.size() + ", optional=" + optional + "]";
		}

	}

	/**
	 * The result of a script node or a part of it, for example <code>{#script_1.result.$.open}</code>.
	 *
	 * @param alias    the alias of the script node
	 * @param rounds   the round selectors, from the outer LOOP to the inner LOOP
	 * @param path     the place in the result; {@code $} when the reference has no path
	 * @param optional {@code true} when a missing value is permitted
	 */
	record ScriptResult(String alias, List<RoundSelector> rounds, ReferencePath path,
			boolean optional) implements WorkflowReference {

		public ScriptResult {
			rounds = List.copyOf(rounds);
		}

		@Override
		public String toString() {
			return "ScriptResult[rounds=" + rounds.size() + ", optional=" + optional + "]";
		}

	}

	/**
	 * The element of the current round of a LOOP, for example <code>{#loop_1.item.$.id}</code>.
	 *
	 * @param alias    the alias of the LOOP
	 * @param path     the place in the element
	 * @param optional {@code true} when a missing value is permitted
	 */
	record RoundElement(String alias, ReferencePath path, boolean optional) implements WorkflowReference {

		@Override
		public String toString() {
			return "RoundElement[optional=" + optional + "]";
		}

	}

	/**
	 * The number of the current round of a LOOP, for example <code>{#loop_1.index}</code>.
	 *
	 * @param alias    the alias of the LOOP
	 * @param optional {@code true} when a missing value is permitted
	 */
	record RoundNumber(String alias, boolean optional) implements WorkflowReference {

		@Override
		public String toString() {
			return "RoundNumber[optional=" + optional + "]";
		}

	}

	/**
	 * A part of the start data of the workflow, for example <code>{#webhook.body.$.id}</code>.
	 *
	 * @param part     the part of the start data
	 * @param path     the place in the part; {@code $} for the body when the reference has no path
	 * @param optional {@code true} when a missing value is permitted
	 */
	record StartData(StartPart part, ReferencePath path, boolean optional) implements WorkflowReference {

	}

	/**
	 * A Global Param, for example <code>{#global.limit}</code> or <code>{#global.limit.$.max}</code>.
	 *
	 * @param name     the name of the Global Param
	 * @param path     the place in its value; {@code $} when the reference has no path
	 * @param optional {@code true} when a missing value is permitted
	 */
	record GlobalParam(String name, ReferencePath path, boolean optional) implements WorkflowReference {

		@Override
		public String toString() {
			return "GlobalParam[optional=" + optional + "]";
		}

	}

	/** 1 part of a text of a node. */
	sealed interface Part permits Text, Found, Incorrect {

	}

	/**
	 * The text before, between or after the references.
	 *
	 * @param text the characters, with <code>{#</code> at each place of <code>{##</code>
	 */
	record Text(String text) implements Part {

		@Override
		public String toString() {
			return "Text[length=" + text.length() + "]";
		}

	}

	/**
	 * 1 correct reference.
	 *
	 * @param reference the data that the reference names
	 */
	record Found(WorkflowReference reference) implements Part {

	}

	/** 1 reference with a wrong form. It holds no part of the text. */
	record Incorrect() implements Part {

	}

}
