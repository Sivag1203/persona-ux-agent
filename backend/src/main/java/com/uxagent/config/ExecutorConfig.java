package com.uxagent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
public class ExecutorConfig {

    /** Bounded pool for browser runs. Each run owns its Playwright instance on its worker thread. */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolTaskExecutor agentExecutor(AgentProperties props) {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(props.concurrency());
        ex.setMaxPoolSize(props.concurrency());
        ex.setQueueCapacity(200);
        ex.setThreadNamePrefix("agent-run-");
        ex.setWaitForTasksToCompleteOnShutdown(false);
        ex.initialize();
        return ex;
    }

    /** Small pool used to bound model calls with a timeout. */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolTaskExecutor aiExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(4);
        ex.setQueueCapacity(50);
        ex.setThreadNamePrefix("ai-call-");
        ex.initialize();
        return ex;
    }
}
