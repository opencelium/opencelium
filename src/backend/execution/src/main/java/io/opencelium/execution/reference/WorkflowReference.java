package io.opencelium.execution.reference;

import java.util.BitSet;
import java.util.List;

/** A text of a node can hold a credential, so no {@code toString()} of this package shows a part of it. */
public sealed interface WorkflowReference {

	boolean optional();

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

	/** 1 part at a time: a path needs much time, and a caller that stops early does not pay for the rest. */
	static Iterable<Part> readText(String text) {
		return () -> new ReferenceText(text);
	}

	/** Reads no path, so the time depends only on the length. It also finds a reference with a wrong form. */
	static BitSet positionsIn(String text) {
		return ReferenceText.positionsIn(text);
	}

	static int endOf(String text, int start) {
		return ReferenceText.endOf(text, start);
	}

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

	record RoundElement(String alias, ReferencePath path, boolean optional) implements WorkflowReference {

		@Override
		public String toString() {
			return "RoundElement[optional=" + optional + "]";
		}

	}

	record RoundNumber(String alias, boolean optional) implements WorkflowReference {

		@Override
		public String toString() {
			return "RoundNumber[optional=" + optional + "]";
		}

	}

	record StartData(StartPart part, ReferencePath path, boolean optional) implements WorkflowReference {

	}

	record GlobalParam(String name, ReferencePath path, boolean optional) implements WorkflowReference {

		@Override
		public String toString() {
			return "GlobalParam[optional=" + optional + "]";
		}

	}

	sealed interface Part permits Text, Found, Incorrect {

	}

	record Text(String text) implements Part {

		@Override
		public String toString() {
			return "Text[length=" + text.length() + "]";
		}

	}

	record Found(WorkflowReference reference) implements Part {

	}

	record Incorrect() implements Part {

	}

}
