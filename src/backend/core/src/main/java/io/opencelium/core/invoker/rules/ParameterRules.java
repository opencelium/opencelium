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

	private static void compareWithUrl(Request request, List<Parameter> params, RuleErrors errors) {
		Set<String> unnamed = new HashSet<>();
		for (Parameter parameter : params) {
			if (Place.of(parameter.in()) == Place.PATH && isPathParameterName(parameter.name())) {
				unnamed.add(parameter.name());
			}
		}
		// Not Set.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashSet stays fast
		// then.
		Set<String> names = new HashSet<>(unnamed);
		boolean unknown = readNames(request.url(), names, unnamed);
		if (!unknown && unnamed.isEmpty()) {
			return;
		}
		PlaceholderText.Outcome outcome = PlaceholderText.examine(request.url(), NO_ITEMS);
		// PlaceholderAndUrlRules reports this text, and the places of the names in it are not certain.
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
	 * Must find the same names as {@code RequestUrl} of the engine, which replaces them with the values of the path
	 * parameters.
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

	private static boolean isEscapable(char character) {
		return character == OPEN || character == COLON;
	}

	private enum Place {

		PATH("path", Set.of("matrix", "label", "simple")),

		QUERY("query", Set.of("form", "spaceDelimited", "pipeDelimited"));

		private final String value;

		private final Set<String> arrayStyles;

		Place(String value, Set<String> arrayStyles) {
			this.value = value;
			this.arrayStyles = arrayStyles;
		}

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
