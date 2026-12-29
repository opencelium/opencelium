package io.opencelium.core.invoker.icon;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.invoker.store.InvokerService;

@Component
final class InvokerIconAccess implements IconAccess {

	private final InvokerService invokers;

	InvokerIconAccess(InvokerService invokers) {
		this.invokers = invokers;
	}

	@Override
	public IconKind kind() {
		return IconKind.INVOKERS;
	}

	@Override
	public Optional<String> subjectOf(String userId, String id, IconOperation operation) {
		boolean exists = switch (operation) {
			case READ -> invokers.existsForView(userId, id);
			case CHANGE -> invokers.existsForChange(userId, id);
		};
		return exists ? Optional.of(id) : Optional.empty();
	}

}
