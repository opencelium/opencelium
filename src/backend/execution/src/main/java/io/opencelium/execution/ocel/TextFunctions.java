package io.opencelium.execution.ocel;

import java.util.List;

import io.opencelium.execution.ocel.ReadingPlace.ArgumentElement;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

final class TextFunctions {

	private TextFunctions() {
	}

	static Object lower(Object argument, FunctionArgument place, CalculationMeter meter) {
		return UnicodeText.lower(ValueText.of(argument, place), place.position(), meter);
	}

	static Object upper(Object argument, FunctionArgument place, CalculationMeter meter) {
		return UnicodeText.upper(ValueText.of(argument, place), place.position(), meter);
	}

	static Object trim(Object argument, FunctionArgument place, CalculationMeter meter) {
		String text = ValueText.of(argument, place);
		int start = 0;
		while (start < text.length() && UnicodeText.isWhiteSpace(text.charAt(start))) {
			meter.step(place.position());
			start++;
		}
		int end = text.length();
		while (end > start && UnicodeText.isWhiteSpace(text.charAt(end - 1))) {
			meter.step(place.position());
			end--;
		}
		return partOf(text, start, end, place.position(), meter);
	}

	static Object replace(FunctionArguments arguments, CalculationMeter meter) {
		String text = textAt(arguments, 0);
		String old = textToFindAt(arguments, 1);
		String replacement = textAt(arguments, 2);
		TextSearch search = new TextSearch(text, old, meter, arguments.position());
		CountedText result = new CountedText(arguments.position(), meter);
		int start = 0;
		for (int place = search.placeFrom(start); place >= 0; place = search.placeFrom(start)) {
			result.append(text, start, place);
			result.append(replacement);
			start = place + old.length();
		}
		result.append(text, start, text.length());
		return result.complete();
	}

	static Object concat(FunctionArguments arguments, CalculationMeter meter) {
		CountedText result = new CountedText(arguments.position(), meter);
		for (int index = 0; index < arguments.size(); index++) {
			result.append(ValueText.ofEachType(arguments.valueToCopyAt(index), arguments.placeOf(index), meter));
		}
		return result.complete();
	}

	static Object split(FunctionArguments arguments, CalculationMeter meter) {
		String text = textAt(arguments, 0);
		String separator = textToFindAt(arguments, 1);
		int position = arguments.position();
		CountedList<String> parts = new CountedList<>(position, meter);
		if (text.isEmpty()) {
			return parts.complete();
		}
		TextSearch search = new TextSearch(text, separator, meter, position);
		int start = 0;
		for (int place = search.placeFrom(start); place >= 0; place = search.placeFrom(start)) {
			parts.add(partOf(text, start, place, position, meter));
			start = place + separator.length();
		}
		parts.add(partOf(text, start, text.length(), position, meter));
		return parts.complete();
	}

	static Object join(FunctionArguments arguments, CalculationMeter meter) {
		FunctionArgument list = arguments.placeOf(0);
		List<String> texts = textsOf(ListFunctions.listOf(arguments.valueAt(0), list), new ArgumentElement(list), meter);
		String separator = textAt(arguments, 1);
		CountedText result = new CountedText(arguments.position(), meter);
		boolean first = true;
		for (String text : texts) {
			meter.step(arguments.position());
			if (!first) {
				result.append(separator);
			}
			result.append(text);
			first = false;
		}
		return result.complete();
	}

	static Object base64(FunctionArguments arguments, CalculationMeter meter) {
		String text = ValueText.of(arguments.valueToCopyAt(0), arguments.placeOf(0));
		return ValueBase64.formOf(text, arguments.position(), meter);
	}

	static Object fromBase64(Object argument, FunctionArgument place, CalculationMeter meter) {
		return ValueBase64.textOf(ValueText.of(argument, place), place, meter);
	}

	private static String textAt(FunctionArguments arguments, int index) {
		return ValueText.of(arguments.valueAt(index), arguments.placeOf(index));
	}

	private static String textToFindAt(FunctionArguments arguments, int index) {
		String text = textAt(arguments, index);
		// The empty text is at each place of each text, so the loops of replace and split would not come to an end.
		if (text.isEmpty()) {
			throw FailedCalculationException.otherContent(arguments.placeOf(index), "a text with 1 character or more");
		}
		return text;
	}

	private static List<String> textsOf(List<?> list, ArgumentElement place, CalculationMeter meter) {
		CountedList<String> texts = new CountedList<>(place.position(), meter);
		for (Object element : list) {
			meter.step(place.position());
			texts.add(ValueText.ofEachType(element, place, meter));
		}
		return texts.complete();
	}

	private static String partOf(String text, int start, int end, int position, CalculationMeter meter) {
		meter.addBytes(MemoryEstimate.ofText(end - start), position);
		return text.substring(start, end);
	}

}
