package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/// The filled texts of the public items, which can have a private value of a global variable. `marks` has a text of the
/// same length for each of them, with a mark in place of each character that a global variable gives.
public record AddressTexts(Map<String, String> texts, Map<String, String> marks) {

	/// The marks are control characters, which no URL can have: an own text of a connector or of an invoker can never look
	/// like a mark. The start of each place has its own mark, because the value can be 2 times directly after each other.
	public static final char START_OF_THE_NEW_VALUE = '\u0003';

	public static final char NEW_VALUE = '\u0001';

	public static final char OTHER_VALUE = '\u0002';

	public AddressTexts {
		// Not Map.copyOf: it is very slow with many item names of 1 hash code, which an OpenCelium user can choose.
		texts = Collections.unmodifiableMap(new LinkedHashMap<>(texts));
		marks = Collections.unmodifiableMap(new LinkedHashMap<>(marks));
	}

	/// Only the counts: a log line can show the text of a record.
	@Override
	public String toString() {
		return "AddressTexts[texts=" + texts.size() + ", marks=" + marks.size() + "]";
	}

}
