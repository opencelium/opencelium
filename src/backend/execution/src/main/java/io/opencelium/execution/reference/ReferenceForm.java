package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.RoundSelector.FixedRound;
import io.opencelium.execution.reference.RoundSelector.SameRound;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * Reads the text between the braces of 1 reference: the first word, the round selectors, the data and the
 * {@code ?} for a missing value. The first word is {@code global}, {@code webhook} or the alias of a node, and it gives
 * the data that can follow. The reader goes from left to right, once, and without recursion.
 */
final class ReferenceForm {

	private static final String OPTIONAL_END = "?";

	private static final char SEPARATOR = '.';

	private static final char OPEN_BRACKET = '[';

	private static final char CLOSE_BRACKET = ']';

	private static final String EACH_ROUND = "*";

	/** At most the digits of the largest number, so that a long text never becomes a number. */
	private static final Pattern NUMBER = Pattern.compile("-?[0-9]{1,10}");

	private static final String ITEM = "item";

	private static final String INDEX = "index";

	private static final String RESULT = "result";

	/** The parts that are 1 number or 1 truth value, so a reference to them never has a path. */
	private static final List<NodePart> SINGLE_VALUES = List.of(NodePart.RESPONSE_STATUS, NodePart.FAILED);

	/** The parts that a reference can name with a path or without one, and then it reads the full body. */
	private static final List<NodePart> BODIES = List.of(NodePart.REQUEST_BODY, NodePart.RESPONSE_BODY);

	private ReferenceForm() {
	}

	/**
	 * @param inside the text between the opening <code>{#</code> and the closing brace
	 * @return the reference; empty when the text has a wrong form
	 */
	static Optional<WorkflowReference> read(String inside) {
		boolean optional = inside.endsWith(OPTIONAL_END);
		String text = optional ? inside.substring(0, inside.length() - OPTIONAL_END.length()) : inside;
		int i = endOfTheFirstWord(text);
		String word = text.substring(0, i);
		List<RoundSelector> rounds = new ArrayList<>();
		while (i < text.length() && text.charAt(i) == OPEN_BRACKET) {
			int close = text.indexOf(CLOSE_BRACKET, i);
			Optional<RoundSelector> round = close < 0 ? Optional.empty() : roundSelector(text.substring(i + 1, close));
			if (round.isEmpty()) {
				return Optional.empty();
			}
			rounds.add(round.get());
			i = close + 1;
		}
		if (i == text.length() || text.charAt(i) != SEPARATOR) {
			return Optional.empty();
		}
		String data = text.substring(i + 1);
		if (Alias.isAlias(word)) {
			return rounds.isEmpty() ? nodeOrRoundData(word, data, optional) : nodeData(word, rounds, data, optional);
		}
		if (!rounds.isEmpty()) {
			return Optional.empty();
		}
		return switch (word) {
			case Alias.GLOBAL -> globalParam(data, optional);
			case Alias.WEBHOOK -> startData(data, optional);
			default -> Optional.empty();
		};
	}

	private static int endOfTheFirstWord(String text) {
		int i = 0;
		while (i < text.length() && text.charAt(i) != SEPARATOR && text.charAt(i) != OPEN_BRACKET) {
			i++;
		}
		return i;
	}

	/** @param text the text between the brackets of a round selector */
	private static Optional<RoundSelector> roundSelector(String text) {
		if (text.equals(EACH_ROUND)) {
			return Optional.of(new EachRound());
		}
		if (NUMBER.matcher(text).matches()) {
			long number = Long.parseLong(text);
			return number == (int) number ? Optional.of(new FixedRound((int) number)) : Optional.empty();
		}
		return ReferencePath.loopOfIndex(text).map(SameRound::new);
	}

	/** Without a round selector, the alias can also be the alias of a LOOP around the reader. */
	private static Optional<WorkflowReference> nodeOrRoundData(String alias, String data, boolean optional) {
		if (data.equals(INDEX)) {
			return Optional.of(new RoundNumber(alias, optional));
		}
		if (startsWithWord(data, ITEM)) {
			return pathAfter(ITEM, data).map(path -> new RoundElement(alias, path, optional));
		}
		return nodeData(alias, List.of(), data, optional);
	}

	/**
	 * A result without a path is the full result, and a body without a path is the full body. A status code and
	 * {@code failed} are 1 value, so they never have a path.
	 */
	private static Optional<WorkflowReference> nodeData(String alias, List<RoundSelector> rounds, String data,
			boolean optional) {
		if (data.equals(RESULT)) {
			return Optional.of(new ScriptResult(alias, rounds, ReferencePath.FULL_VALUE, optional));
		}
		if (startsWithWord(data, RESULT)) {
			return pathAfter(RESULT, data).map(path -> new ScriptResult(alias, rounds, path, optional));
		}
		Optional<NodePart> partInFull = Arrays.stream(NodePart.values())
			.filter(part -> SINGLE_VALUES.contains(part) || BODIES.contains(part))
			.filter(part -> data.equals(part.text()))
			.findFirst();
		if (partInFull.isPresent()) {
			return partInFull.map(part -> new NodeData(alias, rounds, part, ReferencePath.FULL_VALUE, optional));
		}
		return Arrays.stream(NodePart.values())
			.filter(part -> !SINGLE_VALUES.contains(part) && startsWithWord(data, part.text()))
			.findFirst()
			.flatMap(part -> pathAfter(part.text(), data)
				.map(path -> new NodeData(alias, rounds, part, path, optional)));
	}

	/** A body without a path is the full body, as the one of a node. */
	private static Optional<WorkflowReference> startData(String data, boolean optional) {
		if (data.equals(StartPart.BODY.text())) {
			return Optional.of(new StartData(StartPart.BODY, ReferencePath.FULL_VALUE, optional));
		}
		return Arrays.stream(StartPart.values())
			.filter(part -> startsWithWord(data, part.text()))
			.findFirst()
			.flatMap(part -> pathAfter(part.text(), data).map(path -> new StartData(part, path, optional)));
	}

	/** The name has the form of an ID, so the first dot ends it. */
	private static Optional<WorkflowReference> globalParam(String data, boolean optional) {
		int end = data.indexOf(SEPARATOR);
		String name = end < 0 ? data : data.substring(0, end);
		if (!Alias.hasIdForm(name)) {
			return Optional.empty();
		}
		return (end < 0 ? Optional.of(ReferencePath.FULL_VALUE) : pathAfter(name, data))
			.map(path -> new GlobalParam(name, path, optional));
	}

	private static boolean startsWithWord(String data, String word) {
		return data.length() > word.length() && data.startsWith(word) && data.charAt(word.length()) == SEPARATOR;
	}

	/** @param word the text at the start of the data, with a dot after it */
	private static Optional<ReferencePath> pathAfter(String word, String data) {
		return ReferencePath.read(data.substring(word.length() + 1));
	}

}
