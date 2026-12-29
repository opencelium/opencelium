package io.opencelium.core.auth.totp;

import java.security.SecureRandom;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class RecoveryCodes {

	static final int CODES = 10;

	/** The length tells a recovery code from a TOTP code, which has 6 digits. */
	static final int DIGITS = 10;

	private final SecureRandom random = new SecureRandom();

	List<String> generate() {
		Set<String> codes = new LinkedHashSet<>();
		while (codes.size() < CODES) {
			codes.add(newCode());
		}
		return List.copyOf(codes);
	}

	static boolean hasTheForm(String code) {
		if (code.length() != DIGITS) {
			return false;
		}
		for (int position = 0; position < DIGITS; position++) {
			char digit = code.charAt(position);
			if (digit < '0' || digit > '9') {
				return false;
			}
		}
		return true;
	}

	private String newCode() {
		char[] digits = new char[DIGITS];
		for (int position = 0; position < DIGITS; position++) {
			digits[position] = (char) ('0' + random.nextInt(10));
		}
		return new String(digits);
	}

}
