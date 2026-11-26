package com.novaris.lifesimulator.config;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

@Configuration
public class ConcurrencyConfig {

	@Bean(name = "analysisTaskExecutor")
	public ThreadPoolTaskExecutor analysisTaskExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		int cores = Math.max(2, Runtime.getRuntime().availableProcessors());
		executor.setCorePoolSize(cores);
		executor.setMaxPoolSize(cores * 2);
		executor.setQueueCapacity(128);
		executor.setKeepAliveSeconds(30);
		executor.setThreadNamePrefix("ls-analysis-");
		executor.setWaitForTasksToCompleteOnShutdown(true);
		executor.setAwaitTerminationSeconds(15);
		executor.setTaskDecorator(contextPropagatingDecorator());
		executor.setRejectedExecutionHandler((runnable, pool) -> {
			if (pool.isShutdown()) {
				throw new RejectedExecutionException("Analysis executor has been shut down.");
			}
			runnable.run();
		});
		executor.initialize();
		return executor;
	}

	/**
	 * Runs the AI turn tasks in the background, so a long model answer never depends on the browser's HTTP request staying
	 * open. A full queue is not run in the caller: the task stays PENDING in the database and the recovery sweep starts it.
	 * The worker sets the task owner's identity itself; nothing is inherited from the submitting request.
	 */
	@Bean(name = "agentTaskExecutor")
	public ThreadPoolTaskExecutor agentTaskExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(4);
		executor.setMaxPoolSize(8);
		executor.setQueueCapacity(200);
		executor.setKeepAliveSeconds(60);
		executor.setThreadNamePrefix("ls-agent-task-");
		executor.setWaitForTasksToCompleteOnShutdown(false);
		executor.setRejectedExecutionHandler((runnable, pool) -> {
			throw new RejectedExecutionException("The agent task queue is full; the task stays pending and is picked up by the recovery sweep.");
		});
		executor.initialize();
		return executor;
	}

	@Bean(name = "analysisExecutorService")
	public ExecutorService analysisExecutorService(ThreadPoolTaskExecutor analysisTaskExecutor) {
		ThreadPoolExecutor pool = analysisTaskExecutor.getThreadPoolExecutor();
		return pool;
	}

	private TaskDecorator contextPropagatingDecorator() {
		return runnable -> {
			SecurityContext securityContext = SecurityContextHolder.getContext();
			Map<String, String> mdcContext = MDC.getCopyOfContextMap();
			return () -> {
				SecurityContext previousSecurity = SecurityContextHolder.getContext();
				Map<String, String> previousMdc = MDC.getCopyOfContextMap();
				try {
					SecurityContextHolder.setContext(securityContext);
					if (mdcContext != null) {
						MDC.setContextMap(mdcContext);
					} else {
						MDC.clear();
					}
					runnable.run();
				} finally {
					SecurityContextHolder.setContext(previousSecurity);
					if (previousMdc != null) {
						MDC.setContextMap(previousMdc);
					} else {
						MDC.clear();
					}
				}
			};
		};
	}
}

