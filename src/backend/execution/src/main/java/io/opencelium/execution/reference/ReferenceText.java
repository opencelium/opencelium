package io.opencelium.execution.reference;

import java.util.BitSet;
import java.util.Iterator;
import java.util.NoSuchElementException;

import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.Part;
import io.opencelium.execution.reference.WorkflowReference.Text;

/**
 * Finds the start and the end of each reference in a text of a node, and gives the text around the references. It reads
 * each character once, because a reference without its end takes the rest of the text.
 */
final class ReferenceText implements Iterator<Part> {

	private static final String START = "{#";

	/** After the start, this character makes the start a text. */
	private static final char ESCAPE = '#';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	/** The first character of a path. No text before the path of a correct reference has it. */
	private static final char PATH_START = '$';

	private final String text;

	/** The index of the first character that is in no part yet. */
	private int position;

	/** @param text a text of a node, as {@link WorkflowReference#readText(String)} describes it */
	ReferenceText(String text) {
		this.text = text;
	}

	/** The result of {@link WorkflowReference#positionsIn(String)}, for the references that the iterator finds. */
	static BitSet positionsIn(String text) {
		BitSet positions = new BitSet();
		int start = text.indexOf(START);
		while (start >= 0) {
			int inside = start + START.length();
			int end = inside + 1;
			if (!isEscaped(text, inside)) {
				int close = closingBrace(text, inside);
				end = close < 0 ? text.length() : close + 1;
				positions.set(start, end);
			}
			start = text.indexOf(START, end);
		}
		return positions;
	}

	/** The result of {@link WorkflowReference#endOf(String, int)}, with the end that the iterator finds. */
	static int endOf(String text, int start) {
		int close = closingBrace(text, start + START.length());
		return close < 0 ? -1 : close + 1;
	}

	@Override
	public boolean hasNext() {
		return position < text.length();
	}

	@Override
	public Part next() {
		if (!hasNext()) {
			throw new NoSuchElementException();
		}
		StringBuilder plain = new StringBuilder();
		while (hasNext()) {
			int start = text.indexOf(START, position);
			if (start < 0) {
				plain.append(text, position, text.length());
				position = text.length();
				break;
			}
			plain.append(text, position, start);
			position = start;
			int inside = start + START.length();
			if (!isEscaped(text, inside)) {
				return plain.isEmpty() ? reference(inside) : new Text(plain.toString());
			}
			plain.append(START);
			position = inside + 1;
		}
		return new Text(plain.toString());
	}

	/** @param inside the index of the first character after the start of the reference */
	private Part reference(int inside) {
		int close = closingBrace(text, inside);
		if (close < 0) {
			position = text.length();
			return new Incorrect();
		}
		position = close + 1;
		return ReferenceForm.read(text.substring(inside, close)).<Part>map(Found::new).orElseGet(Incorrect::new);
	}

	/** @param inside the index of the first character after the start of a reference */
	private static boolean isEscaped(String text, int inside) {
		return inside < text.length() && text.charAt(inside) == ESCAPE;
	}

	/**
	 * Finds the brace that closes a reference. An opening brace raises the depth, for example the brace of an index, and
	 * a closing brace lowers it. A brace in a quoted text of the path does not count.
	 *
	 * @param inside the index of the first character after the start of the reference
	 * @return the index of the closing brace; -1 when the text has none
	 */
	private static int closingBrace(String text, int inside) {
		PathQuotes quotes = new PathQuotes();
		boolean inPath = false;
		int depth = 1;
		for (int i = inside; i < text.length(); i++) {
			char character = text.charAt(i);
			inPath = inPath || character == PATH_START;
			if (inPath && quotes.next(character)) {
				continue;
			}
			if (character == OPEN) {
				depth++;
			}
			else if (character == CLOSE && --depth == 0) {
				return i;
			}
		}
		return -1;
	}

}
