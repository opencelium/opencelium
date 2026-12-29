package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Only equal values can have 1 form, so each part must show its kind and its end. No table can use the rule of
 * {@link ValueEquality} that 1 is equal to {@code '1'} and to {@code '1.0'}, so these 3 are different here.
 */
final class EqualityForm {

	private final int position;

	private final CalculationMeter meter;

	private final CountedText form;

	/** In place of a recursion, so that a value with many levels does not fill the stack of the thread. */
	private final Deque<Iterator<?>> openLevels = new ArrayDeque<>();

	private EqualityForm(int position, CalculationMeter meter) {
		this.position = position;
		this.meter = meter;
		this.form = new CountedText(position, meter);
	}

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

	private void writeNextPart(Iterator<?> level) {
		if (!level.hasNext()) {
			openLevels.remove();
			form.append("]");
			return;
		}
		meter.step(position);
		Object part = level.next();
		if (part instanceof Map.Entry<?, ?> field) {
			writeText((String) field.getKey());
			write(field.getValue());
		}
		else {
			write(part);
		}
	}

	private void writeText(String text) {
		form.append("'" + text.length() + ":");
		form.append(text);
	}

	/** {@link BigDecimal#stripTrailingZeros} refuses some of the exponents that a number of a run can have. */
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
