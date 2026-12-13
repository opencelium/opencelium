package io.opencelium.core.invoker.icon;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.invoker.store.InvokerService;

/**
 * The access rule of the icons of the invokers. The path names the invoker by its invoker key. An OpenCelium user with
 * the access level {@code view} on the invoker reads its icon, and an OpenCelium user with the access level
 * {@code edit} sets and removes it. Without an access level, the invoker does not exist for the OpenCelium user, the
 * same as for an invoker key that no invoker of the current tenant has.
 */
@Component
final class InvokerIconAccess implements IconAccess {

	private final InvokerService invokers;

	/**
	 * @param invokers the invokers of the current tenant, which examine the access level of an OpenCelium user on an
	 *                 invoker
	 */
	InvokerIconAccess(InvokerService invokers) {
		this.invokers = invokers;
	}

	@Override
	public IconKind kind() {
		return IconKind.INVOKERS;
	}

	/**
	 * The subject is the invoker key of the path. The read asks for the access level {@code view} and the change asks
	 * for {@code edit}, and an access level below {@code edit} leaves as the refusal of the access control.
	 */
	@Override
	public Optional<String> subjectOf(String userId, String id, IconOperation operation) {
		boolean exists = switch (operation) {
			case READ -> invokers.existsForView(userId, id);
			case CHANGE -> invokers.existsForEdit(userId, id);
		};
		return exists ? Optional.of(id) : Optional.empty();
	}

}
