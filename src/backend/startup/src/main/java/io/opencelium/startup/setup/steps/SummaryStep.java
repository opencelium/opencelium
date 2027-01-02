package io.opencelium.startup.setup.steps;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.opencelium.startup.setup.exit.SetupCancelledException;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.files.EnvRenderer;
import io.opencelium.startup.setup.files.PlannedFile;
import io.opencelium.startup.setup.files.YmlRenderer;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.SpringPlaceholders;

public final class SummaryStep<A extends SetupAnswers> implements SetupStep<A> {

	static final String CONFIRM_QUESTION = "Write the files?";

	private static final String CONFIRM_HELP = "y writes the files, then does what is listed under 'After the write',"
			+ " in that order.\nn ends the setup; nothing is written.";

	private final SetupNames names;

	private final ConfigLocations locations;

	public SummaryStep(SetupNames names, ConfigLocations locations) {
		this.names = Objects.requireNonNull(names, "names");
		this.locations = Objects.requireNonNull(locations, "locations");
	}

	@Override
	public String name() {
		return "Summary";
	}

	@Override
	public void run(A setup, Prompter prompter) {
		List<Answer> answers = setup.answers();
		var rows = new LinkedHashMap<String, String>();
		answers.forEach(answer -> rows.put(answer.label(), answer.row()));
		prompter.box("Your answers", rows);
		prompter.print("");
		List<String> keep = answers.stream().flatMap(answer -> answer.variables().stream()).toList();
		if (!keep.isEmpty()) {
			List<String> placeholders = answers.stream().map(Answer::placeholderVariable).flatMap(Optional::stream)
					.toList();
			prompter.info("Keep these variables for each later start: " + String.join(", ", keep) + ".",
					laterStart(keep, placeholders).toArray(String[]::new));
			prompter.print("");
		}
		List<Path> files = new ArrayList<>(List.of(locations.ymlFile(), locations.envFile()));
		setup.filePlan().files().forEach(file -> files.add(file.path()));
		prompter.list("Files to write", files.stream().map(file -> file + marker(file)).toList());
		List<String> afterTheWrite = new ArrayList<>();
		setup.filePlan().actions().forEach(action -> afterTheWrite.add(action.description()));
		afterTheWrite.add("Start " + names.product());
		prompter.print("");
		prompter.list("After the write", afterTheWrite);
		prompter.print("");
		if (!setup.values().yesNo(CONFIRM_QUESTION, CONFIRM_HELP, true, prompter)) {
			throw new SetupCancelledException();
		}
		answers.forEach(answer -> answer.envName()
				.ifPresent(name -> setup.putEnvironment(name, answer.text().orElseThrow())));
		setup.filePlan().add(PlannedFile.groupReadable(locations.ymlFile(), YmlRenderer.render(names, answers)));
		// A later start resolves the placeholders in the value of an entry too.
		var entries = new LinkedHashMap<String, String>();
		setup.environment().forEach((name, value) -> entries.put(name, SpringPlaceholders.escaped(value)));
		// Also without an entry: an entry of an old file would apply at a later start without the variable.
		setup.filePlan().add(PlannedFile.ownerOnly(locations.envFile(), EnvRenderer.render(names, entries)));
	}

	private static List<String> laterStart(List<String> keep, List<String> placeholders) {
		List<String> lines = new ArrayList<>(List.of("Set them in the shell or in the environment of the service."
				+ " A later start"));
		if (placeholders.isEmpty()) {
			lines.add("without a variable uses the default, not the value above.");
			return lines;
		}
		lines.add("without " + String.join(" or ", placeholders) + " stops, because application.yml refers to it.");
		if (keep.size() > placeholders.size()) {
			lines.add("A later start without another of them uses the default, not the value above.");
		}
		return lines;
	}

	private static String marker(Path file) {
		return Files.exists(file) ? "   (replaces the file that exists)" : "";
	}

}
