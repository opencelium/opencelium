package io.opencelium.core.invoker.store;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.opencelium.core.config.DownloadFileNames;

final class ZipFileNames {

	private static final int FIRST_NUMBER = 2;

	private ZipFileNames() {
	}

	static List<String> fileNames(List<String> invokerNames) {
		Set<String> taken = new HashSet<>();
		List<String> fileNames = new ArrayList<>(invokerNames.size());
		for (String invokerName : invokerNames) {
			String candidate = DownloadFileNames.fileName(invokerName, DownloadFile.EXTENSION);
			for (int number = FIRST_NUMBER; !taken.add(comparable(candidate)); number++) {
				candidate = DownloadFileNames.fileName(invokerName + "-" + number, DownloadFile.EXTENSION);
			}
			fileNames.add(candidate);
		}
		return fileNames;
	}

	/** A file system can ignore the case, and each file of the ZIP file needs its own name there. */
	private static String comparable(String fileName) {
		return fileName.toLowerCase(Locale.ROOT);
	}

}
