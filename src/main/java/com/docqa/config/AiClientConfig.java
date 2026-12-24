package com.docqa.config;

import com.docqa.ai.OpenAiCompatibleClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiClientConfig {

	@Bean
	OpenAiCompatibleClient openAiCompatibleClient(DocQaProperties properties) {
		return OpenAiCompatibleClient.create(properties.ai());
	}
}
