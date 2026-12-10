package io.opencelium.core.invoker.check;

import java.util.List;

import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.CheckError;
import io.opencelium.core.invoker.CheckErrorCode;
import io.opencelium.core.invoker.CheckResult;
import io.opencelium.core.invoker.InvokerConfig;
import io.opencelium.core.invoker.LocatedInvoker;
import io.opencelium.core.invoker.XmlElement;
import io.opencelium.core.invoker.legacy.Conversion;
import io.opencelium.core.invoker.legacy.LegacyInvokerConverter;
import io.opencelium.core.invoker.rules.InvokerRules;
import io.opencelium.core.settings.SettingReader;

/**
 * The check of an invoker file. It gives the check result of the bytes of 1 file and the largest size that a file can
 * have. It reads the file once. A file that is not safe and well-formed XML has its error and no more. Else the check
 * examines the structure of the file. A file with a correct structure gets its invoker model, and the rules of the
 * format examine the model; a file without an error gets the model in its check result. It keeps nothing and sends no
 * request, so each check stands alone.
 * <p>
 * An old invoker file goes through the converter first, and the check examines the converted invoker like any other
 * file. The check result of an old file has the flag {@code converted} and the conversion warnings, also when the
 * converted invoker has errors. The error of a converted invoker has the line of its old part. The converted invoker
 * has the size limit too: its XML form is at most the size that {@link #maxFileBytes()} gives, and a larger one gets
 * the error about the whole file. The converter also stops when the bytes that it adds already pass the limit. The
 * converted invoker that has other errors is not measured. The caller examines the size of the old file itself.
 */
@Service
public final class InvokerCheckService {

	private static final long BYTES_PER_MB = 1_048_576L;

	private final SettingReader settings;

	private final InvokerFileParser parser;

	private final InvokerStructure structure = new InvokerStructure(InvokerFormat.version1());

	private final InvokerRules rules = new InvokerRules(InvokerFormat.version1());

	private final LegacyInvokerConverter converter = new LegacyInvokerConverter();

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
	public long maxFileBytes() {
		return settings.integer(InvokerConfig.MAX_SIZE_MB) * BYTES_PER_MB;
	}

	/**
	 * @param file the bytes of 1 invoker file, at most {@link #maxFileBytes()}
	 * @return the check result of the file
	 */
	public CheckResult check(byte[] file) {
		return switch (parser.read(file)) {
			case ParsedFile.Refused refused -> CheckResult.invalid(List.of(refused.error()));
			case ParsedFile.Tree tree -> converter.isOldFile(tree.root()) ? checkConverted(tree.root())
					: examine(tree.root());
		};
	}

	/**
	 * The converted invoker is examined as a file of the format; its warnings and its size limit come on top. The limit
	 * is read once, and the converter and the size of the XML form use the same value. A conversion that is too large has
	 * no invoker to examine and no warning: the result has the flag {@code converted} and the error about the whole
	 * file.
	 */
	private CheckResult checkConverted(XmlElement oldRoot) {
		long limit = maxFileBytes();
		Conversion conversion = converter.convert(oldRoot, limit);
		CheckResult checked = conversion.tooLarge() ? tooLarge() : examine(conversion.invoker());
		if (checked.valid() && XmlFormSize.of(checked.invoker()) > limit) {
			checked = tooLarge();
		}
		return checked.convertedWith(conversion.warnings());
	}

	private static CheckResult tooLarge() {
		return CheckResult.invalid(List.of(CheckError.ofFile(CheckErrorCode.INVOKER_TOO_LARGE)));
	}

	private CheckResult examine(XmlElement root) {
		List<CheckError> errors = structure.examine(root);
		if (!errors.isEmpty()) {
			return CheckResult.invalid(errors);
		}
		LocatedInvoker model = InvokerModelBuilder.build(root);
		errors = rules.examine(root, model);
		return errors.isEmpty() ? CheckResult.valid(model.invoker()) : CheckResult.invalid(errors);
	}

}
