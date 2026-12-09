package io.opencelium.core.invoker.check;

import java.util.List;

import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.CheckError;
import io.opencelium.core.invoker.CheckResult;
import io.opencelium.core.invoker.InvokerConfig;
import io.opencelium.core.invoker.LocatedInvoker;
import io.opencelium.core.invoker.rules.InvokerRules;
import io.opencelium.core.settings.SettingReader;

/**
 * The check of an invoker file. It gives the check result of the bytes of 1 file and the largest size that a file can
 * have. It reads the file once. A file that is not safe and well-formed XML has its error and no more. Else the check
 * examines the structure of the file. A file with a correct structure gets its invoker model, and the rules of the
 * format examine the model; a file without an error gets the model in its check result. It keeps nothing and sends no
 * request, so each check stands alone.
 */
@Service
public final class InvokerCheckService {

	private static final long BYTES_PER_MB = 1_048_576L;

	private final SettingReader settings;

	private final InvokerFileParser parser;

	private final InvokerStructure structure = new InvokerStructure(InvokerFormat.version1());

	private final InvokerRules rules = new InvokerRules(InvokerFormat.version1());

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
			case ParsedFile.Tree tree -> {
				List<CheckError> errors = structure.examine(tree.root());
				if (!errors.isEmpty()) {
					yield CheckResult.invalid(errors);
				}
				LocatedInvoker model = InvokerModelBuilder.build(tree.root());
				errors = rules.examine(tree.root(), model);
				yield errors.isEmpty() ? CheckResult.valid(model.invoker()) : CheckResult.invalid(errors);
			}
		};
	}

}
