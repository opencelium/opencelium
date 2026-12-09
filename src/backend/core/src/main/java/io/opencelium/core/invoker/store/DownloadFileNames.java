package io.opencelium.core.invoker.store;

import java.util.List;

/**
 * The file names of a download. The file name of an invoker is its invoker name with the extension {@code .xml}, and
 * each character that a file system can refuse in a file name becomes {@code _}: each of
 * <code>\ / : * ? " &lt; &gt; |</code>, and a {@code .} at the start, which hides a file on some systems. In 1 ZIP
 * file, a later file with the file name of an earlier file, not case-sensitive, gets {@code -} and the lowest available
 * number before the extension, so that each entry has its own file name also on a file system that ignores the case.
 */
final class DownloadFileNames {

	private DownloadFileNames() {
	}

	/**
	 * @param invokerName an invoker name
	 * @return the file name of the XML file of the invoker
	 */
	static String fileName(String invokerName) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * @param invokerNames the invoker names of the files of 1 ZIP file, in the order of its entries
	 * @return the file name of each file, in the same order, each different from the others, not case-sensitive
	 */
	static List<String> fileNames(List<String> invokerNames) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
