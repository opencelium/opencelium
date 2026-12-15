package io.opencelium.core.connector.store;

import org.springframework.web.bind.annotation.RestController;

/** The endpoints of the connectors of an OpenCelium user. */
@RestController
class ConnectorController {

	private final ConnectorService connectors;

	ConnectorController(ConnectorService connectors) {
		this.connectors = connectors;
	}

}
