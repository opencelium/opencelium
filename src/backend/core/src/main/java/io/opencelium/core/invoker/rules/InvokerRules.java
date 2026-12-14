package io.opencelium.core.invoker.rules;

import java.util.List;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.ElementPaths;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The examination of the invoker model of a file against the rule sets of the format. It is the 1 place that lists the
 * rule sets. It runs each of them against 1 {@link RuleErrors}, which keeps the first
 * {@value CheckResult#MAX_ERRORS} errors in the order of the file, also when the errors come from different rule
 * sets. Then it gives each kept error its line and its element path. The path is written for the kept errors only.
 * <p>
 * The rule sets examine a model, and only a file with a correct structure has a model, so the caller gives it no other.
 * The class holds no state and has no clock, so a test needs no control over it.
 */
public final class InvokerRules {

	private final InvokerFormat format;

	private final List<RuleSet> ruleSets = List.of(new IdAndItemRules(), new ItemKindRules(), new StepReferenceRules(),
			new ReferenceCycleRules(), new AuthenticationStepRules(), new PlaceholderAndUrlRules(),
			new ParameterRules(), new HeaderRules(), new BodyRules(), new FieldRules(), new ResponseRules(),
			new ErrorConditionRules(), new TestOperationRules(), new PaginationRules());

	public InvokerRules(InvokerFormat format) {
		this.format = format;
	}

	/**
	 * @param root  the root element of a file whose structure is correct
	 * @param model the invoker model of the file with its origins
	 * @return the errors of the model, at most {@value CheckResult#MAX_ERRORS}, in the order of the file; empty
	 *         when the model keeps the rules
	 */
	public List<CheckError> examine(XmlElement root, LocatedInvoker model) {
		RuleErrors errors = new RuleErrors(model, CheckResult.MAX_ERRORS);
		for (RuleSet ruleSet : ruleSets) {
			ruleSet.examine(model.invoker(), errors);
		}
		return errors.inFileOrder().stream().map(error -> checkError(root, error)).toList();
	}

	/**
	 * Tells whether a connector test can execute an operation as the test operation. The rule is the one that
	 * {@link #examine} applies to the test operation of a file, so a caller that chooses a test operation gets the same
	 * answer as the check of the file that it makes.
	 *
	 * @param model     the invoker model of a file whose structure is correct, with its origins
	 * @param operation an operation of the model, not an authentication step
	 * @return {@code true} when the check accepts the operation as the test operation, as far as the default values of
	 *         its required parameters, headers and fields go
	 */
	public boolean canBeTestOperation(LocatedInvoker model, Operation operation) {
		return TestOperationRules.canBeTestOperation(model, operation);
	}

	/**
	 * Tells whether the pagination of an operation breaks a rule of the pagination. The rule is the one that
	 * {@link #examine} applies to the pagination of a file, so a caller that removes a pagination that breaks a rule
	 * gets the same answer as the check of the file that it makes.
	 *
	 * @param model     the invoker model of a file whose structure is correct, with its origins
	 * @param operation an operation of the model, not an authentication step
	 * @return {@code true} when the operation has a pagination and the pagination breaks a rule
	 */
	public boolean paginationBreaksARule(LocatedInvoker model, Operation operation) {
		return PaginationRules.breaksARule(model, operation);
	}

	private CheckError checkError(XmlElement root, RuleErrors.Reported error) {
		String path = ElementPaths.of(format, root, error.element());
		return new CheckError(error.element().line(),
				error.attribute() == null ? path : ElementPaths.attribute(path, error.attribute()), error.code());
	}

}
