package io.opencelium.core.variables.use;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.auth.UserPrincipal;

@NamedInterface(name = "connectors", propagate = false)
public interface GlobalVariableUseInConnectors {

	/// Must count the connectors of each owner: one that the sender cannot read only adds 1 to `hidden`, without its
	/// key and its name.
	UsingConnectors connectorsUsing(UserPrincipal sender, String name);

}
