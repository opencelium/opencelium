package io.opencelium.core.invoker.use;

import java.util.Collection;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "in-use", propagate = false)
public interface InvokerUse {

	/**
	 * Must count the resources of each owner in the current tenant, also those that the sender of the delete cannot
	 * see. So the result must hold only invoker keys and nothing else of a resource.
	 */
	Set<String> keysInUse(Collection<String> invokerKeys);

}
