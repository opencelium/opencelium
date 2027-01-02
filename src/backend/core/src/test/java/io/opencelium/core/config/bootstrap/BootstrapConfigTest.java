package io.opencelium.core.config.bootstrap;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.execution.host.DataDirectory;

import static io.opencelium.core.config.OpenCeliumProperties.DEPLOYMENT_MODE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class BootstrapConfigTest {

	@TempDir
	Path tmp;

	@Test
	void startupCreatesTheConfiguredDirectory() {
		Path dir = tmp.resolve("data");

		new ApplicationContextRunner().withUserConfiguration(BootstrapConfig.class)
				.withPropertyValues("opencelium.deployment-mode=self-host", "opencelium.data-dir=" + dir)
				.run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context.getBean(DataDirectory.class).path()).isEqualTo(dir);
					assertThat(dir).isDirectory();
				});
	}

	@Test
	void realStartupReportsThePropertyThroughTheRegisteredAnalyzer(CapturedOutput output) {
		String badMode = CoreStartup.arg(DEPLOYMENT_MODE, "hybrid");
		assertThatThrownBy(() -> CoreStartup.run(Map.of(), tmp, badMode)).isNotNull();

		assertThat(output).contains("APPLICATION FAILED TO START").contains("Property: opencelium.deployment-mode");
	}

}
