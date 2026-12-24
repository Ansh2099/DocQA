package com.docqa.config;

import com.docqa.pipeline.DocumentWorker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

@Configuration
public class WorkerConfig {

	@Bean
	ThreadPoolTaskExecutor documentWorkerExecutor(DocQaProperties properties) {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(properties.worker().concurrency());
		executor.setMaxPoolSize(properties.worker().concurrency());
		executor.setThreadNamePrefix("doc-worker-");
		executor.setWaitForTasksToCompleteOnShutdown(true);
		executor.setAwaitTerminationSeconds(30);
		return executor;
	}

	@Configuration
	@EnableScheduling
	@ConditionalOnProperty(name = "docqa.worker.enabled", havingValue = "true")
	static class Scheduling implements SchedulingConfigurer {

		private final DocumentWorker worker;
		private final DocQaProperties properties;

		Scheduling(DocumentWorker worker, DocQaProperties properties) {
			this.worker = worker;
			this.properties = properties;
		}

		@Override
		public void configureTasks(ScheduledTaskRegistrar registrar) {
			registrar.addFixedDelayTask(worker::pollOnce, properties.worker().pollInterval());
		}
	}
}
