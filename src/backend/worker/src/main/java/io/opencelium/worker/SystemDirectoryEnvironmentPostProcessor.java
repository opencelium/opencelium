package io.opencelium.worker;

import java.nio.file.Path;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

final class SystemDirectoryEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	public SystemDirectoryEnvironmentPostProcessor() {
		throw new UnsupportedOperationException();
	}

	SystemDirectoryEnvironmentPostProcessor(String osName, Path workingDir, Path systemDirectory) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		throw new UnsupportedOperationException();
	}

	@Override
	public int getOrder() {
		throw new UnsupportedOperationException();
	}

}
