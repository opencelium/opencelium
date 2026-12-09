package io.opencelium.core.invoker.store;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The file names of a download. The file name of an invoker is its invoker name with the extension {@code .xml}, and
 * each character that a file system can refuse in a file name becomes {@code _}: each of
 * <code>\ / : * ? " &lt; &gt; |</code>, and a {@code .} at the start, which hides a file on some systems. In 1 ZIP
 * file, a later file with the file name of an earlier file, not case-sensitive, gets {@code -} and the lowest available
 * number before the extension, so that each entry has its own file name also on a file system that ignores the case.
 */
final class DownloadFileNames {

	private static final String EXTENSION = ".xml";

	private static final String REPLACEMENT = "_";

	private static final String HIDING_DOT = ".";

	private static final Pattern REFUSED_CHARACTER = Pattern.compile("[\\\\/:*?\"<>|]");

	/** The first number for a file name that an earlier file of the ZIP file has already. */
	private static final int FIRST_NUMBER = 2;

	private DownloadFileNames() {
	}

	/**
	 * @param invokerName an invoker name
	 * @return the file name of the XML file of the invoker
	 */
	static String fileName(String invokerName) {
		return withoutRefusedCharacters(invokerName) + EXTENSION;
	}

	/**
	 * @param invokerNames the invoker names of the files of 1 ZIP file, in the order of its entries
	 * @return the file name of each file, in the same order, each different from the others, not case-sensitive
	 */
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

	/** The form in which 2 file names are equal: the lower case, the same in each locale. */
	private static String comparable(String fileName) {
		return fileName.toLowerCase(Locale.ROOT);
	}

}
