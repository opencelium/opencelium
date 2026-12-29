package io.opencelium.core.invoker.store;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class DownloadFileNames {

	private static final String EXTENSION = ".xml";

	private static final String REPLACEMENT = "_";

	private static final String HIDING_DOT = ".";

	private static final Pattern REFUSED_CHARACTER = Pattern.compile("[\\\\/:*?\"<>|]");

	private static final int FIRST_NUMBER = 2;

	private DownloadFileNames() {
	}

	static String fileName(String invokerName) {
		return withoutRefusedCharacters(invokerName) + EXTENSION;
	}

	static List<String> fileNames(List<String> invokerNames) {
		Set<String> taken = new HashSet<>();
		List<String> fileNames = new ArrayList<>(invokerNames.size());
		for (String invokerName : invokerNames) {
			String baseName = withoutRefusedCharacters(invokerName);
			String candidate = baseName + EXTENSION;
			for (int number = FIRST_NUMBER; !taken.add(comparable(candidate)); number++) {
				candidate = baseName + "-" + number + EXTENSION;
			}
			fileNames.add(candidate);
		}
		return fileNames;
	}

	private static String withoutRefusedCharacters(String invokerName) {
		String replaced = REFUSED_CHARACTER.matcher(invokerName).replaceAll(REPLACEMENT);
		return replaced.startsWith(HIDING_DOT) ? REPLACEMENT + replaced.substring(HIDING_DOT.length()) : replaced;
	}

	/** A file system can ignore the case, and each file of the ZIP file needs its own name there. */
	private static String comparable(String fileName) {
		return fileName.toLowerCase(Locale.ROOT);
	}

}
