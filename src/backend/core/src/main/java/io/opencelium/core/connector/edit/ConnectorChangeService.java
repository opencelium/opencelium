package io.opencelium.core.connector.edit;

import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.connector.shared.ConnectorFields;
import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.SessionState;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.store.FieldsChangeResult;
import io.opencelium.core.connector.store.ValuesChangeResult;

/**
 * The order of the checks is a security rule: the access to the connector, for the values also the access to its
 * invoker, then the revision number, and only then the body. A sender without access must learn nothing about the
 * connector or the invoker.
 */
@Service
final class ConnectorChangeService {

	private final ConnectorService connectors;

	ConnectorChangeService(ConnectorService connectors) {
		this.connectors = connectors;
	}

	ChangeResult changeFields(UserPrincipal sender, String key, IfMatch ifMatch, FieldsChangeBody body) {
		Optional<ConnectorView> read = connectors.readForChange(sender, key);
		if (read.isEmpty()) {
			return new ChangeResult.NotFound();
		}
		ConnectorView current = read.get();
		Optional<ChangeResult> unmet = unmetRevision(ifMatch, current.revision());
		if (unmet.isPresent()) {
			return unmet.get();
		}
		return switch (body.examine(current)) {
			case FieldsChangeBody.Examined.Refused refused -> new ChangeResult.Invalid(refused.errors());
			case FieldsChangeBody.Examined.Accepted accepted -> keep(sender, current, accepted);
		};
	}

	ChangeResult changeValues(UserPrincipal sender, String key, IfMatch ifMatch, ValuesChangeBody body) {
		Optional<ConnectorView> read = connectors.readForChange(sender, key);
		if (read.isEmpty()) {
			return new ChangeResult.NotFound();
		}
		ConnectorView current = read.get();
		if (!connectors.invokerOpenTo(sender, current.invoker())) {
			return new ChangeResult.InvokerNotFound(current.invoker());
		}
		Optional<ChangeResult> unmet = unmetRevision(ifMatch, current.revision());
		if (unmet.isPresent()) {
			return unmet.get();
		}
		return switch (body.examine(current)) {
			case ValuesChangeBody.Examined.Refused refused -> new ChangeResult.Invalid(refused.errors());
			case ValuesChangeBody.Examined.Accepted accepted -> keep(sender, current, accepted);
		};
	}

	private static Optional<ChangeResult> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(new ChangeResult.RevisionRequired());
			case IfMatch.NoRevision _ -> Optional.of(new ChangeResult.RevisionMismatch());
			case IfMatch.Revision given -> given.number() == stored ? Optional.empty()
					: Optional.of(new ChangeResult.RevisionMismatch());
		};
	}

	private ChangeResult keep(UserPrincipal sender, ConnectorView current,
			FieldsChangeBody.Examined.Accepted accepted) {
		ConnectorFields fields = new ConnectorFields(accepted.name(), accepted.description(),
				accepted.timeoutSeconds(), accepted.limits());
		return switch (connectors.changeFields(sender, current.key(), current.revision(), fields,
				current.timeoutSeconds())) {
			case FieldsChangeResult.Changed changed -> new ChangeResult.Changed(changedForm(current, fields, changed));
			case FieldsChangeResult.NameInUse _ -> new ChangeResult.NameInUse();
			case FieldsChangeResult.NotFound _ -> new ChangeResult.NotFound();
			case FieldsChangeResult.RevisionMismatch _ -> new ChangeResult.RevisionMismatch();
		};
	}

	private ChangeResult keep(UserPrincipal sender, ConnectorView current,
			ValuesChangeBody.Examined.Accepted accepted) {
		return switch (connectors.changeValues(sender, current.key(), current.revision(), accepted.values(),
				accepted.tlsCertificateCheck(), accepted.acceptAddresses(), accepted.proxy())) {
			case ValuesChangeResult.Changed changed -> new ChangeResult.Changed(changed.connector());
			case ValuesChangeResult.Invalid invalid -> new ChangeResult.InvalidValues(invalid.errors());
			case ValuesChangeResult.InvokerNotFound notFound -> new ChangeResult.InvokerNotFound(notFound.invokerKey());
			case ValuesChangeResult.NotFound _ -> new ChangeResult.NotFound();
			case ValuesChangeResult.RevisionMismatch _ -> new ChangeResult.RevisionMismatch();
		};
	}

	private static ConnectorView changedForm(ConnectorView current, ConnectorFields fields,
			FieldsChangeResult.Changed changed) {
		return new ConnectorView(current.key(), fields.name(), fields.description(), current.invoker(),
				fields.timeoutSeconds(), current.tlsCertificateCheck(), current.proxy(), fields.limits(),
				current.owner(), current.values(), current.missing(), current.addresses(),
				changed.testReset() ? TestResult.NOT_TESTED : current.test(),
				changed.testReset() ? SessionState.NONE : current.session(), changed.revision());
	}

}
