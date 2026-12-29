package io.opencelium.core.setup.files;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.OpenCeliumProperties;

public final class YmlRenderer {

	static final String HEADER = "# Written by OpenCelium setup. To run the setup again: java -jar oc-app.jar setup";

	public static final String MONGO_URI_VARIABLE = "OC_MONGO_URI";

	private YmlRenderer() {
	}

	public static String render(BootstrapValues values) {
		// A value of the environment gets no line: a copy in the file would apply at a later start without the
		// variable.
		Set<String> fromEnvironment = values.fromEnvironment();
		var opencelium = new LinkedHashMap<String, Object>();
		if (!fromEnvironment.contains(OpenCeliumProperties.DEPLOYMENT_MODE)) {
			opencelium.put(leaf(OpenCeliumProperties.DEPLOYMENT_MODE), values.deploymentMode().propertyValue());
		}
		if (!fromEnvironment.contains(OpenCeliumProperties.DATA_DIR)) {
			opencelium.put(leaf(OpenCeliumProperties.DATA_DIR), values.dataDir().toString());
		}
		values.masterKeyFile().ifPresent(file -> opencelium.put(leaf(OpenCeliumProperties.MASTER_KEY_FILE),
				file.toString()));
		var root = new LinkedHashMap<String, Object>();
		if (!fromEnvironment.contains(BootstrapProperties.SERVER_PORT)) {
			root.put(prefix(BootstrapProperties.SERVER_PORT), Map.of(leaf(BootstrapProperties.SERVER_PORT),
					values.port()));
		}
		if (!fromEnvironment.contains(BootstrapProperties.MONGODB_URI)) {
			// Only the placeholder: the URI holds the database password, and the group can read this file.
			root.put("spring", Map.of("mongodb", Map.of("uri", "${" + MONGO_URI_VARIABLE + "}")));
		}
		if (!opencelium.isEmpty()) {
			root.put(prefix(OpenCeliumProperties.DATA_DIR), opencelium);
		}
		var options = new DumperOptions();
		options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
		return HEADER + "\n" + new Yaml(options).dump(root);
	}

	private static String prefix(String property) {
		return property.substring(0, property.indexOf('.'));
	}

	private static String leaf(String property) {
		return property.substring(property.indexOf('.') + 1);
	}

}
