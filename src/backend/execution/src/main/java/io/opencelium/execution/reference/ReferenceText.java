package io.opencelium.execution.reference;

import java.util.BitSet;
import java.util.Iterator;
import java.util.NoSuchElementException;

import io.opencelium.execution.path.PathQuotes;
import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.Part;
import io.opencelium.execution.reference.WorkflowReference.Text;

final class ReferenceText implements Iterator<Part> {

	static final String START = "{#";

	private static final char ESCAPE = '#';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char PATH_START = '$';

	private final String text;

	private int position;

	ReferenceText(String text) {
		this.text = text;
	}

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

	private Part reference(int inside) {
		int close = closingBrace(text, inside);
		if (close < 0) {
			position = text.length();
			return new Incorrect();
		}
		position = close + 1;
		return ReferenceForm.read(text.substring(inside, close)).<Part>map(Found::new).orElseGet(Incorrect::new);
	}

	private static boolean isEscaped(String text, int inside) {
		return inside < text.length() && text.charAt(inside) == ESCAPE;
	}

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
