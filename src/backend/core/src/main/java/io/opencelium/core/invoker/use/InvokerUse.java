package io.opencelium.core.invoker.use;

import java.util.Collection;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

/**
 * The use of invokers by the resources of a feature above the invokers, for example the connectors, which name an
 * invoker by its invoker key. The invoker feature does not know these resources, so each such feature implements this
 * contract, and the delete of an invoker asks each implementation before it deletes. The name
 * {@code invoker::in-use} opens only this interface to the connector feature.
 */
@NamedInterface(name = "in-use", propagate = false)
public interface InvokerUse {

	/**
	 * The invoker keys of the list that a resource of the current tenant uses. A resource of each owner counts, also a
	 * resource that the sender of the delete cannot see. The result holds only invoker keys and no other field of a
	 * resource, because the resource can belong to another OpenCelium user.
	 *
	 * @param invokerKeys the invoker keys of a delete
	 * @return each key of the list that a resource of the current tenant uses; empty when no resource uses a key of the
	 *         list
	 */
	Set<String> keysInUse(Collection<String> invokerKeys);

}
