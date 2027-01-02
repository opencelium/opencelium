package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import io.opencelium.core.workflow.rules.OpenPlaceCause;

/// A quoted text of an old condition: its literal texts and the expressions of its references, in their sequence.
record OldText(List<Segment> segments) {

	private static final Pattern LIST_SEPARATOR = Pattern.compile("[,\n]");

	/// The characters with a special meaning in a regular expression.
	static final String CHARACTERS_WITH_AN_ESCAPE = "\\.+*?()|[]{}^$";

	/// Capital and small letters are equal, and `.` also agrees with a line end.
	private static final String FLAGS = "(?is)";

	OldText {
		segments = List.copyOf(segments);
	}

	static OldText of(String content, Function<OldReference, String> expressionOf) {
		List<Segment> segments = new ArrayList<>();
		int copied = 0;
		for (OldReference reference : OldReference.readBraced(content)) {
			add(segments, content.substring(copied, reference.start()));
			segments.add(new Segment(expressionOf.apply(reference), true));
			copied = reference.end();
		}
		add(segments, content.substring(copied));
		return new OldText(segments);
	}

	static OldText ofAReference(String expression) {
		return new OldText(List.of(new Segment(expression, true)));
	}

	boolean isOneReference() {
		return segments.size() == 1 && segments.getFirst().reference();
	}

	boolean hasInALiteral(char character) {
		return segments.stream().anyMatch(segment -> !segment.reference() && segment.text().indexOf(character) >= 0);
	}

	String expression() {
		if (segments.size() == 1) {
			return segments.getFirst().expression();
		}
		return segments.isEmpty() ? quoted("")
				: segments.stream().map(Segment::expression).collect(Collectors.joining(", ", "concat(", ")"));
	}

	/// The pattern of `like` for a pattern of the old engine, in which `%` is each text.
	String likeExpression() {
		return withLiterals(literal -> literal.replace('%', '*')).expression();
	}

	/// The quoted text. A pattern of `matches` can have no reference.
	String quotedLiteral() {
		return quoted(literal());
	}

	/// The pattern of `matches` for a pattern of the old engine, in which `%` is each text and `_` is each 1 character.
	String quotedRegularExpression() {
		StringBuilder expression = new StringBuilder(FLAGS);
		for (char character : literal().toCharArray()) {
			switch (character) {
				case '%' -> expression.append(".*");
				case '_' -> expression.append('.');
				default -> {
					if (CHARACTERS_WITH_AN_ESCAPE.indexOf(character) >= 0) {
						expression.append('\\');
					}
					expression.append(character);
				}
			}
		}
		return quoted(expression.toString());
	}

	/// The patterns as the old engine divides a text: the empty parts at the end go, so a text of only separators has
	/// no pattern. A text without a separator is 1 pattern, also when it is empty.
	List<OldText> partsOfAList() {
		List<OldText> parts = new ArrayList<>();
		List<Segment> part = new ArrayList<>();
		for (Segment segment : segments) {
			if (segment.reference()) {
				part.add(segment);
				continue;
			}
			String[] pieces = LIST_SEPARATOR.split(segment.text(), -1);
			add(part, pieces[0]);
			for (int i = 1; i < pieces.length; i++) {
				parts.add(new OldText(part));
				part = new ArrayList<>();
				add(part, pieces[i]);
			}
		}
		parts.add(new OldText(part));
		if (parts.size() > 1) {
			while (!parts.isEmpty() && parts.getLast().segments().isEmpty()) {
				parts.removeLast();
			}
		}
		return parts;
	}

	/// Without the texts, which are texts of the file.
	@Override
	public String toString() {
		return "OldText[segments=" + segments.size() + "]";
	}

	private OldText withLiterals(UnaryOperator<String> change) {
		return new OldText(segments.stream()
			.map(segment -> segment.reference() ? segment : new Segment(change.apply(segment.text()), false))
			.toList());
	}

	private String literal() {
		if (segments.stream().anyMatch(Segment::reference)) {
			throw new NoRuleException(OpenPlaceCause.CONDITION);
		}
		return segments.stream().map(Segment::text).collect(Collectors.joining());
	}

	private static void add(List<Segment> segments, String literal) {
		if (!literal.isEmpty()) {
			segments.add(new Segment(literal, false));
		}
	}

	private static String quoted(String text) {
		return "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'";
	}

	record Segment(String text, boolean reference) {

		private String expression() {
			return reference ? text : quoted(text);
		}

		@Override
		public String toString() {
			return "Segment[reference=" + reference + "]";
		}

	}

}
