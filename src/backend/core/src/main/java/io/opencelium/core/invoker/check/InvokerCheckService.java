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

@Service
public final class InvokerCheckService {

	private static final long BYTES_PER_MB = 1_048_576L;

	private final SettingReader settings;

	private final InvokerFileParser parser;

	// 1 object of each of the next 4 classes examines the files of several requests at the same time, so none may hold
	// state.
	private final InvokerStructure structure = new InvokerStructure(InvokerFormat.version1());

	private final InvokerRules rules = new InvokerRules(InvokerFormat.version1());

	private final TreeDepth depth = new TreeDepth(InvokerFormat.version1());

	private final LegacyInvokerConverter converter = new LegacyInvokerConverter();

	InvokerCheckService(SettingReader settings, InvokerFileParser parser) {
		this.settings = settings;
		this.parser = parser;
	}

	/**
	 * {@link #check(byte[])} does not examine the size of the file: the caller must compare it with this limit first.
	 */
	public long maxFileBytes() {
		return settings.integer(InvokerConfig.MAX_SIZE_MB) * BYTES_PER_MB;
	}

	public CheckResult check(byte[] file) {
		return switch (parser.read(file)) {
			case ParsedFile.Refused refused -> CheckResult.invalid(List.of(refused.error()));
			case ParsedFile.Tree tree -> converter.isOldFile(tree.root()) ? checkConverted(tree.root())
					: examination(tree.root()).result();
		};
	}

	public CheckResult check(XmlElement root) {
		// First: the examination, the model and the writers of an invoker are recursive and have no limit of their own.
		Optional<CheckError> tooDeep = depth.examine(root);
		if (tooDeep.isPresent()) {
			return CheckResult.invalid(List.of(tooDeep.get()));
		}
		CheckResult checked = examination(root).result();
		return checked.valid() && XmlFormSize.of(checked.invoker()) > maxFileBytes() ? tooLarge() : checked;
	}

	private CheckResult checkConverted(XmlElement oldRoot) {
		long limit = maxFileBytes();
		Conversion conversion = converter.convert(oldRoot, limit);
		if (conversion.tooLarge()) {
			return tooLarge().convertedWith(conversion.warnings());
		}
		// The converted invoker can be deeper than its file, which the XML reader limited: an old array gets the
		// element items below it.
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

	private record Examination(CheckResult result, LocatedInvoker model) {

	}

}
