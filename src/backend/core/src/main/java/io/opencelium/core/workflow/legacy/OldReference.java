package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.UnaryOperator;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.PathQuotes;

/// 1 reference in a text of an old template file, for example `#FFCFB5.(response).body.$.id`, `{{global.limit.max}}` or
/// `${ticketId:string}`. `inner` is the text without the braces. Without braces, a reference by a color reaches to the
/// end of the text.
record OldReference(Form form, int start, int end, String inner) {

	private static final char COLOR_START = '#';

	private static final String RESPONSE = ".(response)";

	private static final String REQUEST = ".(request)";

	private static final char BRACKET_OPEN = '[';

	private static final char BRACKET_CLOSE = ']';

	private static final String PATH_PUNCTUATION = ".*" + OldPath.NAME_PUNCTUATION;

	enum Found {

		NONE,

		/// The full text is 1 reference.
		ALONE,

		WITH_TEXT

	}

	enum Form {

		COLOR("#", ""),

		WRAPPED_COLOR("{%", "%}"),

		VARIABLE("{{", "}}"),

		WEBHOOK("${", "}");

		private final String opening;

		private final String closing;

		Form(String opening, String closing) {
			this.opening = opening;
			this.closing = closing;
		}

	}

	record Color(String color, boolean ofResponse, String data) {

		/// Without the texts, which are texts of the file.
		@Override
		public String toString() {
			return "Color[ofResponse=" + ofResponse + "]";
		}

	}

	/// Gives the references from left to right, 1 at a time. An opening without its closing is plain text.
	static Iterable<OldReference> readText(String text) {
		return () -> new Reader(text);
	}

	static Found foundIn(String text) {
		Iterator<OldReference> references = readText(text).iterator();
		if (!references.hasNext()) {
			return Found.NONE;
		}
		OldReference first = references.next();
		return first.start == 0 && first.end == text.length() && first.hasItsForm() ? Found.ALONE : Found.WITH_TEXT;
	}

	static List<String> textsIn(String text) {
		List<String> references = new ArrayList<>();
		readText(text).forEach(reference -> references.add(text.substring(reference.start, reference.end)));
		return references;
	}

	/// The text with each text around the references changed. The references stay as they are.
	static String withTextsAround(String text, UnaryOperator<String> change) {
		StringBuilder changed = new StringBuilder();
		int copied = 0;
		for (OldReference reference : readText(text)) {
			changed.append(change.apply(text.substring(copied, reference.start)))
				.append(text, reference.start, reference.end);
			copied = reference.end;
		}
		// No copy of a text without a reference: a file can have millions of them.
		return copied == 0 ? change.apply(text) : changed.append(change.apply(text.substring(copied))).toString();
	}

	/// Null when `inner` is no reference by a color.
	@Nullable Color byColor() {
		int dot = endOfTheColor(inner, 0);
		if (dot < 0) {
			return null;
		}
		boolean ofResponse = inner.startsWith(RESPONSE, dot);
		String side = ofResponse ? RESPONSE : REQUEST;
		return new Color(inner.substring(0, dot), ofResponse, inner.substring(dot + side.length()));
	}

	/// Without the inner text, which can be a credential.
	@Override
	public String toString() {
		return "OldReference[form=" + form + "]";
	}

	private boolean hasItsForm() {
		return switch (form) {
			case COLOR, WRAPPED_COLOR -> byColor() instanceof Color color && isPath(color.data());
			case VARIABLE, WEBHOOK -> isPath(inner);
		};
	}

	/// The position of the point before the side of the reference that starts at `start`, or -1.
	private static int endOfTheColor(String text, int start) {
		if (start >= text.length() || text.charAt(start) != COLOR_START) {
			return -1;
		}
		int i = start + 1;
		while (i < text.length() && HexFormat.isHexDigit(text.charAt(i))) {
			i++;
		}
		return i > start + 1 && (text.startsWith(RESPONSE, i) || text.startsWith(REQUEST, i)) ? i : -1;
	}

	/// Outside brackets, a path has no space: a text around a reference can be a credential.
	private static boolean isPath(String text) {
		PathQuotes quotes = new PathQuotes();
		int open = 0;
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (quotes.next(character)) {
				continue;
			}
			if (character == BRACKET_OPEN) {
				open++;
			}
			else if (character == BRACKET_CLOSE) {
				if (open == 0) {
					return false;
				}
				open--;
			}
			else if (open == 0 && !Character.isLetterOrDigit(character) && PATH_PUNCTUATION.indexOf(character) < 0) {
				return false;
			}
		}
		return open == 0;
	}

	private static final class Reader implements Iterator<OldReference> {

		private static final Form[] FORMS = Form.values();

		private final String text;

		/// The next closing of each form, or -1 after the last one. Without it, each opening without a closing would
		/// search to the end of the text.
		private final int[] closings = new int[FORMS.length];

		private int position;

		private @Nullable OldReference next;

		Reader(String text) {
			this.text = text;
		}

		@Override
		public boolean hasNext() {
			if (next == null) {
				next = find();
			}
			return next != null;
		}

		@Override
		public OldReference next() {
			if (!hasNext()) {
				throw new NoSuchElementException();
			}
			OldReference found = next;
			next = null;
			return found;
		}

		private @Nullable OldReference find() {
			while (position < text.length()) {
				for (Form form : FORMS) {
					OldReference found = referenceAtThePosition(form);
					if (found != null) {
						position = found.end;
						return found;
					}
				}
				position++;
			}
			return null;
		}

		private @Nullable OldReference referenceAtThePosition(Form form) {
			if (!text.startsWith(form.opening, position)) {
				return null;
			}
			if (form == Form.COLOR) {
				return endOfTheColor(text, position) < 0 ? null
						: new OldReference(form, position, text.length(), text.substring(position));
			}
			int inside = position + form.opening.length();
			int closing = closingOf(form, inside);
			if (closing < 0) {
				return null;
			}
			return new OldReference(form, position, closing + form.closing.length(), text.substring(inside, closing));
		}

		private int closingOf(Form form, int from) {
			int known = closings[form.ordinal()];
			if (known >= 0 && known < from) {
				known = text.indexOf(form.closing, from);
				closings[form.ordinal()] = known;
			}
			return known;
		}

	}

}
