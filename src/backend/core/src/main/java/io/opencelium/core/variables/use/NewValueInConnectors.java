package io.opencelium.core.variables.use;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.auth.UserPrincipal;

@NamedInterface(name = "connectors", propagate = false)
public interface NewValueInConnectors {

	/// Call it after the write of the new value. It gives the connectors that wait, of each owner: one that the sender
	/// cannot read only adds 1 to `hidden`, without its key and its name. With `acceptAddresses`, it must accept the new
	/// address only in the connectors of the sender, and only in place of an accepted address.
	UsingConnectors apply(UserPrincipal sender, NewValue newValue);

}
