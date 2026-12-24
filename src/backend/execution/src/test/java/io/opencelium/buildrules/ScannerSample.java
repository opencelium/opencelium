package io.opencelium.buildrules;

import java.util.Scanner;

/** Breaks the rule for the regular expressions of the JDK: the scanner reads the separator as a regular expression. */
class ScannerSample {

	String firstPart(String text, String separator) {
		return new Scanner(text).useDelimiter(separator).next();
	}

}
