package io.opencelium.core.variables.use;

import java.util.Collection;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.auth.UserPrincipal;

@NamedInterface(name = "in-use", propagate = false)
public interface GlobalVariableUse {

	/**
	 * Must count the workflows of each owner: one that the sender cannot read only adds 1 to {@code hidden}, without
	 * its key and its name. The workflows of {@code withoutKeys} do not count.
	 */
	UsingWorkflows workflowsUsing(UserPrincipal sender, String name, Collection<String> withoutKeys);

}
