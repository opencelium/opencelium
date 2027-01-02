package io.opencelium.worker;

import java.util.function.Supplier;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import io.opencelium.execution.host.DataDirDefaults;

final class WorkerDefaults implements EnvironmentPostProcessor, Ordered {

	public WorkerDefaults(DeferredLogFactory logFactory) {
		throw new UnsupportedOperationException();
	}

	WorkerDefaults(DeferredLogFactory logFactory, DataDirDefaults dataDirDefaults, Supplier<String> hostName) {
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
