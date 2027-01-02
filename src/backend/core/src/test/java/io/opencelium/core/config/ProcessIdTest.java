package io.opencelium.core.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static org.assertj.core.api.Assertions.assertThat;

/// The process ID tells a core instance at its start which open runs are its own.
class ProcessIdTest {

	@TempDir
	Path tmp;

	@Test
	void keptInGivesTheSameIdWhenTheProcessStartsAgainInItsDataDirectory() {
		ProcessId first = ProcessId.keptIn(DataDirectory.prepare(tmp));

		ProcessId afterTheRestart = ProcessId.keptIn(DataDirectory.prepare(tmp));

		assertThat(first.value()).as("the process ID").isNotBlank();
		assertThat(afterTheRestart).as("the process ID after the restart").isEqualTo(first);
	}

	@Test
	void keptInGivesTheSameIdWhenTheFilesOfTheDataDirectoryMoveToAnotherPath() throws Exception {
		Path before = Files.createDirectory(tmp.resolve("before"));
		ProcessId first = ProcessId.keptIn(DataDirectory.prepare(before));
		Path after = Files.createDirectory(tmp.resolve("after"));
		DataDirectoryFiles.copy(before, after);

		assertThat(ProcessId.keptIn(DataDirectory.prepare(after))).isEqualTo(first);
	}

	/// A power failure can leave such a file. The data directory has no other file here.
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "this is no process ID" })
	void keptInGivesANewIdAndKeepsItWhenTheFileHasNoValidId(String content) throws Exception {
		ProcessId before = ProcessId.keptIn(DataDirectory.prepare(tmp));
		List<Path> files = DataDirectoryFiles.below(tmp).stream().filter(Files::isRegularFile).toList();
		assertThat(files).as("the file of the process ID").hasSize(1);
		Files.writeString(files.getFirst(), content);

		ProcessId afterTheDamage = ProcessId.keptIn(DataDirectory.prepare(tmp));

		assertThat(afterTheDamage.value()).as("the new process ID")
			.isNotBlank()
			.isNotEqualTo(content)
			.isNotEqualTo(before.value());
		assertThat(ProcessId.keptIn(DataDirectory.prepare(tmp))).as("the process ID of the next start")
			.isEqualTo(afterTheDamage);
	}

	@Test
	void keptInGivesAnotherIdWhenTheProcessHasAnotherDataDirectory() {
		ProcessId first = ProcessId.keptIn(DataDirectory.prepare(tmp.resolve("first")));

		ProcessId second = ProcessId.keptIn(DataDirectory.prepare(tmp.resolve("second")));

		assertThat(second).isNotEqualTo(first);
	}

}
