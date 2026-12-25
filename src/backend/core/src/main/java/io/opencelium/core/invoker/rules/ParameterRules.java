package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.CheckErrorCode;

/**
 * The rules of the parameters of a request, of an operation and of an authentication step:
 * <ul>
 * <li>A path parameter is always required, so it has no required flag {@code false}.</li>
 * <li>The name of a path parameter is an ID without {@code -}, as {@link IdAndItemRules#isId(String)} defines the ID.
 * The hyphen is not allowed because a {@code :name} in a URL ends at it. The name of a query parameter has no rule. A
 * path parameter with an incorrect name has this error and no {@code path-parameter-not-in-url} error.</li>
 * <li>Each path parameter with a correct name occurs as {@code :name} in the path of the URL of its request, and each
 * {@code :name} in that path names a path parameter with a correct name of the same request, with the same case. A
 * query parameter does not count, and a path parameter with an incorrect name does not count: a {@code :name} that
 * spells it names no path parameter. Each path parameter that the URL does not name has its own error. The URL has 1
 * error, also when several of its {@code :name}s name no path parameter, and the error holds no part of the URL.</li>
 * <li>An array parameter has {@code items}. Only an array parameter has the attributes {@code style} and
 * {@code explode}. The style of an array fits its place: {@code matrix}, {@code label} or {@code simple} for a path
 * parameter, and {@code form}, {@code spaceDelimited} or {@code pipeDelimited} for a query parameter.
 * {@code deepObject} fits no array.</li>
 * </ul>
 * The path of the URL starts at the first {@code /} that is outside a placeholder and not a part of {@code //}, and it
 * ends at the first {@code ?} outside a placeholder, or at the end. So a colon of the scheme, of a user, of a port or
 * after a placeholder before the path is plain text. A {@code :name} is a colon, an ASCII letter and then the longest
 * run of ASCII letters, digits and {@code _}. A colon before another character, a colon that a backslash escapes and a
 * colon in a placeholder are plain text. The escapes and the placeholders are read as {@link PlaceholderText} reads
 * them.
 * <p>
 * The path parameters are not compared with a URL that has an incorrect placeholder or a step reference, because the
 * other rule set reports it and the places of the names in the text are not certain: the end of a step reference
 * depends on the quotes of its path. A placeholder that names no item does not stop the comparison.
 * <p>
 * A URL can be megabytes long, so the comparison reads it once, from left to right, and stops as soon as it has found
 * all that it must report. It keeps no list of the {@code :name}s of the URL: it keeps the path parameter names that
 * the URL has not named yet, which the request limits. It reads the URL a second time, with
 * {@link PlaceholderText#examine}, only when it has an error to report.
 */
final class ParameterRules implements RuleSet {

	private static final String NAME = "name";

	private static final String REQUIRED = "required";

	private static final String STYLE = "style";

	private static final String EXPLODE = "explode";

	private static final String URL = "url";

	private static final char ESCAPE = '\\';

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char COLON = ':';

	private static final char SLASH = '/';

	private static final char QUESTION_MARK = '?';

	private static final char UNDERSCORE = '_';

	private static final char HYPHEN = '-';

