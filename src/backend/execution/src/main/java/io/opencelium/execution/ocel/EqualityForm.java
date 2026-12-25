package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Gives a text for a JSON value, which is the same text only for equal values. So a table of these texts finds an equal
 * value without a comparison with each other value. Numbers are equal by their value, for example 1 and 1.0, and the
 * fields of an object can be in each order.
 * <p>
 * A number and a text are always different here, at each level. In {@link ValueEquality}, the number 1 is equal to the
 * texts {@code '1'} and {@code '1.0'}, but these 2 are different, so no table can use that rule.
 * <p>
 * Each part of the text starts with its kind, and it shows its own end. So different values have different texts, also in
 * a list or in an object. The class keeps the open lists and objects itself and does not call itself for each level, so a
 * value with very many levels does not fill the stack of the thread.
 */
final class EqualityForm {

	private final int position;

	private final CalculationMeter meter;

	private final CountedText form;

	/** The elements or the fields that come next in each open list or object, with the last open one at the start. */
	private final Deque<Iterator<?>> openLevels = new ArrayDeque<>();

	private EqualityForm(int position, CalculationMeter meter) {
		this.position = position;
		this.meter = meter;
		this.form = new CountedText(position, meter);
	}

	/**
	 * @param value    the JSON value, as {@link ValueAnswer.Value} describes it
	 * @param position the start of the function that compares the values, for an error
	 * @param meter    counts the memory of the text, and each element and each field
	 */
	static String of(Object value, int position, CalculationMeter meter) {
		return new EqualityForm(position, meter).formOf(value);
	}

	private String formOf(Object value) {
		write(value);
		while (!openLevels.isEmpty()) {
			writeNextPart(openLevels.element());
		}
		return form.complete();
	}

	/** Writes a value without levels, or opens the level of a list or of an object. */
	private void write(Object value) {
		switch (value) {
			case null -> form.append("null;");
			case Boolean truth -> form.append(truth ? "true;" : "false;");
			case Number number -> writeNumber(NumberReader.exactOf(number));
			case String text -> writeText(text);
			case List<?> list -> {
				form.append("[");
				openLevels.push(list.iterator());
			}
			case Map<?, ?> object -> {
				form.append("{");
				openLevels.push(sortedFieldsOf(object).iterator());
			}
			default -> throw new IllegalStateException("The run gave an object that is no JSON value.");
		}
	}

	/** Writes the next element or the next field of the last open level, or closes this level. */
	private void writeNextPart(Iterator<?> level) {
		if (!level.hasNext()) {
			openLevels.remove();
			form.append("]");
			return;
		}
		meter.step(position);
		Object part = level.next();
		// No JSON value is an entry of a map, so an entry is always a field.
		if (part instanceof Map.Entry<?, ?> field) {
			writeText((String) field.getKey());
			write(field.getValue());
		}
		else {
			write(part);
		}
	}

	/** The length comes first, so no character of the text can look like its end. */
	private void writeText(String text) {
		form.append("'" + text.length() + ":");
		form.append(text);
	}

	/**
	 * Writes the digits without the zeros at their end, and the exponent of the last digit. {@link BigDecimal} can remove
	 * these zeros too, but it refuses some of the exponents that a number of a run can have.
	 */
	private void writeNumber(BigDecimal number) {
		if (number.signum() == 0) {
			form.append("0;");
			return;
		}
		String digits = number.unscaledValue().toString();
		int end = digits.length();
		while (digits.charAt(end - 1) == '0') {
			end--;
		}
		long exponent = (long) digits.length() - end - number.scale();
		form.append(digits.substring(0, end) + "e" + exponent + ";");
	}

	/** Each comparison of 2 names is 1 step, because an object can have millions of fields. */
	private List<Map.Entry<?, ?>> sortedFieldsOf(Map<?, ?> object) {
		meter.addBytes(MemoryEstimate.ofList(object.size()), position);
		List<Map.Entry<?, ?>> fields = new ArrayList<>(object.size());
		for (Map.Entry<?, ?> field : object.entrySet()) {
			meter.step(position);
			fields.add(field);
		}
		fields.sort((field, other) -> {
			meter.step(position);
			return ((String) field.getKey()).compareTo((String) other.getKey());
		});
		return fields;
	}

}
