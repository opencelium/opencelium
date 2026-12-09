package io.opencelium.core.invoker.rules;

import io.opencelium.common.invoker.Invoker;

/**
 * The rules of 1 term of the invoker format, for example the IDs and items, or the placeholders and URLs. A rule set
 * examines the invoker model of a file whose structure is correct, and it holds no state: the same model gives the same
 * errors.
 * <p>
 * A rule set gives each error to the {@link RuleErrors} at once, against the part of the model that breaks the rule,
 * and it keeps no list of errors: a file can have millions of errors, and the collector keeps only the first ones in
 * the order of the file. The rule set gives no position and needs none, and it can walk the model in any order. The
 * same holds for each text that it reads: it reads a text once, builds no collection from it, and puts none of its
 * content into an error, because a value can be a credential.
 */
interface RuleSet {

	/**
	 * @param invoker the invoker model of a file whose structure is correct
	 * @param errors  the collector that gets each error of the model
	 */
	void examine(Invoker invoker, RuleErrors errors);

}
