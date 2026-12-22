package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.opencelium.execution.reference.WorkflowReference.Found;
import io.opencelium.execution.reference.WorkflowReference.Incorrect;
import io.opencelium.execution.reference.WorkflowReference.Part;
import io.opencelium.execution.reference.WorkflowReference.Text;

/**
 * Finds the start and the end of each reference in a text of a node, and gives the text around the references. It reads
 * each character once, because a reference without its end takes the rest of the text.
 */
final class ReferenceText {

	private static final String START = "{#";

	/** After the start, this character makes the start a text. */
	private static final char ESCAPE = '#';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	/** The first character of a path. No text before the path of a correct reference has it. */
	private static final char PATH_START = '$';

	private ReferenceText() {
	}

	/** Does the work of {@link WorkflowReference#readText(String)}. */
	static List<Part> read(String text) {
		List<Part> parts = new ArrayList<>();
		StringBuilder plain = new StringBuilder();
		int i = 0;
		while (i < text.length()) {
			int start = text.indexOf(START, i);
			if (start < 0) {
				plain.append(text, i, text.length());
				break;
			}
			plain.append(text, i, start);
			int inside = start + START.length();
			if (inside < text.length() && text.charAt(inside) == ESCAPE) {
				plain.append(START);
				i = inside + 1;
				continue;
			}
			addText(plain, parts);
			int close = closingBrace(text, inside);
			Optional<WorkflowReference> reference = close < 0 ? Optional.empty()
					: ReferenceForm.read(text.substring(inside, close));
			parts.add(reference.<Part>map(Found::new).orElseGet(Incorrect::new));
			i = close < 0 ? text.length() : close + 1;
		}
		addText(plain, parts);
		return List.copyOf(parts);
	}

	/** Adds the text before a reference or before the end, and starts the next text. */
	private static void addText(StringBuilder plain, List<Part> parts) {
		if (!plain.isEmpty()) {
			parts.add(new Text(plain.toString()));
			plain.setLength(0);
		}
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
