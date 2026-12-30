package io.opencelium.core.variables.connectors;

import java.util.Map;
import java.util.Set;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;

@NamedInterface(name = "connectors", propagate = false)
@Service
public final class ConnectorGlobalVariables {

	ConnectorGlobalVariables() {
	}

	/// Each of the names has an answer, also an unknown one.
	public Map<String, ConnectorGlobalVariable> findForSender(UserPrincipal sender, Set<String> names) {
		throw new UnsupportedOperationException();
	}

}
