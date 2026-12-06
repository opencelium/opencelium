package io.opencelium.core.invoker;

import org.springframework.stereotype.Service;

import io.opencelium.core.settings.SettingReader;

/**
 * The check of an invoker file. It gives the check result of the bytes of 1 file and the largest size that a file can
 * have. It keeps nothing and sends no request, so each check stands alone.
 */
@Service
final class InvokerCheckService {

	private static final long BYTES_PER_MB = 1_048_576L;

	private final SettingReader settings;

	private final InvokerFileParser parser;

	InvokerCheckService(SettingReader settings, InvokerFileParser parser) {
		this.settings = settings;
		this.parser = parser;
	}

	/**
	 * The limit is read from the database at each call, so a change of the setting applies to the next check. A caller
	 * must not give {@link #check} a file that is larger.
	 *
	 * @return the largest size of 1 invoker file in bytes
	 */
	long maxFileBytes() {
		return settings.integer(InvokerConfig.MAX_SIZE_MB) * BYTES_PER_MB;
	}

	/**
	 * @param file the bytes of 1 invoker file, at most {@link #maxFileBytes()}
	 * @return the check result of the file
	 */
	CheckResult check(byte[] file) {
		return new CheckResult(parser.parse(file));
	}

}
