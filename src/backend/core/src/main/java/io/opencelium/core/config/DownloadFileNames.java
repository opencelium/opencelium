package io.opencelium.core.config;

import java.util.regex.Pattern;

public final class DownloadFileNames {

	private static final String REPLACEMENT = "_";

	private static final String HIDING_DOT = ".";

	private static final Pattern REFUSED_CHARACTER = Pattern.compile("[\\\\/:*?\"<>|]");

	private DownloadFileNames() {
	}

	public static String fileName(String name, String extension) {
		String replaced = REFUSED_CHARACTER.matcher(name).replaceAll(REPLACEMENT);
		String shown = replaced.startsWith(HIDING_DOT) ? REPLACEMENT + replaced.substring(HIDING_DOT.length())
				: replaced;
		return shown + extension;
	}

}