	/**
	 * No item: only the incorrect placeholders and the step references matter here, and a placeholder that names no
	 * item is no error.
	 */
	private static final Set<String> NO_ITEMS = Set.of();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			Request request = operation.request();
			List<Parameter> params = request.params() == null ? List.of() : request.params();
			for (Parameter parameter : params) {
				examine(parameter, errors);
			}
			compareWithUrl(request, params, errors);
		}
	}

	/** The rules of 1 parameter that need no other part of the request. */
	private static void examine(Parameter parameter, RuleErrors errors) {
		Place place = Place.of(parameter.in());
		if (place == Place.PATH) {
			if (!isPathParameterName(parameter.name())) {
				errors.add(parameter, NAME, CheckErrorCode.INVALID_PATH_PARAMETER_NAME);
			}
			if (Boolean.FALSE.equals(parameter.required())) {
				errors.add(parameter, REQUIRED, CheckErrorCode.PATH_PARAMETER_NOT_REQUIRED);
			}
		}
		if (ValueType.ARRAY.typeName().equals(parameter.type())) {
			if (parameter.style() != null && !place.fits(parameter.style())) {
				errors.add(parameter, STYLE, CheckErrorCode.INVALID_STYLE);
			}
			if (parameter.items() == null) {
				errors.add(parameter, CheckErrorCode.MISSING_ITEMS);
			}
		}
		else {
			if (parameter.style() != null) {
				errors.add(parameter, STYLE, CheckErrorCode.ARRAY_OPTION_NOT_ALLOWED);
			}
			if (parameter.explode() != null) {
				errors.add(parameter, EXPLODE, CheckErrorCode.ARRAY_OPTION_NOT_ALLOWED);
			}
		}
	}

	/**
	 * Compares the path parameters of a request with the {@code :name}s in the path of its URL. Only a path parameter
	 * with a correct name takes part: one with an incorrect name has its own error and no error that it is not in the
	 * URL, and a {@code :name} that spells it, for example a name of 101 letters, names no path parameter.
	 */
	private static void compareWithUrl(Request request, List<Parameter> params, RuleErrors errors) {
		Set<String> unnamed = new HashSet<>();
		for (Parameter parameter : params) {
			if (Place.of(parameter.in()) == Place.PATH && isPathParameterName(parameter.name())) {
				unnamed.add(parameter.name());
			}
		}
		// Not Set.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashSet stays fast then.
		Set<String> names = new HashSet<>(unnamed);
		boolean unknown = readNames(request.url(), names, unnamed);
		if (!unknown && unnamed.isEmpty()) {
			return;
		}
		PlaceholderText.Outcome outcome = PlaceholderText.examine(request.url(), NO_ITEMS);
		if (outcome == PlaceholderText.Outcome.INCORRECT_PLACEHOLDER
				|| outcome == PlaceholderText.Outcome.STEP_REFERENCE) {
			return;
		}
		if (unknown) {
			errors.add(request, URL, CheckErrorCode.UNKNOWN_PATH_PARAMETER);
		}
		for (Parameter parameter : params) {
			if (Place.of(parameter.in()) == Place.PATH && unnamed.contains(parameter.name())) {
				errors.add(parameter, CheckErrorCode.PATH_PARAMETER_NOT_IN_URL);
			}
		}
	}

	/**
	 * Reads the {@code :name}s of the path of a URL, in 1 pass, and stops when it can learn no more.
	 *
	 * @param url     the URL of a request
	 * @param names   the correct names of the path parameters of the request
	 * @param unnamed the names of the path parameters that need a {@code :name}, at the start the same names as
	 *                {@code names}; the method removes each name that the path has
	 * @return {@code true} when the path has a {@code :name} that is not in {@code names}
	 */
	private static boolean readNames(String url, Set<String> names, Set<String> unnamed) {
		boolean unknown = false;
		boolean inPath = false;
		int length = url.length();
		int i = 0;
		while (i < length) {
			char character = url.charAt(i);
			if (character == ESCAPE && i + 1 < length && isEscapable(url.charAt(i + 1))) {
				i += 2;
			}
			else if (character == OPEN) {
				int close = url.indexOf(CLOSE, i + 1);
				if (close < 0) {
					return unknown;
				}
				i = close + 1;
			}
			else if (character == QUESTION_MARK) {
				return unknown;
			}
			else if (!inPath) {
				if (character == SLASH && i + 1 < length && url.charAt(i + 1) == SLASH) {
					i += 2;
				}
				else {
					inPath = character == SLASH;
					i++;
				}
			}
			else if (character == COLON && i + 1 < length && IdAndItemRules.isAsciiLetter(url.charAt(i + 1))) {
				int end = endOfName(url, i + 2);
				String name = url.substring(i + 1, end);
				if (names.contains(name)) {
					unnamed.remove(name);
				}
				else {
					unknown = true;
				}
				if (unknown && unnamed.isEmpty()) {
					return true;
				}
				i = end;
			}
			else {
				i++;
			}
		}
		return unknown;
	}

	/** @return the index after the longest run of ASCII letters, digits and {@code _} that starts at the index */
	private static int endOfName(String url, int from) {
		int end = from;
		while (end < url.length() && isNameCharacter(url.charAt(end))) {
			end++;
		}
		return end;
	}

	private static boolean isPathParameterName(String name) {
		return IdAndItemRules.isId(name) && name.indexOf(HYPHEN) < 0;
	}

	private static boolean isNameCharacter(char character) {
		return IdAndItemRules.isAsciiLetter(character) || character >= '0' && character <= '9'
				|| character == UNDERSCORE;
	}

	/** A backslash before an opening brace or a colon gives that character: it is no placeholder and no name. */
	private static boolean isEscapable(char character) {
		return character == OPEN || character == COLON;
	}

	/** The place of a parameter, with the styles that fit an array in that place. */
	private enum Place {

		PATH("path", Set.of("matrix", "label", "simple")),

		QUERY("query", Set.of("form", "spaceDelimited", "pipeDelimited"));

		private final String value;

		private final Set<String> arrayStyles;

		Place(String value, Set<String> arrayStyles) {
			this.value = value;
			this.arrayStyles = arrayStyles;
		}

		/** @param value the text of the attribute {@code in}; the structure check lets only the 2 places pass */
		static Place of(String value) {
			for (Place place : values()) {
				if (place.value.equals(value)) {
					return place;
				}
			}
			throw new IllegalArgumentException("The place of a parameter is path or query.");
		}

		boolean fits(String style) {
			return arrayStyles.contains(style);
		}

	}

}
