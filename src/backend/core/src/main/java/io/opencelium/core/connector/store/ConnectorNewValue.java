package io.opencelium.core.connector.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.NewAddress;
import io.opencelium.core.connector.values.StoredValues;
import io.opencelium.core.connector.variables.ConnectionFields;
import io.opencelium.core.connector.variables.ConnectorReferences;
import io.opencelium.core.connector.variables.FilledForNewValue;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.variables.use.NewValue;
import io.opencelium.core.variables.use.NewValueInConnectors;
import io.opencelium.core.variables.use.UsingConnector;
import io.opencelium.core.variables.use.UsingConnectors;

@Component
final class ConnectorNewValue implements NewValueInConnectors {

	private static final int MAX_EXAMINATIONS = 2;

	private final ConnectorRepository connectors;

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final ConnectorReferences references;

	private final ResourceAccess access;

	ConnectorNewValue(ConnectorRepository connectors, InvokerItems invokerItems, ConnectorValues values,
			ConnectorReferences references, ResourceAccess access) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
		this.values = values;
		this.references = references;
		this.access = access;
	}

	/// Reads 1 invoker and 1 connector at a time, because all of them together can be too large for the memory.
	@Override
	public UsingConnectors apply(UserPrincipal sender, NewValue newValue) {
		List<UsingConnector> readable = new ArrayList<>();
		int hidden = 0;
		for (Map.Entry<String, List<String>> ofAnInvoker : connectors.findKeysByInvokerUsing(newValue.globalVariable())
			.entrySet()) {
			InvokerParts invoker = invokerItems.partsWithoutAccessLevel(ofAnInvoker.getKey());
			for (String key : ofAnInvoker.getValue()) {
				Optional<ConnectorDocument> waiting = applyTo(key, invoker, sender, newValue);
				if (waiting.isEmpty()) {
					continue;
				}
				ConnectorDocument connector = waiting.get();
				if (access.levelOf(sender.userId(), ConnectorService.ruleOf(connector)).isPresent()) {
					readable.add(new UsingConnector(connector.id(), connector.name()));
				}
				else {
					hidden++;
				}
			}
		}
		return new UsingConnectors(readable, hidden);
	}

	/// Gives the connector when it waits, as the last examination read it: another write can give it a new owner, and
	/// the sender can then have no access to its name any more.
	private Optional<ConnectorDocument> applyTo(String key, InvokerParts invoker, UserPrincipal sender,
			NewValue newValue) {
		Optional<ConnectorDocument> stored = Optional.empty();
		Outcome outcome = Outcome.CHANGED_BY_ANOTHER_WRITE;
		for (int i = 0; i < MAX_EXAMINATIONS && outcome == Outcome.CHANGED_BY_ANOTHER_WRITE; i++) {
			stored = connectors.findByKey(key)
				.filter(found -> found.globalVariables().contains(newValue.globalVariable()));
			outcome = stored.map(found -> examineAndAccept(found, invoker, sender, newValue)).orElse(Outcome.READY);
		}
		return outcome == Outcome.READY ? Optional.empty() : stored;
	}

	private Outcome examineAndAccept(ConnectorDocument stored, InvokerParts invoker, UserPrincipal sender,
			NewValue newValue) {
		StoredValues storedValues = ConnectorService.storedValuesOf(stored.values());
		Optional<FilledForNewValue> found = references.fillForNewValue(stored.owner(),
				Set.copyOf(stored.globalVariables()), invoker.items(), storedValues.texts(), newValue);
		if (found.isEmpty()) {
			return Outcome.WAITS;
		}
		FilledForNewValue filled = found.get();
		NewAddress address = values.newAddress(invoker, storedValues, stored.addresses(), stored.urlFingerprints(),
				filled.textsBefore(), filled.after().publicTexts());
		if (!newValue.acceptAddresses() || !stored.credentialsControlledBy(sender.userId())
				|| address.accepted().equals(stored.addresses())
				|| breaksAProtectionRule(stored, filled, address.accepted())) {
			return address.waitsWithoutAcceptance(stored.addresses()) ? Outcome.WAITS : Outcome.READY;
		}
		// Again before each update: a change can write very many connectors, and the lock can come in the meantime.
		access.requireActiveSender(sender.userId(), ConnectorService.ruleOf(stored));
		if (!connectors.updateAddresses(stored.id(), stored.owner(), stored.revision(), address.accepted())) {
			return Outcome.CHANGED_BY_ANOTHER_WRITE;
		}
		return address.waits() ? Outcome.WAITS : Outcome.READY;
	}

	private static boolean breaksAProtectionRule(ConnectorDocument stored, FilledForNewValue filled,
			List<String> addresses) {
		return !filled.after()
			.protectionErrors(new ConnectionFields(stored.tlsCertificateCheck(),
					ConnectorDocument.proxyOf(stored.proxy()).mode(), addresses))
			.isEmpty();
	}

	private enum Outcome {

		READY,

		WAITS,

		CHANGED_BY_ANOTHER_WRITE

	}

}
