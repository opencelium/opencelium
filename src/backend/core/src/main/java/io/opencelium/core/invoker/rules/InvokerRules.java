package io.opencelium.core.invoker.rules;

import java.util.List;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.ElementPaths;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;

public final class InvokerRules {

	private final InvokerFormat format;

	private final List<RuleSet> ruleSets = List.of(new IdAndItemRules(), new ItemKindRules(), new StepReferenceRules(),
			new ReferenceCycleRules(), new AuthenticationStepRules(), new PlaceholderAndUrlRules(),
			new ParameterRules(), new HeaderRules(), new BodyRules(), new FieldRules(), new ResponseRules(),
			new ErrorConditionRules(), new RefusalRules(), new TestOperationRules(), new PaginationRules());

	public InvokerRules(InvokerFormat format) {
		this.format = format;
	}

	public List<CheckError> examine(XmlElement root, LocatedInvoker model) {
		RuleErrors errors = new RuleErrors(model, CheckResult.MAX_ERRORS);
		for (RuleSet ruleSet : ruleSets) {
			ruleSet.examine(model.invoker(), errors);
		}
		return errors.inFileOrder().stream().map(error -> checkError(root, error)).toList();
	}

	public boolean canBeTestOperation(LocatedInvoker model, Operation operation) {
		return TestOperationRules.canBeTestOperation(model, operation);
	}

	public boolean paginationBreaksARule(LocatedInvoker model, Operation operation) {
		return PaginationRules.breaksARule(model, operation);
	}

	private CheckError checkError(XmlElement root, RuleErrors.Reported error) {
		String path = ElementPaths.of(format, root, error.element());
		return new CheckError(error.element().line(),
				error.attribute() == null ? path : ElementPaths.attribute(path, error.attribute()), error.code());
	}

}
