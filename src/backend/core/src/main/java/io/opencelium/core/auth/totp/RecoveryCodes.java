package io.opencelium.core.auth.totp;

import java.security.SecureRandom;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Makes the recovery codes of a confirmed TOTP setup: 10 random codes of 10 digits each, and tells a text of that form
 * from another code at the end of a login. A recovery code replaces a TOTP code 1 time when the person does not have
 * the authenticator app.
 * <p>
 * Each digit is chosen on its own and with the same chance, so a code can begin with any digit, also with 0, and it has
 * 10,000,000,000 possible values. The codes are random values and no key material.
 */
final class RecoveryCodes {

	static final int CODES = 10;

	static final int DIGITS = 10;

	private final SecureRandom random = new SecureRandom();

	/** @return 10 new distinct recovery codes, each a text of 10 digits */
	List<String> generate() {
		Set<String> codes = new LinkedHashSet<>();
		while (codes.size() < CODES) {
			codes.add(newCode());
		}
		return List.copyOf(codes);
	}

	/** Whether the text is a recovery code in form: exactly 10 digits of the ASCII range, as {@link #generate} makes. */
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
