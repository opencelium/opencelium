package io.opencelium.core.invoker.rules;

import io.opencelium.common.invoker.Invoker;

/**
 * 1 object examines the files of several requests at the same time, so it must hold no state. A text can be megabytes
 * long and a file can have very many errors: read a text a constant number of times, and keep no list of errors.
 */
interface RuleSet {

	void examine(Invoker invoker, RuleErrors errors);

}
