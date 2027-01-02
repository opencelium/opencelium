package io.opencelium.startup.setup.files;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.SetupNames;

public final class YmlRenderer {

	private static final String OPENCELIUM = "opencelium";

	private YmlRenderer() {
	}

	/** The block of the product comes after the blocks of the framework. */
	public static String render(SetupNames names, List<Answer> answers) {
		var framework = new LinkedHashMap<String, Object>();
		var product = new LinkedHashMap<String, Object>();
		for (Answer answer : answers) {
			answer.ymlValue().ifPresent(value -> {
				List<String> path = List.of(answer.property().orElseThrow().name().split("\\."));
				put(path.getFirst().equals(OPENCELIUM) ? product : framework, path, value);
			});
		}
		framework.putAll(product);
		var options = new DumperOptions();
		options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
		return "# Written by " + names.product() + " setup. To run the setup again: " + names.setupCommand() + "\n"
				+ new Yaml(options).dump(framework);
	}

	@SuppressWarnings("unchecked")
	private static void put(Map<String, Object> block, List<String> path, Object value) {
		Map<String, Object> inner = block;
		for (String name : path.subList(0, path.size() - 1)) {
			inner = (Map<String, Object>) inner.computeIfAbsent(name, key -> new LinkedHashMap<String, Object>());
		}
		inner.put(path.getLast(), value);
	}

}
