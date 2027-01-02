package io.opencelium.common.transport;

import java.util.regex.Pattern;

public final class WorkerName {

	/// A character outside the basic plane counts as 1 character.
	public static final int MOST_CHARACTERS = 255;

	/// The characters that make a false name look like a real one. Java has no class for Default_Ignorable_Code_Point of
	/// Unicode, so the list names the ones that are not in Cf, and after them the other signs without a form.
	private static final Pattern NOT_PERMITTED = Pattern.compile("""
			[\\p{Cc}\\p{Cf}\\p{Z}\
			\\x{34F}\\x{115F}\\x{1160}\\x{17B4}\\x{17B5}\\x{180B}-\\x{180F}\\x{2065}\\x{3164}\\x{FE00}-\\x{FE0F}\\x{FFA0}\
			\\x{FFF0}-\\x{FFF8}\\x{E0000}-\\x{E0FFF}\
			\\x{2800}\\x{13441}\\x{13442}\\x{16FE4}\\x{1D159}\
			&&[^ ]]""");

	private WorkerName() {
	}

	public static boolean isCorrect(String name) {
		return !name.isEmpty() && name.codePointCount(0, name.length()) <= MOST_CHARACTERS && !name.startsWith(" ")
				&& !name.endsWith(" ") && !NOT_PERMITTED.matcher(name).find();
	}

}
