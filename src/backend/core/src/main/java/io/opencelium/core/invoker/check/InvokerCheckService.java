package io.opencelium.core.invoker.check;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.legacy.Conversion;
import io.opencelium.core.invoker.legacy.LegacyInvokerConverter;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;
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
 * <p>
 * The converted invoker has the depth limit of the XML reader too, because it is deeper than its old file: an old array
 * gets the element {@code items} 1 level below it. A converted invoker that has an element deeper than the limit gets the
 * error {@code too-deep}, and no other error, before its structure is examined. The error has the line of the old part
 * of that element and its element path in the converted invoker.
 * <p>
 * The element tree of a JSON form has the same check as a file, except that it has no XML reader: the depth limit, the
 * structure, the rules and the size limit of the XML form apply to the tree itself.
 * <p>
 * The removal of a pagination that breaks a rule, and the choice of the test operation, are the rules of the conversion
 * that need the check. The check gives the model of the converted invoker to the converter, which asks the rules
 * whether the pagination of an operation breaks a rule, and which operation a connector test can execute. The converted
 * invoker of the result can differ from the first one in its paginations and its test operation, so the check examines
 * it again, and the result comes from the normal check only. A converted invoker with a structure error has no model,
 * so it gets these decisions and their warnings after the repair of the structure.
 */
@Service
public final class InvokerCheckService {

	private static final long BYTES_PER_MB = 1_048_576L;

	private final SettingReader settings;

	private final InvokerFileParser parser;

	private final InvokerStructure structure = new InvokerStructure(InvokerFormat.version1());

	private final InvokerRules rules = new InvokerRules(InvokerFormat.version1());

	private final TreeDepth depth = new TreeDepth(InvokerFormat.version1());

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
					: examination(tree.root()).result();
		};
	}

	/**
	 * The check of the element tree of an invoker that does not come from a file, for example from its JSON form: the
	 * depth limit of the XML reader before the structure, then the structure, the rules, and the size limit of the XML
	 * form of a valid model. A tree that is too deep has the error {@code too-deep} and no other error. The limit is read
	 * from the database at each call. An element of a JSON form has no line, so the line of an error means nothing.
	 *
	 * @param root the root element of the tree
	 * @return the check result of the tree
	 */
	public CheckResult check(XmlElement root) {
		Optional<CheckError> tooDeep = depth.examine(root);
		if (tooDeep.isPresent()) {
			return CheckResult.invalid(List.of(tooDeep.get()));
		}
		CheckResult checked = examination(root).result();
		return checked.valid() && XmlFormSize.of(checked.invoker()) > maxFileBytes() ? tooLarge() : checked;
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
		if (conversion.tooLarge()) {
			return tooLarge().convertedWith(conversion.warnings());
		}
		Optional<CheckError> tooDeep = depth.examine(conversion.invoker());
		if (tooDeep.isPresent()) {
			return CheckResult.invalid(List.of(tooDeep.get())).convertedWith(conversion.warnings());
		}
		Examination examination = examination(conversion.invoker());
		if (examination.model() != null) {
			Conversion decided = converter.secondPass(conversion, examination.model(), rules);
			if (decided.invoker() != conversion.invoker()) {
				examination = examination(decided.invoker());
			}
			conversion = decided;
		}
		CheckResult checked = examination.result();
		if (checked.valid() && XmlFormSize.of(checked.invoker()) > limit) {
			checked = tooLarge();
		}
		return checked.convertedWith(conversion.warnings());
	}

	private static CheckResult tooLarge() {
		return CheckResult.invalid(List.of(CheckError.ofFile(CheckErrorCode.INVOKER_TOO_LARGE)));
	}

	/** @return the check result of the tree, and its model when its structure is correct */
	private Examination examination(XmlElement root) {
		List<CheckError> errors = structure.examine(root);
		if (!errors.isEmpty()) {
			return new Examination(CheckResult.invalid(errors), null);
		}
		LocatedInvoker model = InvokerModelBuilder.build(root);
		errors = rules.examine(root, model);
		return new Examination(errors.isEmpty() ? CheckResult.valid(model.invoker()) : CheckResult.invalid(errors),
				model);
	}

	/**
	 * The check result of 1 tree.
	 *
	 * @param result the check result
	 * @param model  the invoker model of the tree with its origins; {@code null} when the structure has an error
	 */
	private record Examination(CheckResult result, LocatedInvoker model) {

	}

}
