package io.opencelium.core.variables.store;

import java.util.List;

import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.GlobalVariableView;

/** The result of the make of a global variable. Core keeps nothing for each result other than {@link Made}. */
sealed interface MakeResult {

	/**
	 * Core kept the new global variable.
	 *
	 * @param variable the read form of the new global variable for its owner
	 */
	record Made(GlobalVariableView variable) implements MakeResult {

	}

	/**
	 * A field of the body breaks a rule.
	 *
	 * @param errors 1 error for each field that breaks a rule
	 */
	record Invalid(List<FieldError> errors) implements MakeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/**
	 * The workflow limit has a workflow key that no workflow of the tenant has, or the key of a workflow without access for
	 * the owner. The 2 cases are 1 result, so that the caller cannot tell them apart.
	 */
	record UnknownWorkflow() implements MakeResult {

	}

	/** The owner has the largest number of global variables that a make permits, or more. */
	record TooMany() implements MakeResult {

	}

	/** A global variable of the tenant has the name, not case-sensitive, also one without access for the owner. */
	record NameInUse() implements MakeResult {

	}

}
