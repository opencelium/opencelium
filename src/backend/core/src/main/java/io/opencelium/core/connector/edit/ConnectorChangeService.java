package io.opencelium.core.connector.edit;

import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.connector.shared.ConnectorFields;
import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.SessionState;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.store.FieldsChangeResult;
import io.opencelium.core.connector.store.ValuesChangeResult;

/**
 * The change of the fields or of the values of a connector by an OpenCelium user who has the access level {@code edit}
 * on it: the owner, an OpenCelium user with an ACL entry that gives {@code edit} or more, and the tenant admin. The first
 * failure of these steps is the result:
 * <ol>
 * <li>The connector key and the access level of the sender. A key that no connector has and a connector without an
 * access level for the sender give the same result, and an access level below {@code edit} gives the refusal of the
 * access control.</li>
 * <li>Only for the values: the access level {@code view} of the sender on the invoker of the connector. The result is
 * the same for an invoker that does not exist, so that it does not show whether the invoker exists.</li>
 * <li>The revision number of the request against the revision number of that read: no revision number, a header that
 * is no strong entity tag of a revision number, or another revision number.</li>
 * <li>The body against the rules of the fields of a change.</li>
 * <li>For the fields, the conditional update of {@link ConnectorService}, which keeps the change only when the stored
 * revision number is still the one of the read and the sender still has the access level, and when the connector name
 * is free among the connector names of the owner. It gets the time limit of the read, because a new time limit removes
 * the result of the last test of the connector. For the values, the change of {@link ConnectorService}, which
 * examines the value rules and the rule of a kept credential against the items of the invoker, and then writes the
 * secrets and the connector in its own order, and removes the result of the last test. The field {@code proxy} of
 * the body is examined against the connector proxy of the first read, which the revision number keeps current.</li>
 * </ol>
 * The read form in the result of a change shows the result of the last test as the read after the change shows it.
 * The result and the log hold no value of the body.
 */
@Service
final class ConnectorChangeService {

	private final ConnectorService connectors;

	ConnectorChangeService(ConnectorService connectors) {
		this.connectors = connectors;
	}

	/**
	 * @param sender  the OpenCelium user who changes the connector
	 * @param key     the connector key
	 * @param ifMatch the revision number that the request gives
	 * @param body    the body of the request, not examined yet
	 * @return what the change did
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the connector is
	 *                                       below {@code edit}, also when it dropped below it after the first read; core
	 *                                       keeps nothing
	 */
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

	/**
	 * @param sender  the OpenCelium user who changes the values of the connector
	 * @param key     the connector key
	 * @param ifMatch the revision number that the request gives
	 * @param body    the body of the request, not examined yet
	 * @return what the change did
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the connector is
	 *                                       below {@code edit}, also when it dropped below it after the first read; core
	 *                                       keeps nothing
	 */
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

	/** @return the refusal when the header is no revision number or not the stored one; nothing when it is */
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
				accepted.timeoutSeconds());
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

	/**
	 * The read form of the connector with the new fields; each other part is that of the read before the change. The
	 * result of the last test and the connector session are those of the read, unless the change removed them.
	 */
	private static ConnectorView changedForm(ConnectorView current, ConnectorFields fields,
			FieldsChangeResult.Changed changed) {
		return new ConnectorView(current.key(), fields.name(), fields.description(), current.invoker(),
				fields.timeoutSeconds(), current.tlsCertificateCheck(), current.proxy(), current.owner(),
				current.values(), current.missing(), current.addresses(),
				changed.testReset() ? TestResult.NOT_TESTED : current.test(),
				changed.testReset() ? SessionState.NONE : current.session(), changed.revision());
	}

}
